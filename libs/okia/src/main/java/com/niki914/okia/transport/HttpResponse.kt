package com.niki914.okia.transport

data class HttpResponse(
    val statusCode: Int?,
    val headers: Map<String, String>,
    val body: ByteArray?
) {

    override fun toString(): String =
        "HttpResponse(statusCode=$statusCode, headers=${redactHeaders(headers)}, " +
                "body=${if (body == null) "null" else "byte[${body.size}]"})"
}
