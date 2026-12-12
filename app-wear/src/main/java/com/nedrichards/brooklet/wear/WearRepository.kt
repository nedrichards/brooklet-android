package com.nedrichards.brooklet.wear

import com.nedrichards.brooklet.model.DocumentBlock
import com.nedrichards.brooklet.wear.data.WearDao
import com.nedrichards.brooklet.wear.data.WearEntryEntity
import com.nedrichards.brooklet.wear.data.WearReaderPositionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

internal data class WearArticle(val entry: WearEntryEntity?, val blocks: List<DocumentBlock>)

class WearRepository(
    private val dao: WearDao,
    private val scheduler: WearSyncScheduler,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    val hasAccount = dao.observeAccount().map { it != null }.distinctUntilChanged()
    val inbox = dao.observeInbox()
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
            emit(WearArticle(entry, decoded))
        }
    }.flowOn(Dispatchers.Default)

    fun karakeep(entryId: Long) = dao.observeKarakeep(entryId)
    suspend fun readerPosition(entryId: Long) = dao.readerPosition(entryId)

    private fun blocks(value: String): List<DocumentBlock> = if (value.isBlank()) emptyList() else
        runCatching { json.decodeFromString<List<DocumentBlock>>(value) }.getOrDefault(emptyList())

    suspend fun setRead(id: Long, read: Boolean) {
        dao.setRead(id, read, clock())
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
        scheduler.requestTileUpdate()
        scheduler.enqueueActionDelivery()
    }

    suspend fun touchBody(id: Long) = dao.touchBody(id, clock())

    suspend fun saveReaderPosition(entryId: Long, anchorItemIndex: Int, anchorItemScrollOffset: Int) {
        dao.upsertReaderPosition(
            WearReaderPositionEntity(entryId, anchorItemIndex, anchorItemScrollOffset, clock()),
        )
    }
}
