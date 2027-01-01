package com.nedrichards.brooklet

import com.nedrichards.brooklet.model.Entry
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class ArticleListSectionsTest {
    private val utc = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 8, 24)

    @Test fun groupsArticlesUnderFriendlyDateLabelsWithoutReorderingThem() {
        val entries = listOf(
            entry(3, "2026-08-24T18:00:00Z"),
            entry(2, "2026-08-24T09:00:00Z"),
            entry(1, "2026-08-23T20:00:00Z"),
            entry(0, "2025-12-31T20:00:00Z"),
        )

        val sections = articleDateSections(entries, today, utc, Locale.UK)

        assertEquals(listOf("Today", "Yesterday", "31 December 2025"), sections.map { it.label })
        assertEquals(listOf(3L, 2L), sections.first().entries.map { it.id })
    }

    @Test fun lazyListIndexIncludesStickyHeadersForPositionRestoration() {
        val entries = listOf(
            entry(3, "2026-08-24T18:00:00Z"),
            entry(2, "2026-08-24T09:00:00Z"),
            entry(1, "2026-08-23T20:00:00Z"),
        )

        val rows = ArticleRows(entries, articleDateSections(entries, today, utc, Locale.UK))
        assertEquals(listOf(3L, 2L, 1L), rows.ids)
        assertEquals(listOf(1, 2, 4), rows.ids.map(rows::position))
        assertEquals(null, rows.position(42))
        assertEquals(entries[2], rows.entry(1))
        assertEquals(null, rows.entry(42))
    }

    @Test fun londonMidnightAndClockChangesKeepEachHeadingInTheRightPlace() {
        val london = ZoneId.of("Europe/London")
        val entries = listOf(
            entry(7, "2026-10-26T00:00:00Z"),
            entry(6, "2026-10-25T23:59:59Z"),
            entry(5, "2026-10-25T01:30:00Z"),
            entry(4, "2026-10-25T00:30:00Z"),
            entry(3, "2026-10-24T23:00:00Z"),
            entry(2, "2026-10-24T22:59:59Z"),
            entry(1, "2026-03-29T23:00:00Z"),
            entry(0, "2026-03-29T22:59:59Z"),
        )
        val sections = articleDateSections(entries, today, london, Locale.UK)
        assertEquals(listOf(1, 4, 1, 1, 1), sections.map { it.entries.size })
        val rows = ArticleRows(entries, sections)
        assertEquals(listOf(1, 3, 4, 5, 6, 8, 10, 12), rows.ids.map(rows::position))
        assertEquals(entries.map { it.id }, rows.indices.keys.toList())
    }

    @Test fun emptyAndPreEpochListsHaveValidBoundaries() {
        assertEquals(emptyList<ArticleDateSection>(), articleDateSections(emptyList(), today, utc))
        val entries = listOf(entry(1, "1970-01-01T00:00:00Z"), entry(0, "1969-12-31T23:59:59.999Z"))
        assertEquals(listOf(1, 1), articleDateSections(entries, today, utc).map { it.entries.size })
    }

    private fun entry(id: Long, publishedAt: String) = Entry(
        id = id,
        accountId = 1,
        feedId = 1,
        feedTitle = "Feed",
        categoryTitle = "Category",
        title = "Entry $id",
        url = "https://example.com/$id",
        author = null,
        publishedAt = Instant.parse(publishedAt).toEpochMilli(),
        html = "",
        blocks = emptyList(),
        read = false,
        starred = false,
        readingMinutes = 1,
    )
}
