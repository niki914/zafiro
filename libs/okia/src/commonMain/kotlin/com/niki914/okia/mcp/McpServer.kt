package com.niki914.okia.mcp

import com.niki914.okia.transport.redactHeaders
import com.niki914.okia.transport.redactUrl

data class McpServer(
    val name: String,
    val transport: McpTransport,
    val headers: Map<String, String>,
    val enabled: Boolean
) {

    override fun toString(): String =
        "McpServer(name=$name, transport=$transport, headers=${redactHeaders(headers)}, " +
                "enabled=$enabled)"
}

sealed interface McpTransport {

    data class Http(val url: String) : McpTransport {

        override fun toString(): String = "Http(url=${redactUrl(url)})"
    }
}
