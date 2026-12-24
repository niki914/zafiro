package com.niki914.okia.mcp

import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.HttpTimeouts
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class LegacyStreamableHttpMcpClient(
    engine: HttpEngine,
    timeouts: HttpTimeouts = McpWire.DEFAULT_MCP_TIMEOUTS
) : McpClient {

    private val wire = McpWire(engine, timeouts)

    override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> {
        // WHY: per MCP 2025-06-18, discard terminated session and retry once with a fresh initialize without old session id.
        var retried = false
        while (true) {
            try {
                return handshakeTools(server)
            } catch (e: McpProtocolException) {
                if (!retried && McpWire.isSessionTerminated(e)) {
                    retried = true
                    wire.discardSession(server.name)
                    continue
                }
                throw e
            }
        }
    }

    override suspend fun callTool(
        server: McpServer,
        toolName: String,
        argumentsJson: String,
        inputSchemaJson: String?
    ): McpCallResult {
        // WHY: discard expired session, re-run initialize + initialized handshake, and retry once; stateless servers never trigger this.
        var retried = false
        while (true) {
            try {
                val arguments = wire.parseArguments(toolName, argumentsJson)
                val paramHeaders = wire.buildParamHeaders(inputSchemaJson, arguments)
                val result = wire.request(
                    server = server,
                    method = "tools/call",
                    params = buildJsonObject {
                        put("name", toolName)
                        put("arguments", arguments)
                    },
                    id = wire.nextId(),
                    extraHeaders = paramHeaders
                )
                return wire.parseCallResult(result)
            } catch (e: McpProtocolException) {
                if (!retried && McpWire.isSessionTerminated(e)) {
                    retried = true
                    wire.discardSession(server.name)
                    handshake(server)
                    continue
                }
                throw e
            }
        }
    }

    private suspend fun handshakeTools(server: McpServer): List<McpDiscoveredTool> {
        handshake(server)
        return wire.listTools(server)
    }

    // WHY: MCP 2025-06-18 requires a fresh initialize without the terminated session id to establish a new session.
    private suspend fun handshake(server: McpServer) {
        wire.request(
            server,
            "initialize",
            buildJsonObject {
                put("protocolVersion", LEGACY_VERSION)
                put("capabilities", buildJsonObject {})
                put("clientInfo", McpWire.clientInfo())
            },
            wire.nextId()
        )
        wire.notify(server, "notifications/initialized")
    }

    companion object {

        const val LEGACY_VERSION = "2025-06-18"
    }
}