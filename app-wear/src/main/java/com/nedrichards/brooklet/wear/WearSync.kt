package com.nedrichards.brooklet.wear

import com.nedrichards.brooklet.network.serviceError
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.Operation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.emitAll
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import com.nedrichards.brooklet.model.FailureKind
import com.nedrichards.brooklet.model.MinifluxEntryQuery
import com.nedrichards.brooklet.model.MinifluxEntryStatus
import com.nedrichards.brooklet.model.WatchCachePolicy
import com.nedrichards.brooklet.model.WatchDocumentNormalizer
import com.nedrichards.brooklet.model.incrementalStart
import com.nedrichards.brooklet.network.ApiException
import com.nedrichards.brooklet.network.EntryDto
import com.nedrichards.brooklet.network.MinifluxClient
import com.nedrichards.brooklet.wear.data.WearDao
import com.nedrichards.brooklet.wear.data.WearDatabase
import com.nedrichards.brooklet.wear.data.WearEntryEntity
import com.nedrichards.brooklet.wear.data.WearMutationEntity
import com.nedrichards.brooklet.wear.data.WearSyncStateEntity
import com.nedrichards.brooklet.wear.data.WearTokenCipher
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class WatchWorkIntent(val pulls: Boolean, val retries: Boolean) {
    ACTION_DELIVERY(false, true),
    FOREGROUND(true, false),
    USER_SYNC(true, true),
    PERIODIC(true, false),
    BOOTSTRAP(true, true),
}

internal fun existingWorkPolicy(intent: WatchWorkIntent): ExistingWorkPolicy = when (intent) {
    WatchWorkIntent.ACTION_DELIVERY, WatchWorkIntent.FOREGROUND -> ExistingWorkPolicy.APPEND_OR_REPLACE
    WatchWorkIntent.USER_SYNC -> ExistingWorkPolicy.KEEP
    WatchWorkIntent.BOOTSTRAP -> ExistingWorkPolicy.REPLACE
    WatchWorkIntent.PERIODIC -> error("Periodic work uses ExistingPeriodicWorkPolicy")
}

internal fun List<WearMutationEntity>.readyForDelivery() = filter { it.lastError == null }

internal fun needsActionRecovery(work: List<WorkInfo>) = work.none {
    !it.state.isFinished && WatchWorkIntent.ACTION_DELIVERY.name in it.tags
}

internal fun needsForegroundPull(sync: WearSyncStateEntity?, now: Long): Boolean {
    if (sync?.phase == "RECONNECT_REQUIRED") return false
    val lastSuccess = sync?.lastSuccessfulSyncAt ?: return true
    return now - lastSuccess !in 0..TimeUnit.MINUTES.toMillis(30)
}

// Only read/star setters are idempotent. Never replay integration POSTs here.
internal suspend fun <T> deliverBatch(
    rows: List<T>,
    send: suspend (List<T>) -> Unit,
    reject: suspend (T, ApiException) -> Unit,
) {
    try {
        send(rows)
    } catch (error: ApiException) {
        if (error.kind != FailureKind.MALFORMED_REQUEST) throw error
        if (rows.size == 1) reject(rows.single(), error)
        else rows.chunked((rows.size + 1) / 2).forEach { deliverBatch(it, send, reject) }
    }
}

// Bump the prefix when the watch document format or normalization changes.
internal fun bodyFingerprint(html: String): String = "1:" + java.util.Base64.getEncoder()
    .encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(html.encodeToByteArray()))

