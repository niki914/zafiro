package com.niki914.okia.mcp

import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.HttpTimeouts
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal class DiscoveryStreamableHttpMcpClient(
    engine: HttpEngine,
    timeouts: HttpTimeouts = McpWire.DEFAULT_MCP_TIMEOUTS
) : McpClient {

    private val wire = McpWire(engine, timeouts)

    // WHY: probes 2026-07-28 support via server/discover; discards stale session and retries once on session termination.
    suspend fun probe(server: McpServer): Boolean {
        var retried = false
        while (true) {
            try {
                return probeOnce(server)
            } catch (e: McpProtocolException) {
                if (!retried && McpWire.isSessionTerminated(e)) {
                    retried = true
                    wire.discardSession(server.name)
                    continue
                }
                if (e.jsonRpcCode == McpWire.JSONRPC_METHOD_NOT_FOUND) return false
                // WHY: stateful servers return -32000 "Server not initialized" to uninitialized server/discover; fall back to legacy.
                if (e.jsonRpcCode == -32000 &&
                    e.message?.contains("not initialized", ignoreCase = true) == true
                ) {
                    return false
                }
                // WHY: 4xx HTTP errors indicate the server rejects the 2026 probe; fall back to legacy.
                if (e.statusCode != null && e.statusCode in 400..499) {
                    return false
                }
                // WHY: -32600 / -32602 / -32020 indicate unsupported 2026 envelope/params; fall back to legacy.
                if (e.jsonRpcCode != null && e.jsonRpcCode in FALLBACK_JSONRPC_CODES) {
                    return false
                }
                throw e
            }
        }
    }

    private suspend fun probeOnce(server: McpServer): Boolean {
        val result = wire.request(
            server,
            "server/discover",
            buildJsonObject { put("_meta", modernMeta()) },
            wire.nextId()
        )
        // WHY: a server accepting server/discover must explicitly list DISCOVERY_VERSION in supportedVersions.
        val supported = (result["supportedVersions"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            .orEmpty()
        if (DISCOVERY_VERSION !in supported) {
            throw McpProtocolException(
                "MCP server advertised supportedVersions=${supported.ifEmpty { "none" }}; " +
                        "it does not support $DISCOVERY_VERSION. (A server that accepts server/discover " +
                        "must list its supported versions; this shape is a protocol violation.)"
            )
        }
        wire.recordProtocolVersion(server.name, DISCOVERY_VERSION)
        return true
    }

    override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> {
        probe(server)
        return wire.listTools(server, modernMeta())
    }

    override suspend fun callTool(
        server: McpServer,
        toolName: String,
        argumentsJson: String,
        inputSchemaJson: String?
    ): McpCallResult {
        val arguments = wire.parseArguments(toolName, argumentsJson)
        val paramHeaders = wire.buildParamHeaders(inputSchemaJson, arguments)
        val result = wire.request(
            server = server,
            method = "tools/call",
            params = buildJsonObject {
                put("_meta", modernMeta())
                put("name", toolName)
                put("arguments", arguments)
            },
            id = wire.nextId(),
            extraHeaders = paramHeaders
        )
        return wire.parseCallResult(result)
    }

    private fun modernMeta(): JsonObject = buildJsonObject {
        put("io.modelcontextprotocol/protocolVersion", DISCOVERY_VERSION)
        put("io.modelcontextprotocol/clientInfo", McpWire.clientInfo())
        put("io.modelcontextprotocol/clientCapabilities", buildJsonObject { })
    }

    companion object {

        const val DISCOVERY_VERSION = "2026-07-28"

        private val FALLBACK_JSONRPC_CODES = intArrayOf(-32600, -32602, -32020)
    }
}