package com.niki914.okia.transport

import kotlinx.coroutines.flow.Flow

sealed interface StreamResponse {

    data class Ok(
        val statusCode: Int,
        val headers: Map<String, String>,
        val lines: Flow<SseLine>
    ) : StreamResponse {
        override fun toString(): String =
            "StreamResponse.Ok(statusCode=$statusCode, headers=${redactHeaders(headers)}, " +
                    "lines=Flow<SseLine>)"
    }

    data class Error(
        val statusCode: Int,
        val headers: Map<String, String>,
        val body: String
    ) : StreamResponse {
        override fun toString(): String =
            "StreamResponse.Error(statusCode=$statusCode, headers=${redactHeaders(headers)}, " +
                    "body=██)"
    }
}