class WearSyncEngine(
    private val dao: WearDao,
    private val cipher: WearTokenCipher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val clients: (String, String) -> MinifluxClient = { url, token -> MinifluxClient(url, token) },
) {

    suspend fun run(pull: Boolean = true, activeEntryId: () -> Long = { -1 }) {
        val account = dao.account() ?: return
        // A pull may already have drained the queue during the debounce window.
        // An empty delivery must not clear a failed pull's recovery prompt.
        val actions = dao.pendingMutations().readyForDelivery()
        if (!pull && actions.isEmpty()) return
        try {
            state("CONNECTING")
            val token = cipher.decrypt(WearTokenCipher.Encrypted(account.tokenCiphertext, account.tokenIv))
            val client = clients(account.serverUrl, token)
            state("PUSHING_ACTIONS")
            push(client, actions)
            if (pull) {
                if (dao.syncState()?.bootstrapped != true) bootstrap(client) else incrementalPull(client)
                state("PRUNING")
                dao.enforceCachePolicy(WatchCachePolicy(), clock(), activeEntryId())
            }
            state("COMPLETE", lastSuccess = if (pull) clock() else null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val reconnect = error is ApiException && error.kind == FailureKind.AUTHENTICATION
            state(if (reconnect) "RECONNECT_REQUIRED" else "ERROR", error = serviceError(error))
            throw error
        }
    }

    suspend fun fetchBody(entryId: Long): Boolean {
        val account = dao.account() ?: return false
        try {
            val token = cipher.decrypt(WearTokenCipher.Encrypted(account.tokenCiphertext, account.tokenIv))
            val dto = clients(account.serverUrl, token).entry(entryId)
            if (MinifluxEntryStatus.fromWire(dto.status) == MinifluxEntryStatus.REMOVED) {
                dao.mergeRemotePage(emptyList(), listOf(entryId))
                return false
            }
            if (MinifluxEntryStatus.fromWire(dto.status) == null) return false
            dao.mergeRemoteEntries(listOf(map(dto)))
            dao.touchBody(entryId, clock())
            dao.enforceCachePolicy(WatchCachePolicy(), clock(), entryId)
            return dao.entry(entryId)?.bodyBytes?.let { it > 0 } == true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            val reconnect = error is ApiException && error.kind == FailureKind.AUTHENTICATION
            state(if (reconnect) "RECONNECT_REQUIRED" else "ERROR", error = serviceError(error))
            throw error
        }
    }

    private suspend fun bootstrap(client: MinifluxClient) {
        state("BOOTSTRAPPING")
        val highWater = client.entries(MinifluxEntryQuery(order = "changed_at", limit = 1))
            .entries.firstOrNull()?.changedAt?.let { Instant.parse(it).epochSecond } ?: 0
        val unread = client.entries(
            MinifluxEntryQuery(status = MinifluxEntryStatus.UNREAD, order = "published_at", limit = 100),
        )
        dao.mergeRemoteEntries(unread.entries.map { map(it) })
        dao.upsertSyncState(
            WearSyncStateEntity(
                changedAfterEpochSeconds = highWater,
                bootstrapHighWaterEpochSeconds = highWater,
                bootstrapped = true,
                phase = "PULLING_ENTRIES",
                lastSuccessfulSyncAt = null,
                error = null,
                updatedAt = clock(),
            ),
        )
        // The next sync overlaps this pre-bootstrap high-water mark, so changes
        // racing the unread snapshot are observed rather than skipped.
        incrementalPull(client)
    }

    private suspend fun incrementalPull(client: MinifluxClient) {
        val previous = dao.syncState()
        val cursor = previous?.changedAfterEpochSeconds ?: 0
        val overlap = incrementalStart(cursor)
        var offset = 0
        var newest = cursor
        state("PULLING_ENTRIES")
        do {
            val page = client.entries(
                MinifluxEntryQuery(changedAfterEpochSeconds = overlap, limit = 100, offset = offset),
            )
            page.entries.forEach { newest = maxOf(newest, Instant.parse(it.changedAt).epochSecond) }
            val removed = page.entries.filter {
                MinifluxEntryStatus.fromWire(it.status) == MinifluxEntryStatus.REMOVED
            }.map { it.id }
            val cached = dao.cachedBodies(page.entries.map { it.id }).associate { it.id to it.bodyFingerprint }
            dao.mergeRemotePage(
                page.entries.filter {
                    MinifluxEntryStatus.fromWire(it.status) in setOf(MinifluxEntryStatus.UNREAD, MinifluxEntryStatus.READ)
                }.map { map(it, cached[it.id]) },
                removed,
            )
            offset += page.entries.size
        } while (page.entries.isNotEmpty() && offset < page.total)
        dao.upsertSyncState(
            WearSyncStateEntity(
                changedAfterEpochSeconds = newest,
                bootstrapHighWaterEpochSeconds = previous?.bootstrapHighWaterEpochSeconds,
                bootstrapped = true,
                phase = "PULLING_ENTRIES",
                lastSuccessfulSyncAt = previous?.lastSuccessfulSyncAt,
                error = null,
                updatedAt = clock(),
            ),
        )
    }

    private suspend fun push(client: MinifluxClient, actions: List<WearMutationEntity>) {
        actions.groupBy { it.field to it.desiredValue }.forEach { (key, values) ->
            values.chunked(MinifluxClient.MUTATION_BATCH_SIZE).forEach { batch ->
                deliverBatch(batch, send = { rows ->
                    val ids = rows.map { it.entryId }
                    if (key.first == "READ") client.setRead(ids, key.second) else client.setStarred(ids, key.second)
                    dao.acknowledgeMutations(ids, key.first, key.second)
                }, reject = { row, error ->
                    dao.recordMutationFailure(row.entryId, row.field, row.desiredValue, row.createdAt, serviceError(error))
                })
            }
        }
    }

    // Integration backoff must never stall the read/star queue or a feed pull.
    internal suspend fun deliverIntegrations() {
        val account = dao.account() ?: return
        val items = dao.pendingKarakeep()
        if (items.isEmpty()) return
        val token = cipher.decrypt(WearTokenCipher.Encrypted(account.tokenCiphertext, account.tokenIv))
        val client = clients(account.serverUrl, token)
        for (item in items) {
            try {
                client.saveToIntegration(item.entryId)
                dao.acknowledgeKarakeep(item.entryId)
            } catch (error: ApiException) {
                if (error.kind == FailureKind.RETRYABLE) throw error
                dao.recordKarakeepFailure(item.entryId, serviceError(error))
            }
        }
    }

    private suspend fun map(dto: EntryDto, cached: String? = null): WearEntryEntity = withContext(Dispatchers.Default) {
        val fingerprint = bodyFingerprint(dto.content)
        // An empty body tells mergeRemoteEntries to preserve the cached document.
        val document = if (cached == fingerprint) null else WatchDocumentNormalizer.normalize(dto.content)
        WearEntryEntity(
            id = dto.id,
            feedId = dto.feedId,
            feedTitle = dto.feed?.title.orEmpty(),
            title = dto.title,
            url = dto.url,
            author = dto.author,
            publishedAt = Instant.parse(dto.publishedAt).toEpochMilli(),
            changedAt = Instant.parse(dto.changedAt).toEpochMilli(),
            blocksJson = document?.blocksJson.orEmpty(),
            bodyFingerprint = fingerprint,
            bodyBytes = document?.byteSize ?: 0,
            bodyTruncated = document?.truncated ?: false,
            bodyLastAccessedAt = null,
            read = dto.status == "read",
            starred = dto.starred,
            readingMinutes = dto.readingTime.coerceAtLeast(1),
            lastOpenedAt = null,
        )
    }

    private suspend fun state(phase: String, error: String? = null, lastSuccess: Long? = null) {
        val old = dao.syncState()
        dao.upsertSyncState(
            WearSyncStateEntity(
                changedAfterEpochSeconds = old?.changedAfterEpochSeconds ?: 0,
                bootstrapHighWaterEpochSeconds = old?.bootstrapHighWaterEpochSeconds,
                bootstrapped = old?.bootstrapped ?: false,
                phase = phase,
                lastSuccessfulSyncAt = lastSuccess ?: old?.lastSuccessfulSyncAt,
                error = error,
                updatedAt = clock(),
            ),
        )
    }

}

class WearSyncScheduler(context: Context) {
    private val appContext = context.applicationContext
    private val work = WorkManager.getInstance(appContext)
    // Observe periodic work as well as the foreground/action chain.
    internal val syncWork get() = combine(
        work.getWorkInfosForUniqueWorkFlow(MANUAL),
        work.getWorkInfosForUniqueWorkFlow(SYNC),
        work.getWorkInfosForUniqueWorkFlow(PERIODIC),
    ) { manual, foreground, periodic -> manual + foreground + periodic }
    @Volatile private var lastUserRequest: Pair<UUID, Operation>? = null

    internal fun userSyncWork(id: UUID) = flow<WorkInfo?> {
        // Enqueue is asynchronous. Only interpret a missing row as cancellation
        // after WorkManager has committed this request.
        val pending = lastUserRequest?.takeIf { it.first == id }
        try {
            pending?.second?.await()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emit(null)
            return@flow
        }
        // KEEP may have coalesced this gesture with an earlier request.
        val rows = work.getWorkInfosForUniqueWorkFlow(MANUAL).first()
        val actual = rows.firstOrNull { it.id == id } ?: rows.firstOrNull { !it.state.isFinished }
        emitAll(work.getWorkInfoByIdFlow(actual?.id ?: id))
    }
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    private val periodicNetwork = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()

    fun enqueueIntegration(recover: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<WearIntegrationWorker>()
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        // A tap during an in-flight POST needs a successor. Startup recovery only
        // needs to replace missing work, never interrupt an existing retry.
        val policy = if (recover) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.APPEND_OR_REPLACE
        work.enqueueUniqueWork(INTEGRATION, policy, request)
    }

    internal suspend fun recoverActionDelivery() {
        if (needsActionRecovery(work.getWorkInfosForUniqueWorkFlow(SYNC).first())) {
            enqueueActionDelivery(recover = true)
        }
    }

    fun enqueueActionDelivery(recover: Boolean = false) {
        val request = OneTimeWorkRequestBuilder<WearActionDebounceWorker>()
            .setInitialDelay(2, TimeUnit.SECONDS)
            .build()
        val policy = if (recover) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE
        work.enqueueUniqueWork(ACTION_DEBOUNCE, policy, request)
    }

    internal suspend fun enqueueActionWorker() {
        // Keep the debounce job alive until its successor is durable.
        enqueue(WatchWorkIntent.ACTION_DELIVERY).second.await()
    }

    fun enqueueForeground() = enqueue(WatchWorkIntent.FOREGROUND).first
    fun enqueueUserSync() = enqueue(WatchWorkIntent.USER_SYNC).first
    fun enqueueBootstrap() = enqueue(WatchWorkIntent.BOOTSTRAP).first

    private fun enqueue(intent: WatchWorkIntent): Pair<UUID, Operation> {
        val request = OneTimeWorkRequestBuilder<WearSyncWorker>()
            .addTag(intent.name)
            .setInputData(workDataOf("intent" to intent.name))
            .setConstraints(network)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        val name = if (intent == WatchWorkIntent.USER_SYNC) MANUAL else SYNC
        val operation = work.enqueueUniqueWork(name, existingWorkPolicy(intent), request)
        val submission = request.id to operation
        if (intent == WatchWorkIntent.USER_SYNC) lastUserRequest = submission
        return submission
    }

    fun ensurePeriodic() {
        val request = PeriodicWorkRequestBuilder<WearSyncWorker>(6, TimeUnit.HOURS, 2, TimeUnit.HOURS)
            .addTag(WatchWorkIntent.PERIODIC.name)
            .setInputData(workDataOf("intent" to WatchWorkIntent.PERIODIC.name))
            .setConstraints(periodicNetwork)
            .build()
        work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancelAll() {
        work.cancelUniqueWork(MANUAL)
        work.cancelUniqueWork(INTEGRATION)
        work.cancelUniqueWork(SYNC)
        work.cancelUniqueWork(ACTION_DEBOUNCE)
        work.cancelUniqueWork(PERIODIC)
    }

    suspend fun cancelAllAndAwait() {
        work.cancelUniqueWork(MANUAL).await()
        work.cancelUniqueWork(INTEGRATION).await()
        work.cancelUniqueWork(SYNC).await()
        work.cancelUniqueWork(ACTION_DEBOUNCE).await()
        work.cancelUniqueWork(PERIODIC).await()
    }

    fun requestTileUpdate() {
        TileService.getUpdater(appContext).requestUpdate(BrookletInboxTileService::class.java)
    }

    companion object {
        const val MANUAL = "brooklet-watch-manual"
        const val INTEGRATION = "brooklet-watch-integration"
        const val SYNC = "brooklet-watch-sync"
        const val ACTION_DEBOUNCE = "brooklet-watch-action-debounce"
        const val PERIODIC = "brooklet-watch-periodic-6h"
    }
}

class WearIntegrationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = WearSyncCoordinator.integration {
        try {
            WearSyncEngine(WearDatabase.getInstance(applicationContext).dao(), WearTokenCipher())
                .deliverIntegrations()
            Result.success()
        } catch (error: CancellationException) {
            throw error
        } catch (_: java.io.IOException) {
            Result.retry()
        } catch (_: ApiException) {
            Result.retry()
        } catch (_: Exception) {
            Result.failure()
        }
    }
}

class WearSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = WearSyncCoordinator.exclusive {
        val intent = inputData.getString("intent")?.let { runCatching { WatchWorkIntent.valueOf(it) }.getOrNull() }
            ?: WatchWorkIntent.FOREGROUND
        val dao = WearDatabase.getInstance(applicationContext).dao()
        // Bootstrap or another pull may have finished while this request was queued.
        if (intent == WatchWorkIntent.FOREGROUND && !needsForegroundPull(dao.syncState(), System.currentTimeMillis())) {
            return@exclusive Result.success()
        }
        try {
            try {
                WearSyncEngine(dao, WearTokenCipher()).run(
                    pull = intent.pulls,
                    activeEntryId = { WearSyncCoordinator.activeReaderEntryId },
                )
                // Publish only real pull completions. Periodic WorkManager requests never enter
                // SUCCEEDED and discard result output, so their WorkInfo cannot signal arrival.
                if (intent.pulls) WearSyncCoordinator.pullCompleted()
                Result.success()
            } catch (error: ApiException) {
                if (intent.retries && error.kind == FailureKind.RETRYABLE) Result.retry() else Result.failure()
            } catch (_: java.io.IOException) {
                if (intent.retries) Result.retry() else Result.success()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The engine already stored a safe diagnostic. Keep raw response data out of worker logs.
                Result.failure()
            }
        } finally {
            WearSyncScheduler(applicationContext).requestTileUpdate()
        }
    }

}

/** Serializes account replacement/deletion, worker sync, and direct body fetch. */
object WearSyncCoordinator {
    private val mutex = Mutex()
    private val integrationMutex = Mutex()

    internal suspend fun <T> integration(block: suspend () -> T): T = integrationMutex.withLock { block() }

    internal suspend fun <T> changeAccount(block: suspend () -> T): T = exclusive { integration(block) }
    private val completedPulls = MutableStateFlow(0L)
    internal val pullCompletions = completedPulls.asStateFlow()
    internal fun pullCompleted() { completedPulls.value += 1 }

    private val openReaderEntries = linkedSetOf<Long>()
    @Volatile var activeReaderEntryId: Long = -1
        private set

    @Synchronized
    fun readerOpened(entryId: Long) {
        openReaderEntries.remove(entryId)
        openReaderEntries.add(entryId)
        activeReaderEntryId = entryId
    }

    @Synchronized
    fun readerClosed(entryId: Long) {
        openReaderEntries.remove(entryId)
        activeReaderEntryId = openReaderEntries.lastOrNull() ?: -1
    }

    suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { block() }
}

class WearActionDebounceWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        WearSyncScheduler(applicationContext).enqueueActionWorker()
        return Result.success()
    }
}
