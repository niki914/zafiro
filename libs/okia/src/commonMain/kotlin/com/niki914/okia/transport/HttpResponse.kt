package com.niki914.okia.transport

data class HttpResponse(
    val statusCode: Int?,
    val headers: Map<String, String>,
    val body: ByteArray?,
    val errorMessage: String? = null,
) {

    override fun toString(): String = buildString {
        append("HttpResponse(statusCode=")
        append(statusCode)
        append(", headers=")
        append(redactHeaders(headers))
        append(", body=")
        append(if (body == null) "null" else "byte[${body.size}]")
        if (errorMessage != null) {
            append(", errorMessage=")
            append(errorMessage)
        }
        append(')')
    }
}

internal fun responseTooLargeMessage(maxResponseBytes: Long): String =
    "Response body exceeds max size of $maxResponseBytes bytes"
