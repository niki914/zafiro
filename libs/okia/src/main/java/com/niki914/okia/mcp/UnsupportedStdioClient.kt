package com.niki914.okia.mcp

/**
 * 宿主未提供 stdio 进程能力时的占位客户端：任何 stdio 服务器的发现/调用都
 * 明确失败（错误文案指明「当前环境不支持 stdio」），而不是静默不刷新。
 * HTTP 服务器不受影响（由 [TransportDispatchMcpClient] 分派到 HTTP 客户端）。
 */
internal object UnsupportedStdioClient : McpClient {

    override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> =
        throw unsupported(server)

    override suspend fun callTool(
        server: McpServer,
        toolName: String,
        argumentsJson: String,
        inputSchemaJson: String?,
    ): McpCallResult = throw unsupported(server)

    private fun unsupported(server: McpServer) = McpProtocolException(
        "stdio MCP server '${server.name}' is configured but this host provides no stdio process launcher"
    )
}
