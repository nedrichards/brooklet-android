package com.nedrichards.brooklet.model

import kotlinx.serialization.Serializable

typealias AccountId = Long
typealias EntryId = Long

@Serializable data class Category(val id: Long, val title: String)
@Serializable data class Feed(val id: Long, val categoryId: Long, val title: String, val siteUrl: String, val feedUrl: String)

data class Entry(
    val id: EntryId,
    val accountId: AccountId,
    val feedId: Long,
    val feedTitle: String,
    val categoryTitle: String,
    val title: String,
    val url: String,
    val author: String?,
    val publishedAt: Long,
    val html: String,
    val blocks: List<DocumentBlock>,
    val read: Boolean,
    val starred: Boolean,
    val readingMinutes: Int,
    val deliveryState: DeliveryState? = null,
    val deliveryError: String? = null,
)

@Serializable data class DocumentLink(val text: String, val url: String)

@Serializable sealed interface DocumentBlock {
    @Serializable data class Heading(val level: Int, val text: String, val html: String? = null, val links: List<DocumentLink> = emptyList()) : DocumentBlock
    @Serializable data class Paragraph(val text: String, val html: String? = null, val links: List<DocumentLink> = emptyList()) : DocumentBlock
    @Serializable data class Quote(val text: String, val html: String? = null, val links: List<DocumentLink> = emptyList()) : DocumentBlock
    @Serializable data class Code(val text: String, val language: String? = null) : DocumentBlock
    @Serializable data class ListItem(val text: String, val ordered: Boolean, val html: String? = null, val links: List<DocumentLink> = emptyList(), val ordinal: Int? = null, val depth: Int = 0) : DocumentBlock
    @Serializable data class Caption(val text: String, val html: String? = null, val links: List<DocumentLink> = emptyList()) : DocumentBlock
    @Serializable data class Table(val rows: List<List<String>>, val cells: List<TableCell> = emptyList()) : DocumentBlock
    @Serializable data class Image(val url: String, val description: String?) : DocumentBlock
}

enum class MutationField { READ, STARRED }
enum class DeliveryState { QUEUED, SENDING, SAVED, NEEDS_ATTENTION }
enum class KarakeepRoute { MINIFLUX, DIRECT }
data class ReaderPosition(val entryId: EntryId, val firstVisibleBlock: Int, val offsetPx: Int)
data class SyncStatus(val running: Boolean = false, val queuedMutations: Int = 0, val lastSuccessfulSyncAt: Long? = null, val error: String? = null)

@Serializable data class TableCell(val row: Int, val column: Int, val text: String, val html: String? = null, val header: Boolean = false, val rowSpan: Int = 1, val columnSpan: Int = 1)
