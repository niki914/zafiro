package com.niki914.okia.mcp

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// WHY: caches protocol mode per server.name on first successful probe; failures are not cached so subsequent calls retry.
internal class AutoDetectMcpClient(
    private val legacy: LegacyStreamableHttpMcpClient,
    private val discovery: DiscoveryStreamableHttpMcpClient
) : McpClient {

    private val modeByServer = HashMap<String, McpMode>()
    private val modeMutex = Mutex()

    private suspend fun modeFor(server: McpServer): McpMode = modeMutex.withLock {
        modeByServer[server.name]?.let { return it }
        val mode = if (discovery.probe(server)) McpMode.Discovery else McpMode.Legacy
        modeByServer[server.name] = mode
        mode
    }

    override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> =
        when (modeFor(server)) {
            McpMode.Discovery -> discovery.discoverTools(server)
            McpMode.Legacy -> legacy.discoverTools(server)
        }

    override suspend fun callTool(
        server: McpServer,
        toolName: String,
        argumentsJson: String,
        inputSchemaJson: String?
    ): McpCallResult = when (modeFor(server)) {
        McpMode.Discovery -> discovery.callTool(server, toolName, argumentsJson, inputSchemaJson)
        McpMode.Legacy -> legacy.callTool(server, toolName, argumentsJson, inputSchemaJson)
    }
}