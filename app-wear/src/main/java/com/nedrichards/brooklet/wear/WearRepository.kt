package com.nedrichards.brooklet.wear

import com.nedrichards.brooklet.model.DocumentBlock
import com.nedrichards.brooklet.wear.data.WatchAction
import com.nedrichards.brooklet.wear.data.WearDao
import com.nedrichards.brooklet.wear.data.WearEntryEntity
import com.nedrichards.brooklet.wear.data.WearReaderPositionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

// Access timestamps and cache bookkeeping change on every open. Keep them out
// of the reader's state so touching a body does not recompose the article.
internal data class ReaderEntry(
    val title: String,
    val url: String,
    val bodyBytes: Int,
    val bodyTruncated: Boolean,
    val read: Boolean,
    val starred: Boolean,
)

internal fun WearEntryEntity.readerEntry() = ReaderEntry(title, url, bodyBytes, bodyTruncated, read, starred)

internal data class WearArticle(val entry: ReaderEntry?, val blocks: List<DocumentBlock>)

class WearRepository(
    private val dao: WearDao,
    private val scheduler: WearSyncScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    val hasAccount = dao.observeAccount().map { it != null }.distinctUntilChanged()
    val inbox = dao.observeInbox().distinctUntilChanged()
    val actions = dao.actions().distinctUntilChanged()
    fun recent() = dao.recent(clock() - com.nedrichards.brooklet.model.WatchCachePolicy().recentReadLifetimeMillis)

    suspend fun retry(action: WatchAction) {
        if (action.field == "KARAKEEP") return sendToKarakeep(action.entryId)
        dao.retryMutation(action.entryId, action.field)
        scheduler.enqueueActionDelivery()
    }

    val unreadCount = dao.observeUnreadCount()
    val syncState = dao.observeSyncState()
    val bodyBytes = dao.observeBodyBytes()
    suspend fun inboxSnapshot() = dao.inboxSnapshot(limit = 100)
    internal fun reader(id: Long) = flow {
        // The read flag, star and access time can change while the body stays the same.
        var previousBody: String? = null
        var decoded = emptyList<DocumentBlock>()
        dao.observeEntry(id).distinctUntilChanged().collect { entry ->
            if (entry?.blocksJson != previousBody) {
                previousBody = entry?.blocksJson
                decoded = blocks(previousBody.orEmpty())
            }
            emit(WearArticle(entry?.readerEntry(), decoded))
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    fun karakeep(entryId: Long) = dao.observeKarakeep(entryId)
    suspend fun readerPosition(entryId: Long) = dao.readerPosition(entryId)

    private fun blocks(value: String): List<DocumentBlock> = if (value.isBlank()) emptyList() else
        runCatching { json.decodeFromString<List<DocumentBlock>>(value) }.getOrDefault(emptyList())

    suspend fun setRead(id: Long, read: Boolean, undoUntil: Long? = null) {
        dao.setRead(id, read, clock(), undoUntil)
        scheduler.requestTileUpdate()
        scheduler.enqueueActionDelivery()
    }

    suspend fun setStarred(id: Long, starred: Boolean) {
        dao.setStarred(id, starred, clock())
        scheduler.requestTileUpdate()
        scheduler.enqueueActionDelivery()
    }

    suspend fun sendToKarakeep(id: Long) {
        dao.queueKarakeep(id, clock())
        scheduler.enqueueIntegration()
    }

    suspend fun touchBody(id: Long) = dao.touchBody(id, clock())

    suspend fun saveReaderPosition(entryId: Long, anchorItemIndex: Int, anchorItemScrollOffset: Int) {
        dao.upsertReaderPosition(
            WearReaderPositionEntity(entryId, anchorItemIndex, anchorItemScrollOffset, clock()),
        )
    }
}
