package com.nedrichards.brooklet.wear

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.UUID
import com.nedrichards.brooklet.model.FailureKind
import com.nedrichards.brooklet.network.ApiException
import kotlinx.coroutines.runBlocking
import com.nedrichards.brooklet.wear.data.WearEntrySummary
import com.nedrichards.brooklet.wear.data.WearMutationEntity
import com.nedrichards.brooklet.wear.data.WearSyncStateEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearProvisioningTest {
    @Test fun readerIgnoresCacheBookkeepingButReflectsVisibleChanges() {
        val entry = com.nedrichards.brooklet.wear.data.WearEntryEntity(
            1, 1, "Journal", "Story", "https://example.invalid", null, 1, 1, "[]", 2,
            false, null, false, false, 1, null,
        )
        val state = entry.readerEntry()
        assertEquals(state, entry.copy(bodyLastAccessedAt = 10, lastOpenedAt = 10, undoUntil = 20).readerEntry())
        assertFalse(state == entry.copy(read = true).readerEntry())
        assertFalse(state == entry.copy(starred = true).readerEntry())
        assertFalse(state == entry.copy(bodyTruncated = true).readerEntry())
    }

    @Test fun startupRecoversOnlyUnscheduledDeliverableActions() {
        val read = WearMutationEntity(1, "READ", false, 10)
        val star = WearMutationEntity(2, "STARRED", true, 11)
        val rejected = read.copy(entryId = 3, lastError = "Rejected")
        assertEquals(listOf(read, star), listOf(read, rejected, star).readyForDelivery())
        assertTrue(listOf(rejected).readyForDelivery().isEmpty())
        fun delivery(state: WorkInfo.State) =
            WorkInfo(UUID.randomUUID(), state, setOf(WatchWorkIntent.ACTION_DELIVERY.name))
        assertTrue(needsActionRecovery(emptyList()))
        assertTrue(needsActionRecovery(listOf(delivery(WorkInfo.State.FAILED))))
        assertTrue(needsActionRecovery(listOf(
            WorkInfo(UUID.randomUUID(), WorkInfo.State.ENQUEUED, setOf(WatchWorkIntent.FOREGROUND.name)),
        )))
        for (state in listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED, WorkInfo.State.RUNNING)) {
            assertFalse(needsActionRecovery(listOf(delivery(state))))
        }
    }

    @Test fun queuedRetriesPreventAnotherRefreshButCompletedWorkDoesNot() {
        fun manual(state: WorkInfo.State) = WorkInfo(
            UUID.randomUUID(), state, setOf(WatchWorkIntent.USER_SYNC.name), runAttemptCount = 2,
        )
        val done = manual(WorkInfo.State.SUCCEEDED)
        assertEquals(WatchRefresh.Idle, refreshState(listOf(done)))
        assertEquals(WatchRefresh.Queued, refreshState(listOf(done, manual(WorkInfo.State.ENQUEUED))))
        assertEquals(WatchRefresh.Running, refreshState(listOf(manual(WorkInfo.State.RUNNING))))
        assertEquals(WatchRefresh.Idle, refreshState(listOf(
            WorkInfo(UUID.randomUUID(), WorkInfo.State.RUNNING, setOf(WatchWorkIntent.ACTION_DELIVERY.name)),
        )))
    }

    @Test fun blockedIntegrationDoesNotHoldPullOrRaceAccountReplacement() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val save = launch(start = CoroutineStart.UNDISPATCHED) {
            WearSyncCoordinator.integration { release.await() }
        }
        try {
            withTimeout(2_000) { WearSyncCoordinator.exclusive { Unit } }
            val replace = launch(start = CoroutineStart.UNDISPATCHED) {
                WearSyncCoordinator.changeAccount { check(release.isCompleted) }
            }
            assertFalse(replace.isCompleted)
            release.complete(Unit)
            withTimeout(2_000) { replace.join() }
        } finally {
            release.complete(Unit)
            save.join()
        }
    }

    @Test fun bodyCacheUsesContentRatherThanJustAnEntryTimestamp() {
        assertEquals(bodyFingerprint("same"), bodyFingerprint("same"))
        assertFalse(bodyFingerprint("old") == bodyFingerprint("new"))
    }

    @Test fun rejectedEntryDoesNotBlockItsNeighbours() = runBlocking {
        val delivered = mutableListOf<Int>()
        val rejected = mutableListOf<Int>()
        deliverBatch(listOf(1, 2, 3), send = {
            if (2 in it) throw ApiException(422, "Rejected", FailureKind.MALFORMED_REQUEST)
            delivered.addAll(it)
        }, reject = { id, _ -> rejected.add(id) })
        assertEquals(listOf(1, 3), delivered)
        assertEquals(listOf(2), rejected)
    }

    @Test fun transientAndAuthenticationErrorsDoNotSplitOrQuarantine() = runBlocking {
        for (kind in listOf(FailureKind.RETRYABLE, FailureKind.AUTHENTICATION)) {
            val error = ApiException(503, "Unavailable", kind)
            var attempts = 0
            val result = runCatching {
                deliverBatch(listOf(1, 2), send = { attempts++; throw error },
                    reject = { _, _ -> error("Must remain queued") })
            }
            assertEquals(error, result.exceptionOrNull())
            assertEquals(1, attempts)
        }
    }

    @Test fun cancelledReconnectCannotAuthorizeReplacement() {
        val session = ReconnectSession()
        session.requireActive()
        session.cancel()
        assertTrue(runCatching { session.requireActive() }.isFailure)
    }

    @Test
    fun `debug build with both local credentials provisions directly`() {
        assertTrue(
            shouldUseEmbeddedDevelopmentCredentials(
                isDebug = true,
                serverUrl = "https://miniflux.example",
                token = "development-token",
            ),
        )
    }

    @Test
    fun `release build never uses embedded development credentials`() {
        assertFalse(
            shouldUseEmbeddedDevelopmentCredentials(
                isDebug = false,
                serverUrl = "https://miniflux.example",
                token = "development-token",
            ),
        )
    }

    @Test
    fun `incomplete local credentials fall back to phone setup`() {
        assertFalse(shouldUseEmbeddedDevelopmentCredentials(true, "", "development-token"))
        assertFalse(shouldUseEmbeddedDevelopmentCredentials(true, "https://miniflux.example", ""))
    }

    @Test
    fun `reader marks unread article read only before keep unread is requested`() {
        assertFalse(shouldAutomaticallyMarkRead(true, true, false, inspect = true))
        assertTrue(shouldAutomaticallyMarkRead(hasRenderableContent = true, isUnread = true, keepUnreadRequested = false))
        assertFalse(shouldAutomaticallyMarkRead(hasRenderableContent = true, isUnread = true, keepUnreadRequested = true))
        assertFalse(shouldAutomaticallyMarkRead(hasRenderableContent = false, isUnread = true, keepUnreadRequested = false))
    }

    @Test fun `foreground pull appends behind action delivery instead of being discarded`() {
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, existingWorkPolicy(WatchWorkIntent.ACTION_DELIVERY))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, existingWorkPolicy(WatchWorkIntent.FOREGROUND))
        assertEquals(ExistingWorkPolicy.KEEP, existingWorkPolicy(WatchWorkIntent.USER_SYNC))
        assertEquals(ExistingWorkPolicy.REPLACE, existingWorkPolicy(WatchWorkIntent.BOOTSTRAP))
    }

    @Test fun `active reader coordinator tracks the entry protected from pruning`() {
        WearSyncCoordinator.readerOpened(42)
        assertEquals(42L, WearSyncCoordinator.activeReaderEntryId)
        WearSyncCoordinator.readerOpened(7)
        assertEquals(7L, WearSyncCoordinator.activeReaderEntryId)
        WearSyncCoordinator.readerClosed(7)
        assertEquals(42L, WearSyncCoordinator.activeReaderEntryId)
        WearSyncCoordinator.readerClosed(42)
        assertEquals(-1L, WearSyncCoordinator.activeReaderEntryId)
    }

    @Test
    fun `undo placeholder replaces its article without duplicating the row`() {
        val first = summary(1)
        val second = summary(2)

        val rows = inboxRows(listOf(first, second), InboxUndoState(index = 0, entry = first))

        assertTrue(rows[0] is InboxItem.Undo)
        assertTrue(rows[1] is InboxItem.Entry)
        assertEquals(2, rows.size)
    }

    private fun summary(id: Long) = WearEntrySummary(
        id = id,
        feedTitle = "Feed",
        title = "Article $id",
        publishedAt = id,
        read = false,
        starred = false,
        hasBody = true,
    )

    @Test fun foregroundPullWaitsForStalenessAndRespectsReconnect() {
        val last = 100L
        val fresh = WearSyncStateEntity(1, 0, null, true, "COMPLETE", last, null, last)
        val cutoff = last + 30 * 60 * 1000
        assertTrue(needsForegroundPull(null, cutoff))
        assertTrue(needsForegroundPull(fresh.copy(lastSuccessfulSyncAt = null), cutoff))
        assertFalse(needsForegroundPull(fresh, cutoff))
        assertTrue(needsForegroundPull(fresh, cutoff + 1))
        assertFalse(needsForegroundPull(fresh.copy(phase = "RECONNECT_REQUIRED"), cutoff + 1))
    }
}
