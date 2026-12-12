package com.nedrichards.brooklet.model

import java.net.URI

enum class FailureKind { RETRYABLE, AUTHENTICATION, UNSUPPORTED_SERVER, CERTIFICATE, MALFORMED_REQUEST }
object RetryClassifier {
    fun classify(httpCode: Int? = null, cause: Throwable? = null): FailureKind = when {
        cause?.javaClass?.simpleName?.contains("SSL", ignoreCase = true) == true -> FailureKind.CERTIFICATE
        httpCode == 401 || httpCode == 403 -> FailureKind.AUTHENTICATION
        httpCode == 400 || httpCode == 404 || httpCode == 422 -> FailureKind.MALFORMED_REQUEST
        httpCode == 408 || httpCode == 429 || httpCode != null && httpCode >= 500 -> FailureKind.RETRYABLE
        cause != null -> FailureKind.RETRYABLE
        else -> FailureKind.MALFORMED_REQUEST
    }
}
/** Resolve a feed link before allowing it to leave the reader. */
fun webUrl(value: String, base: String? = null): String? {
    if (value.isBlank()) return null
    val uri = try {
        val link = URI(value.trim())
        if (link.isAbsolute || base == null) link else URI(base).resolve(link)
    } catch (_: java.net.URISyntaxException) {
        return null
    }
    val scheme = uri.scheme?.lowercase()
    if ((scheme != "https" && scheme != "http") || uri.host.isNullOrBlank() ||
        uri.rawUserInfo != null || uri.port !in -1..65535) return null
    return scheme + ":" + uri.toString().substringAfter(':')
}

fun canonicalUrl(value: String): String {
    val uri = URI(value.trim())
    val scheme = uri.scheme?.lowercase() ?: "https"
    val host = uri.host?.lowercase() ?: return value.trim()
    val port = if (uri.port == -1 || scheme == "https" && uri.port == 443 || scheme == "http" && uri.port == 80) -1 else uri.port
    val origin = URI(scheme, null, host, port, null, null, null)
    val path = uri.rawPath.orEmpty().trimEnd('/').ifBlank { "/" }
    return origin.toString() + path + (uri.rawQuery?.let { "?$it" } ?: "")
}

fun incrementalStart(lastSuccessfulChangedAt: Long?, overlapSeconds: Long = 60): Long =
    ((lastSuccessfulChangedAt ?: 0) - overlapSeconds).coerceAtLeast(0)

data class RetentionCandidate(
    val read: Boolean,
    val starred: Boolean,
    val pendingMutation: Boolean,
    val pendingKarakeep: Boolean,
    val publishedAt: Long,
)

fun RetentionCandidate.canPrune(cutoff: Long): Boolean =
    read && !starred && !pendingMutation && !pendingKarakeep && publishedAt < cutoff
