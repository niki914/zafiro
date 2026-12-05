package com.niki914.okia.mcp

/**
 * 按传输类型分派的 MCP 客户端门面：HTTP 服务器交给 [http]（自动探测
 * legacy/discovery 两协议实现），stdio 服务器交给 [stdio]（本地子进程）。
 *
 * 之前本类只包装两个 HTTP 实现；加入 stdio 后，分派发生在传输层，两种传输
 * 的协议细节各自封装在对应客户端内部，loop 仍然只依赖 [McpClient]。
 */
internal class TransportDispatchMcpClient(
    private val http: McpClient,
    private val stdio: McpClient,
) : McpClient {

    override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> =
        delegate(server).discoverTools(server)

    override suspend fun callTool(
        server: McpServer,
        toolName: String,
        argumentsJson: String,
        inputSchemaJson: String?,
    ): McpCallResult = delegate(server).callTool(server, toolName, argumentsJson, inputSchemaJson)

    private fun delegate(server: McpServer): McpClient = when (server.transport) {
        is McpTransport.Http -> http
        is McpTransport.Stdio -> stdio
    }
}
