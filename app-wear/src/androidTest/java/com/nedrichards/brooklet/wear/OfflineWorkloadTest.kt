package com.nedrichards.brooklet.wear

import android.os.Debug
import android.os.SystemClock
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.nedrichards.brooklet.model.WatchCachePolicy
import com.nedrichards.brooklet.model.WatchDocumentNormalizer
import com.nedrichards.brooklet.wear.data.WearDatabase
import com.nedrichards.brooklet.wear.data.WearEntryEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Device-side processing counts. No account, network, display, or production database. */
class OfflineWorkloadTest {
    @Test fun measureCachedReadingAndOverlappingPull() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, WearDatabase::class.java).build()
        try {
            val dao = db.dao()
            val html = (1L..100L).associateWith { id ->
                "<h2>Journey $id</h2>" + "<p>The next train stops beside the river.</p>".repeat(30)
            }
            val rows = html.map { (id, content) ->
                val doc = WatchDocumentNormalizer.normalize(content)
                WearEntryEntity(id, 1, "Travel", "Journey $id", "https://example.invalid/$id",
                    null, id, id, doc.blocksJson, doc.byteSize, false, null, false, false, 1, null,
                    bodyFingerprint = bodyFingerprint(content))
            }
            dao.mergeRemoteEntries(rows)
            val start = SystemClock.elapsedRealtime()
            val cpu = android.os.Process.getElapsedCpuTime()
            val before = db.openHelper.writableDatabase.query("SELECT total_changes()").use {
                it.moveToFirst()
                it.getLong(0)
            }
            for (id in 100L downTo 91L) {
                assertEquals(id, dao.inboxSnapshot(100).first().id)
                dao.touchBody(id, id)
                dao.setRead(id, true, id)
                if (id >= 99) dao.setStarred(id, true, id)
                if (id == 98L) dao.queueKarakeep(id, id)
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            val processCpu = android.os.Process.getElapsedCpuTime() - cpu
            val writes = db.openHelper.writableDatabase.query("SELECT total_changes()").use {
                it.moveToFirst()
                it.getLong(0) - before
            }
            val cached = dao.cachedBodies(html.keys.toList()).associate { it.id to it.bodyFingerprint }
            val hits = html.count { (id, content) -> cached[id] == bodyFingerprint(content) }
            assertEquals(100, hits)
            dao.mergeRemoteEntries(rows.map { it.copy(blocksJson = "", bodyBytes = 0) })
            val budget = dao.enforceCachePolicy(WatchCachePolicy(), 100)
            assertEquals(13, dao.actions().first().size)
            assertEquals(90, dao.unreadCount())
            assertEquals(rows.sumOf { it.bodyBytes.toLong() }, budget.remainingBodyBytes)
            instrumentation.sendStatus(2, android.os.Bundle().apply {
                putString("stream", "tenReads elapsedMs=$elapsed cpuMs=$processCpu sqliteChanges=$writes " +
                    "cachedBodies=$hits bodyBytes=${budget.remainingBodyBytes} pssKiB=${Debug.getPss()}")
            })
        } finally {
            db.close()
        }
    }
}
