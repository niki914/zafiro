package com.niki914.okia.transport

data class HttpRequest(
    val url: String,
    val method: String,
    val headers: Map<String, String>,
    val body: String?,
    val timeouts: HttpTimeouts,
    val sensitiveHeaderNames: Set<String> = emptySet(),
    val maxResponseBytes: Long? = null,
) {

    override fun toString(): String =
        "HttpRequest(url=${redactUrl(url)}, method=$method, " +
                "headers=${redactHeaders(headers, sensitiveHeaderNames)}, " +
                "body=${if (body == null) "null" else "██"}, timeouts=$timeouts)"
}

private val EXACT_SENSITIVE_HEADERS = setOf(
    "authorization", "cookie", "proxy-authorization", "set-cookie"
)

private val SENSITIVE_HEADER_FRAGMENTS = listOf(
    "api-key", "apikey", "-key", "-token", "-secret", "-signature", "-auth"
)

fun isSensitiveHeader(name: String): Boolean {
    val lower = name.lowercase()
    return lower in EXACT_SENSITIVE_HEADERS ||
            SENSITIVE_HEADER_FRAGMENTS.any { lower.contains(it) }
}

fun redactHeaders(headers: Map<String, String>, extraSensitive: Set<String> = emptySet()): String =
    headers.entries.joinToString(prefix = "{", postfix = "}") { (name, value) ->
        val sensitive = isSensitiveHeader(name) ||
                extraSensitive.any { name.equals(it, ignoreCase = true) }
        "$name=${if (sensitive) "██" else value}"
    }

fun redactUrl(url: String): String {
    val queryStart = url.indexOf('?')
    if (queryStart < 0 || queryStart == url.lastIndex) return url
    val base = url.substring(0, queryStart + 1)
    val query = url.substring(queryStart + 1)
    val redacted = query.split('&').joinToString("&") { pair ->
        val eq = pair.indexOf('=')
        if (eq < 0) pair else pair.substring(0, eq + 1) + "██"
    }
    return base + redacted
}

data class HttpTimeouts(
    val connectMs: Long,
    val readMs: Long,
    val writeMs: Long
)
