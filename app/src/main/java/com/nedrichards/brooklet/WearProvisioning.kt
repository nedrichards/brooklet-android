package com.nedrichards.brooklet

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.nedrichards.brooklet.database.TokenCipher
import com.nedrichards.brooklet.model.WEAR_PROVISIONING_ACK_PATH
import com.nedrichards.brooklet.model.WEAR_PROVISIONING_PATH
import com.nedrichards.brooklet.model.WEAR_PROVISIONING_REQUEST_PATH
import com.nedrichards.brooklet.model.WearProvisioningAcknowledgementV1
import com.nedrichards.brooklet.model.WearProvisioningRequestV1
import com.nedrichards.brooklet.model.WearProvisioningV1
import com.nedrichards.brooklet.model.WEAR_REQUEST_LIFETIME_MS
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class PendingWearSetup(
    val nodeId: String,
    val displayName: String,
    val nonce: String,
    val requestedAt: Long,
    val status: String = "Waiting for confirmation",
    val sentGeneration: Long? = null,
) {
    fun canApprove(now: Long) = sentGeneration == null && now - requestedAt in 0..WEAR_REQUEST_LIFETIME_MS

    internal fun acknowledge(node: String, ack: WearProvisioningAcknowledgementV1): PendingWearSetup {
        if (nodeId != node || nonce != ack.nonce || sentGeneration != ack.accountGeneration) return this
        return copy(status = if (ack.success) "Connected" else {
            "Setup failed: ${ack.failure?.name?.lowercase()?.replace('_', ' ') ?: "unknown error"}"
        })
    }
}

class WearProvisioningController(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _pending = MutableStateFlow<List<PendingWearSetup>>(emptyList())
    val pending: StateFlow<List<PendingWearSetup>> = _pending.asStateFlow()

    init {
        // Static capability metadata enables discovery before Brooklet opens;
        // the runtime copy makes setup robust after an app update as well.
        scope.launch {
            runCatching {
                Wearable.getCapabilityClient(context)
                    .addLocalCapability(PHONE_CAPABILITY)
                    .awaitResult()
            }
        }
    }

    fun clearRequests() {
        _pending.value = emptyList()
    }

    suspend fun receiveRequest(sourceNodeId: String, bytes: ByteArray) {
        val request = runCatching { json.decodeFromString<WearProvisioningRequestV1>(bytes.decodeToString()) }.getOrNull() ?: return
        if (request.watchNodeId != sourceNodeId || request.nonce.length < 16) return
        if (System.currentTimeMillis() - request.issuedAtEpochMillis !in 0..WEAR_REQUEST_LIFETIME_MS) return
        val node = runCatching { Wearable.getNodeClient(context).connectedNodes.awaitResult().firstOrNull { it.id == sourceNodeId } }.getOrNull()
        val watch = PendingWearSetup(sourceNodeId, node?.displayName ?: "Brooklet watch", request.nonce, request.issuedAtEpochMillis)
        if (!watch.canApprove(System.currentTimeMillis())) return
        _pending.update { all ->
            val existing = all.find { it.nodeId == sourceNodeId }
            if (existing != null && existing.requestedAt >= watch.requestedAt) all
            else all.filterNot { it.nodeId == sourceNodeId } + watch
        }
        scope.launch {
            delay(watch.requestedAt + WEAR_REQUEST_LIFETIME_MS + 1 - System.currentTimeMillis())
            _pending.update { all -> all.filterNot { it.nodeId == sourceNodeId && it.nonce == request.nonce } }
        }
    }

    suspend fun provision(watch: PendingWearSetup) {
        require(watch.canApprove(System.currentTimeMillis()) && watch in pending.value)
        val account = requireNotNull((context.applicationContext as BrookletApplication).database.dao().account())
        val token = kotlinx.coroutines.withContext(Dispatchers.IO) {
            TokenCipher().decrypt(TokenCipher.Encrypted(account.tokenCiphertext, account.tokenIv))
        }
        val payload = WearProvisioningV1(watch.nonce, account.serverUrl, token, account.createdAt.coerceAtLeast(1))
        // Claim exactly the request shown to the user, even if Room or Keystore suspended.
        val sending = watch.copy(status = "Sending securely", sentGeneration = payload.accountGeneration)
        require(watch.canApprove(System.currentTimeMillis()) && replace(watch, sending))
        try {
            val bytes = json.encodeToString(WearProvisioningV1.serializer(), payload).encodeToByteArray()
            Wearable.getMessageClient(context).sendMessage(watch.nodeId, WEAR_PROVISIONING_PATH, bytes).awaitResult()
            replace(sending, sending.copy(status = "Validating on watch"))
        } catch (error: Exception) {
            replace(sending, watch)
            throw error
        }
    }

    private fun replace(expected: PendingWearSetup, next: PendingWearSetup): Boolean {
        while (true) {
            val all = _pending.value
            if (expected !in all) return false
            if (_pending.compareAndSet(all, all.map { if (it == expected) next else it })) return true
        }
    }

    fun receiveAcknowledgement(sourceNodeId: String, bytes: ByteArray) {
        val ack = runCatching { json.decodeFromString<WearProvisioningAcknowledgementV1>(bytes.decodeToString()) }.getOrNull() ?: return
        _pending.update { all -> all.map { it.acknowledge(sourceNodeId, ack) } }
    }

    companion object {
        const val PHONE_CAPABILITY = "brooklet_phone_provisioning"
    }
}

class PhoneWearMessageService : WearableListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override fun onMessageReceived(event: MessageEvent) {
        val controller = (applicationContext as BrookletApplication).wearProvisioning
        when (event.path) {
            WEAR_PROVISIONING_REQUEST_PATH ->
                scope.launch { controller.receiveRequest(event.sourceNodeId, event.data) }
            WEAR_PROVISIONING_ACK_PATH -> controller.receiveAcknowledgement(event.sourceNodeId, event.data)
        }
    }
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { continuation.resume(it) }
    addOnFailureListener { continuation.resumeWithException(it) }
    addOnCanceledListener { continuation.cancel() }
}
