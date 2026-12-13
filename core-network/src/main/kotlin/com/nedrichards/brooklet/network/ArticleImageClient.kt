package com.nedrichards.brooklet.network

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Fetches transient reader images. The client has no disk cache. */
class ArticleImageClient(
    private val http: OkHttpClient = untrustedImageHttpClient(),
) {
    suspend fun load(url: String): ByteArray = withContext(Dispatchers.IO) {
        download(safeImageUrl(url))
    }

    private suspend fun download(url: HttpUrl): ByteArray = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url).get().build()
        val call = http.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                runCatching {
                    response.use {
                        if (!it.isSuccessful) throw IOException("Image request failed (${it.code})")
                        val body = it.body
                        val contentLength = body.contentLength()
                        if (contentLength > MAX_IMAGE_BYTES) throw IOException("Image is too large")
                        val initialSize = contentLength.takeIf { length -> length in 1..MAX_IMAGE_BYTES }
                            ?.toInt() ?: DEFAULT_BUFFER_SIZE
                        val output = ExactByteArrayOutputStream(initialSize)
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        body.byteStream().use { input ->
                            var total = 0
                            while (true) {
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > MAX_IMAGE_BYTES) throw IOException("Image is too large")
                                output.write(buffer, 0, read)
                            }
                        }
                        output.takeBytes()
                    }
                }.onSuccess { bytes ->
                    if (continuation.isActive) continuation.resume(bytes)
                }.onFailure { error ->
                    if (continuation.isActive) continuation.resumeWithException(error)
                }
            }
        })
    }

    private companion object {
        const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
    }
}

private class ExactByteArrayOutputStream(initialSize: Int) : ByteArrayOutputStream(initialSize) {
    fun takeBytes(): ByteArray = if (count == buf.size) buf else buf.copyOf(count)
}

/**
 * Article HTML is untrusted input. Images must not turn Brooklet into a probe
 * for services on the device's local network. The resolver's returned address
 * list is what OkHttp connects to, so validating it also covers DNS rebinding.
 */
private val sharedUntrustedImageHttpClient by lazy {
    OkHttpClient.Builder()
        .dns(PublicInternetDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}

internal fun untrustedImageHttpClient(): OkHttpClient = sharedUntrustedImageHttpClient

internal fun safeImageUrl(value: String): HttpUrl = MinifluxClient.requireHttps(value).also { url ->
    url.host.takeIf(::looksLikeIpLiteral)?.let { host ->
        val address = InetAddress.getByName(host)
        require(!address.isPrivateOrLocal()) { "Article images cannot use local network addresses" }
    }
}

private object PublicInternetDns : Dns {
    override fun lookup(hostname: String): List<InetAddress> = Dns.SYSTEM.lookup(hostname).also { addresses ->
        // OkHttp delivers DNS failures via onFailure only for IOExceptions.
        if (addresses.isEmpty() || addresses.any(InetAddress::isPrivateOrLocal)) {
            throw UnknownHostException("Article images cannot use local network addresses")
        }
    }
}

private fun looksLikeIpLiteral(host: String): Boolean = host.contains(':') || host.all { it.isDigit() || it == '.' }

private fun InetAddress.isPrivateOrLocal(): Boolean = when (this) {
    is Inet4Address -> {
        val bytes = address
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress ||
            (first == 100 && second in 64..127) || // Carrier-grade NAT
            (first == 192 && second == 0 && bytes[2].toInt() == 0) || // IETF protocol assignments
            first == 0 || first >= 224
    }
    is Inet6Address -> {
        val bytes = address
        val first = bytes[0].toInt() and 0xff
        // The well-known DNS64 prefix embeds an IPv4 destination.
        if (first == 0 && bytes[1] == 0x64.toByte() && bytes[2] == 0xff.toByte() && bytes[3] == 0x9b.toByte() &&
            (4..11).all { bytes[it].toInt() == 0 }) {
            InetAddress.getByAddress(bytes.copyOfRange(12, 16)).isPrivateOrLocal()
        } else
            isIPv4CompatibleAddress || isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress ||
            isSiteLocalAddress || isMulticastAddress || (first and 0xfe) == 0xfc // Unique local addresses fc00::/7
    }
    else -> isAnyLocalAddress || isLoopbackAddress || isLinkLocalAddress || isSiteLocalAddress || isMulticastAddress
}
