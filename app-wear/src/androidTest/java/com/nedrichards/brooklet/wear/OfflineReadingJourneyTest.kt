package com.nedrichards.brooklet.wear

import android.os.Debug
import android.os.SystemClock
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.MaterialTheme
import com.nedrichards.brooklet.model.WatchDocumentNormalizer
import com.nedrichards.brooklet.wear.data.WearEntryEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Opt in only on a disposable, unprovisioned debug install. Leaves the synthetic queue for inspection. */
class OfflineReadingJourneyTest {
    @get:Rule val compose = createComposeRule()

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText(text).assertIsDisplayed()
    }

    @Test fun readTenThenRecoverFromHistory() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("offlineJourney") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as BrookletWearApplication
        check(BuildConfig.DEBUG && BuildConfig.DEV_MINIFLUX_TOKEN.isEmpty())
        val dao = app.database.dao()
        val now = System.currentTimeMillis()
        runBlocking {
            check(dao.account() == null && dao.unreadCount() == 0 && dao.actions().first().isEmpty())
            dao.upsertEntries((1L..10L).map { id ->
                check(dao.entry(id) == null)
                val body = WatchDocumentNormalizer.normalize("<p>Field note $id</p>")
                WearEntryEntity(id, 1, "Field notes", "Story $id", "https://example.invalid/$id",
                    null, now - id * 60_000, now, body.blocksJson, body.byteSize, false, null, false, false, 1, null)
            })
        }
        val start = SystemClock.elapsedRealtime()
        val cpu = android.os.Process.getElapsedCpuTime()
        compose.setContent {
            val view = LocalView.current
            DisposableEffect(view) {
                val previous = view.keepScreenOn
                view.keepScreenOn = true
                onDispose { view.keepScreenOn = previous }
            }
            MaterialTheme { AppScaffold { WatchNavigation(app) } }
        }
        for (id in 1L..10L) {
            awaitText("Story $id")
            compose.onNodeWithText("Story $id").performClick()
            awaitText("Field note $id")
            compose.waitUntil(10_000) { runBlocking { dao.entry(id)?.read == true } }
            runBlocking {
                if (id <= 2) app.repository.setStarred(id, true)
                if (id == 3L) app.repository.sendToKarakeep(id)
            }
            Espresso.pressBack()
            awaitText("Brooklet")
        }
        compose.onNodeWithText("Brooklet").performClick()
        awaitText("Recently read")
        compose.onNodeWithText("Recently read").performClick()
        awaitText("Story 10")
        compose.onNodeWithText("Story 10").performClick()
        awaitText("Field note 10")
        runBlocking {
            assertEquals(10, dao.recent(now).first().size)
            assertEquals(12, dao.pendingMutations().size)
            assertEquals(1, dao.pendingKarakeep().size)
        }
        InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
            putString("stream", "readTen elapsedMs=${SystemClock.elapsedRealtime() - start} " +
                "processCpuMs=${android.os.Process.getElapsedCpuTime() - cpu} pssKiB=${Debug.getPss()}")
        })

        // A failed Keep unread must survive opening its details from Pending actions.
        val stamp = System.currentTimeMillis()
        runBlocking {
            dao.setRead(1, false, stamp)
            dao.recordMutationFailure(1, "READ", false, stamp, "Rejected")
        }
        Espresso.pressBack()
        awaitText("Recently read")
        Espresso.pressBack()
        awaitText("Brooklet")
        Espresso.pressBack()
        awaitText("Review failed actions")
        compose.onNodeWithText("Review failed actions").performClick()
        awaitText("Keep unread · Failed")
        compose.onNodeWithText("Keep unread · Failed").performClick()
        awaitText("Field note 1")
        Espresso.pressBack()
        awaitText("Pending actions")
        runBlocking {
            assertEquals(false, dao.entry(1)?.read)
            assertEquals(false, dao.actions().first().first { it.failed }.desiredValue)
        }
    }
}
