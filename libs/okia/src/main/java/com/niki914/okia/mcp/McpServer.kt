package com.niki914.okia.mcp

import com.niki914.okia.transport.redactHeaders
import com.niki914.okia.transport.redactUrl

/**
 * MCP 服务器配置。传输 sealed，未来扩展传输不触碰 loop。
 * 支持 HTTP（streamable）与 stdio（本地子进程，NDJSON 帧）。
 * Design source: okia 骨架 McpServer（Zafiro 使用验证的配置形态）。
 */
data class McpServer(
    val name: String,
    val transport: McpTransport,
    val headers: Map<String, String>,
    val enabled: Boolean
) {

    // headers 敏感值脱敏（如 MCP 服务器认证头）
    override fun toString(): String =
        "McpServer(name=$name, transport=$transport, headers=${redactHeaders(headers)}, " +
                "enabled=$enabled)"
}

/** 客户端如何到达一台 MCP 服务器。 */
sealed interface McpTransport {

    /** HTTP 传输；具体帧格式（streamable 或 SSE）是 M1 客户端细节。 */
    data class Http(val url: String) : McpTransport {

        // URL query 值脱敏（签名参数不泄漏）
        override fun toString(): String = "Http(url=${redactUrl(url)})"
    }

    /**
     * stdio 传输：宿主启动一个本地子进程，经其 stdin/stdout 以换行分隔的
     * JSON-RPC（NDJSON）通信。命令与参数分离，避免 shell 拼接注入。
     * 环境变量在进程默认环境之上合并（宿主可注入 PATH 等）。
     */
    data class Stdio(
        val command: String,
        val args: List<String> = emptyList(),
        val env: Map<String, String> = emptyMap(),
        val workdir: String? = null,
    ) : McpTransport {

        override fun toString(): String =
            "Stdio(command=$command, args=${args.size}, envKeys=${env.keys.sorted()}, workdir=$workdir)"
    }
}
