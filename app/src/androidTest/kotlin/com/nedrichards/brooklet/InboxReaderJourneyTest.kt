package com.nedrichards.brooklet

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import com.nedrichards.brooklet.model.DeliveryState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import com.nedrichards.brooklet.designsystem.BrookletTheme
import com.nedrichards.brooklet.model.DocumentBlock
import com.nedrichards.brooklet.model.Entry
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class InboxReaderJourneyTest {
    @get:Rule val compose = createComposeRule()

    @Test fun inboxKeepsTheAgeAndReadingTimeWhenTheBylineNoLongerFits() {
        var large by mutableStateOf(false)
        val story = entry("Station").copy(
            feedTitle = "London Below", author = "Ruth Bell",
            publishedAt = System.currentTimeMillis() - 18 * 60_000L, readingMinutes = 11,
        )
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(2f, if (large) 1.5f else 1f)) {
                BrookletTheme(dynamicColor = false) {
                    Column(Modifier.width(if (large) 260.dp else 390.dp)) {
                        HeadlineMetadata(story, saved = false)
                    }
                }
            }
        }
        compose.onNodeWithText("Ruth Bell", substring = true).assertIsDisplayed()
        compose.runOnIdle { large = true }
        compose.onNodeWithText("Ruth Bell", substring = true).assertIsNotDisplayed()
        compose.onNodeWithText("London Below").assertIsDisplayed()
        val age = compose.onNodeWithText("18m", substring = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        val duration = compose.onNodeWithText("11 min").assertIsDisplayed().getUnclippedBoundsInRoot()
        org.junit.Assert.assertTrue(age.right <= duration.left)
        assertEquals(age.top, duration.top)
    }

    @Test fun savedNamesDeliveryIconsAndExplainsFailedDeliveries() {
        val story = entry("Saved").copy(author = "Ruth Bell")
        compose.setContent {
            BrookletTheme(dynamicColor = false) {
                Column {
                    HeadlineMetadata(story, saved = true)
                    DeliveryState.entries.forEach { state ->
                        HeadlineMetadata(story.copy(deliveryState = state), saved = true)
                    }
                }
            }
        }
        listOf("Starred", "Queued for Karakeep", "Sending to Karakeep", "Saved to Karakeep").forEach {
            compose.onNodeWithContentDescription(it).assertIsDisplayed()
        }
        compose.onNodeWithText("Couldn’t send to Karakeep").assertIsDisplayed()
        compose.onAllNodesWithText("Ruth Bell", substring = true).assertCountEquals(0)
    }

    @Test fun largeListPreparationAvoidsMainThreadScans() {
        val fixture = entry("Fixture")
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val rows = object : AbstractList<Entry>() {
            override val size = 5000
            override fun get(index: Int): Entry {
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) reads.incrementAndGet()
                return fixture.copy(id = index.toLong())
            }
        }
        compose.setContent {
            KeyboardArticleList(rememberArticleRows(rows) ?: return@setContent, {}) { sections ->
                item { androidx.compose.material3.Text("Prepared ${sections.sumOf { it.entries.size }}") }
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Prepared 5000").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, reads.get())
    }

    @Test fun swipeStateResetDoesNotReplayWhenEntryIsReinserted() {
        val entry = entry("Inbox headline")
        var entries by mutableStateOf(listOf(entry))
        var readRequests = 0

        compose.setContent {
            BrookletTheme(dynamicColor = false) {
                EntryList(
                    rows = rememberArticleRows(entries) ?: return@BrookletTheme,
                    emptyText = "All caught up",
                    padding = PaddingValues(),
                    triage = true,
                    isRefreshing = false,
                    onRefresh = {},
                    onRead = {
                        readRequests += 1
                        entries = emptyList()
                    },
                    onOpen = {},
                )
            }
        }

        compose.onNodeWithText("Inbox headline").performTouchInput { swipeLeft() }
        compose.waitUntil(timeoutMillis = 5_000) { readRequests == 1 }
        compose.onNodeWithText("All caught up").fetchSemanticsNode()

        compose.runOnIdle { entries = listOf(entry) }
        compose.onNodeWithText("Inbox headline").fetchSemanticsNode()
        compose.runOnIdle { assertEquals(1, readRequests) }
    }

    @Test fun readerHeaderPrioritisesPrimaryActionsAndRunsOverflowActions() {
        var keepUnread = 0
        var openBrowser = 0
        var save = 0
        var karakeep = 0
        var share = 0
        var managePublicLink = 0
        var publicSharingSupported = false

        compose.setContent {
            BrookletTheme(dynamicColor = false) {
                ReaderTopAppBar(
                    entry = entry("Reader headline"),
                    onBack = {},
                    onKeepUnread = { keepUnread += 1 },
                    onOpenInBrowser = { openBrowser += 1 },
                    onSave = { save += 1 },
                    onSendToKarakeep = { karakeep += 1 },
                    onShareUrl = { share += 1 },
                    supportsPublicSharing = { publicSharingSupported },
                    onManagePublicLink = { managePublicLink += 1 },
                )
            }
        }

        compose.onNodeWithContentDescription("Keep unread").performClick()
        compose.onNodeWithContentDescription("Open in browser").performClick()
        compose.onNodeWithContentDescription("More article actions").performClick()
        compose.onNodeWithText("Save").performClick()
        compose.onAllNodesWithText("Save").assertCountEquals(0)
        compose.onNodeWithContentDescription("More article actions").performClick()
        compose.onNodeWithText("Send to Karakeep").performClick()
        compose.onNodeWithContentDescription("More article actions").performClick()
        compose.onAllNodesWithText("Manage public link").assertCountEquals(0)
        compose.onNodeWithText("Share URL").performClick()

        compose.runOnIdle { publicSharingSupported = true }
        compose.onNodeWithContentDescription("More article actions").performClick()
        compose.onNodeWithText("Manage public link").performClick()

        compose.runOnIdle {
            assertEquals(1, keepUnread)
            assertEquals(1, openBrowser)
            assertEquals(1, save)
            assertEquals(1, karakeep)
            assertEquals(1, share)
            assertEquals(1, managePublicLink)
        }
    }

    @Test fun keepingReaderEntryUnreadDoesNotTriggerMarkReadAgain() {
        var read by mutableStateOf<Boolean?>(null)
        var markReadRequests = 0

        compose.setContent {
            MarkEntryReadOnOpen(entryId = 1, loadedEntryId = if (read == null) null else 1, read = read) {
                markReadRequests += 1
                read = true
            }
        }

        compose.runOnIdle { read = false }
        compose.waitUntil(timeoutMillis = 5_000) { markReadRequests == 1 }
        compose.runOnIdle { read = false }
        compose.waitForIdle()

        compose.runOnIdle { assertEquals(1, markReadRequests) }
    }

    @Test fun readerNavigationDoesNotApplyStaleEntryStateToNewEntry() {
        var loadedEntryId by mutableStateOf<Long?>(1)
        var read by mutableStateOf<Boolean?>(true)
        var markReadRequests = 0

        compose.setContent {
            MarkEntryReadOnOpen(entryId = 2, loadedEntryId = loadedEntryId, read = read) {
                markReadRequests += 1
            }
        }

        compose.runOnIdle { read = false }
        compose.waitForIdle()
        compose.runOnIdle { assertEquals(0, markReadRequests) }

        compose.runOnIdle { loadedEntryId = 2 }
        compose.waitUntil(timeoutMillis = 5_000) { markReadRequests == 1 }
    }

    @Test fun sharedUrlShowsSubscriptionConfirmationAndCanBeDismissed() {
        var dismissed = false
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BrookletApplication

        compose.setContent {
            BrookletTheme(dynamicColor = false) {
                SubscribeScreen(
                    application = application,
                    accountId = 1,
                    url = "https://example.com/feed.xml",
                    onDismiss = { dismissed = true },
                )
            }
        }

        compose.onNodeWithText("Subscribe to this feed?").fetchSemanticsNode()
        compose.onNodeWithText("https://example.com/feed.xml").fetchSemanticsNode()
        compose.onNodeWithText("Not now").performClick()
        compose.runOnIdle { assertEquals(true, dismissed) }
    }

    private fun entry(title: String) = Entry(
        id = 1,
        accountId = 1,
        feedId = 1,
        feedTitle = "Test feed",
        categoryTitle = "Test category",
        title = title,
        url = "https://example.com/article",
        author = null,
        publishedAt = 0,
        html = "<p>Article text</p>",
        blocks = listOf(DocumentBlock.Paragraph("Article text")),
        read = false,
        starred = false,
        readingMinutes = 1,
    )

    @Test fun subscriptionConfirmationKeepsTheFullUrlAndCancelActionReachable() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BrookletApplication
        val url = "https://example.com/" + "section/".repeat(40) + "feed"
        var dismissed = false
        compose.setContent {
            BrookletTheme(dynamicColor = false) {
                androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.height(230.dp)) {
                    SubscribeScreen(app, 1, url) { dismissed = true }
                }
            }
        }
        compose.onNodeWithText(url).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Not now").performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(true, dismissed) }
    }
}
