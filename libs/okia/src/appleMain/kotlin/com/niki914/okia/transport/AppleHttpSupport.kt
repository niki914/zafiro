package com.niki914.okia.transport

import com.niki914.okia.util.tryOrNull
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLComponents
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.create
import platform.Foundation.setHTTPBody
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.posix.memcpy

internal class Utf8StreamDecoder {

    private var pending: ByteArray = ByteArray(0)

    fun feed(chunk: ByteArray): String {
        if (chunk.isEmpty()) return ""
        val data = if (pending.isEmpty()) chunk else pending + chunk
        val splitAt = findCompleteUtf8Length(data)
        pending = if (splitAt < data.size) data.copyOfRange(splitAt, data.size) else ByteArray(0)
        return if (splitAt == 0) "" else data.decodeToString(0, splitAt)
    }

    fun flush(): String {
        if (pending.isEmpty()) return ""
        val tail = pending.decodeToString()
        pending = ByteArray(0)
        return tail
    }

    // WHY: hold back only an incomplete trailing 1-3 byte UTF-8 sequence so multi-byte characters split across NSData chunks never corrupt, without delaying \r-delimited or long lines.
    private fun findCompleteUtf8Length(data: ByteArray): Int {
        val searchStart = (data.size - 4).coerceAtLeast(0)
        var i = data.lastIndex
        while (i >= searchStart) {
            val b = data[i].toInt() and 0xFF
            if ((b and 0xC0) != 0x80) {
                val expectedLength = when {
                    (b and 0x80) == 0 -> 1
                    (b and 0xE0) == 0xC0 -> 2
                    (b and 0xF0) == 0xE0 -> 3
                    (b and 0xF8) == 0xF0 -> 4
                    else -> return data.size
                }
                val available = data.size - i
                return if (available < expectedLength) i else data.size
            }
            i--
        }
        return data.size
    }
}

// WHY: use string proxy keys instead of kCFNetworkProxies* constants because HTTPS/SOCKS constants are unavailable in iOS SDK headers; set both HTTP and HTTPS keys so https:// endpoints use HTTP proxies.
internal fun parseAppleProxyDictionary(proxyUrl: String): Map<Any?, Any?>? {
    val trimmed = proxyUrl.trim()
    if (trimmed.isEmpty()) return null
    return tryOrNull {
        val components = NSURLComponents(string = trimmed)
        val host = components.host?.takeIf { it.isNotEmpty() } ?: return null
        val port = components.port?.intValue?.takeIf { it > 0 } ?: 80
        when (components.scheme?.lowercase()) {
            "http", "https" -> mapOf(
                "HTTPEnable" to 1,
                "HTTPProxy" to host,
                "HTTPPort" to port,
                "HTTPSEnable" to 1,
                "HTTPSProxy" to host,
                "HTTPSPort" to port
            )

            "socks", "socks5" -> mapOf(
                "SOCKSEnable" to 1,
                "SOCKSProxy" to host,
                "SOCKSPort" to port
            )

            else -> null
        }
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal fun ByteArray.toNSData(): NSData {
    if (isEmpty()) return NSData()
    return usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.toULong())
    }
}

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size <= 0) return ByteArray(0)
    val src = bytes ?: return ByteArray(0)
    return ByteArray(size).also { out ->
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, length)
        }
    }
}

internal fun requestTimeoutSeconds(timeouts: HttpTimeouts): Double {
    val ms = when {
        timeouts.readMs > 0 -> timeouts.readMs
        timeouts.connectMs > 0 -> timeouts.connectMs
        else -> DEFAULT_REQUEST_TIMEOUT_MS
    }
    return ms / 1000.0
}

internal fun buildUrlRequest(request: HttpRequest): NSMutableURLRequest {
    // WHY: reject malformed, schemeless, hostless, or non-HTTP URLs up front with IllegalArgumentException so RealAgentLoop classifies them as non-retryable Parse errors matching OkHttpEngine.
    val nsUrl = NSURL.URLWithString(request.url)
        ?.takeIf {
            val scheme = it.scheme?.lowercase()
            (scheme == "http" || scheme == "https") && !it.host.isNullOrEmpty()
        }
        ?: throw IllegalArgumentException("Invalid URL: ${redactUrl(request.url)}")
    val urlRequest = NSMutableURLRequest.requestWithURL(
        URL = nsUrl,
        cachePolicy = NSURLRequestReloadIgnoringLocalCacheData,
        timeoutInterval = requestTimeoutSeconds(request.timeouts)
    )
    urlRequest.setHTTPMethod(request.method)

    val body = request.body
    if (body != null) {
        urlRequest.setHTTPBody(body.encodeToByteArray().toNSData())
        if (request.headers.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
            urlRequest.setValue(JSON_CONTENT_TYPE, forHTTPHeaderField = "Content-Type")
        }
    } else if (request.method !in METHODS_WITHOUT_BODY) {
        // WHY: send an explicit empty body for body-bearing methods like POST to match OkHttpEngine.
        urlRequest.setHTTPBody(NSData())
    }

    for ((name, value) in request.headers) {
        urlRequest.setValue(value, forHTTPHeaderField = name)
    }
    return urlRequest
}

internal fun NSHTTPURLResponse.headersMap(): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    for ((key, value) in allHeaderFields) {
        if (key != null && value != null) {
            result[key.toString()] = value.toString()
        }
    }
    return result
}

internal class AppleHttpException(
    message: String,
    val domain: String? = null,
    val code: Long? = null
) : Exception(message) {

    constructor(error: NSError) : this(
        message = "${error.domain}(${error.code}): ${error.localizedDescription}",
        domain = error.domain,
        code = error.code
    )
}

private const val DEFAULT_REQUEST_TIMEOUT_MS = 60_000L
private const val JSON_CONTENT_TYPE = "application/json; charset=utf-8"
private val METHODS_WITHOUT_BODY = setOf("GET", "HEAD", "DELETE")
