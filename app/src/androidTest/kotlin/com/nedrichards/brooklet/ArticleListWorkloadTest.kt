package com.nedrichards.brooklet

import android.os.Debug
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.nedrichards.brooklet.model.Entry
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Isolate list preparation and arrival detection from Room, rendering and network costs. */
class ArticleListWorkloadTest {
    @Test fun repeatedTriage() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("listWorkload") == "true")
        val fixture = (1L..20_000L).map { id ->
            Entry(
                id = id, accountId = 1, feedId = id % 100, feedTitle = "Feed ${id % 100}",
                categoryTitle = "", title = "Headline $id", url = "https://example.com/$id",
                author = null, publishedAt = 1_800_000_000_000L - id * 600_000L,
                html = "", blocks = emptyList(), read = false, starred = false, readingMinutes = 3,
            )
        }
        for (size in listOf(150, 1_000, 5_000, 20_000)) {
            val tracker = InboxObservationTracker()
            val baseline = InboxObservationTracker()
            val rebuilding = mutableListOf<Long>()
            val preparation = mutableListOf<Long>()
            val arrivals = mutableListOf<Long>()
            val samples = if (size == 20_000) 20 else 100
            repeat(samples + 5) { removed ->
                val entries = fixture.subList(removed, size)
                val start = Debug.threadCpuTimeNanos()
                val rows = ArticleRows(entries, articleDateSections(entries))
                val built = Debug.threadCpuTimeNanos()
                fun observe(reuse: Boolean) {
                    val before = Debug.threadCpuTimeNanos()
                    val count = if (reuse) tracker.observe(rows.indices.keys) else baseline.observe(rows.ids.toSet())
                    val elapsed = Debug.threadCpuTimeNanos() - before
                    assertEquals(0, count)
                    if (removed >= 5) (if (reuse) arrivals else rebuilding).add(elapsed / 1000)
                }
                observe(removed % 2 == 0)
                observe(removed % 2 != 0)
                assertEquals(entries.first(), rows.entry(entries.first().id))
                if (removed >= 5) {
                    preparation += (built - start) / 1000
                }
            }
            fun summary(times: List<Long>): String {
                val sorted = times.sorted()
                return "${sorted[samples / 2]}/${sorted[samples * 95 / 100 - 1]}"
            }
            Log.i("BrookletList", "start=$size n=$samples CPU us p50/p95 prepare=${summary(preparation)} rebuild=${summary(rebuilding)} reuse=${summary(arrivals)}")
        }
    }
}
