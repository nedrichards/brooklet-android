package com.nedrichards.brooklet

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nedrichards.brooklet.model.Entry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class ArticleDateSection(
    val date: LocalDate,
    val label: String,
    val entries: List<Entry>,
)

internal fun articleDateSections(
    entries: List<Entry>,
    today: LocalDate = LocalDate.now(),
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): List<ArticleDateSection> {
    if (entries.isEmpty()) return emptyList()
    val currentYear = DateTimeFormatter.ofPattern("EEEE, d MMMM", locale)
    val earlierYear = DateTimeFormatter.ofPattern("d MMMM yyyy", locale)
    val yesterday = today.minusDays(1)
    // All article queries return newest first. Find each local midnight just once,
    // including on 23- and 25-hour days, and share the immutable summary list.
    return buildList {
        var first = 0
        while (first < entries.size) {
            val date = Instant.ofEpochMilli(entries[first].publishedAt).atZone(zoneId).toLocalDate()
            val midnight = date.atStartOfDay(zoneId).toEpochSecond()
            var end = first + 1
            while (end < entries.size && Math.floorDiv(entries[end].publishedAt, 1000L) >= midnight) end++
            val label = when (date) {
                today -> "Today"
                yesterday -> "Yesterday"
                else -> date.format(if (date.year == today.year) currentYear else earlierYear)
            }
            add(ArticleDateSection(date, label, entries.subList(first, end)))
            first = end
        }
    }
}

/** Publish headlines, date headers and keyboard offsets as one consistent snapshot. */
internal class ArticleRows(
    val entries: List<Entry>,
    val sections: List<ArticleDateSection>,
) {
    val ids = entries.map { it.id }
    val indices: Map<Long, Int> = LinkedHashMap<Long, Int>(ids.size).apply {
        ids.forEachIndexed { index, id -> put(id, index) }
    }
    // The hidden leading Inbox heading also occupies a lazy-list slot.
    private val positions = IntArray(entries.size).also { offsets ->
        var index = 0
        sections.forEachIndexed { heading, section ->
            repeat(section.entries.size) {
                offsets[index] = index + heading + 1
                index++
            }
        }
    }

    fun position(id: Long) = indices[id]?.let { positions[it] }
    fun positionAt(index: Int) = positions[index]
    fun entry(id: Long) = indices[id]?.let(entries::get)
}

@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.articleItems(
    sections: List<ArticleDateSection>,
    showLeadingHeader: Boolean = true,
    itemContent: @Composable LazyItemScope.(Entry) -> Unit,
) {
    sections.forEachIndexed { index, section ->
        stickyHeader(key = "date-${section.date}", contentType = "date") {
            if (index > 0 || showLeadingHeader) {
                Surface(
                    modifier = Modifier.animateItem().fillMaxWidth().semantics { heading() },
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                ) {
                    Text(
                        section.label,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        items(section.entries, key = { it.id }, contentType = { "headline" }, itemContent = itemContent)
    }
}
