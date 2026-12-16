package com.niki914.okia.mcp

import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpResponse
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.okia.transport.SseEventParser
import com.niki914.okia.transport.SseLineParser
import com.niki914.okia.util.tryOrDefault
import com.niki914.okia.util.tryOrNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal class McpProtocolException(
    message: String,
    val jsonRpcCode: Int? = null,
    val statusCode: Int? = null,
    cause: Throwable? = null
) : Exception(message, cause)

internal enum class McpMode {
    Discovery,
    Legacy
}

internal class McpWire(
    private val engine: HttpEngine,
    private val timeouts: HttpTimeouts = DEFAULT_MCP_TIMEOUTS
) {

    private val json = Json { ignoreUnknownKeys = true }

    // WHY: Mutex serializes ID generation because KMP common code has no java.util.concurrent.
    private var idCounter = 0L
    private val idMutex = Mutex()
    suspend fun nextId(): Long = idMutex.withLock { ++idCounter }

    // WHY: stateful servers use mcp-session-id and MCP-Protocol-Version headers; both are cleared together on session termination.
    private val sessions = HashMap<String, String>()
    private val protocolVersions = HashMap<String, String>()
    private val sessionMutex = Mutex()

    suspend fun discardSession(serverName: String) {
        sessionMutex.withLock {
            sessions.remove(serverName)
            protocolVersions.remove(serverName)
        }
    }

    suspend fun recordProtocolVersion(serverName: String, version: String) {
        sessionMutex.withLock {
            protocolVersions[serverName] = version
        }
    }

    suspend fun request(
        server: McpServer,
        method: String,
        params: JsonObject?,
        id: Long,
        extraHeaders: Map<String, String> = emptyMap()
    ): JsonObject {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }
        val result = parseResult(send(server, body, extraHeaders), id)
        // WHY: MCP requires MCP-Protocol-Version header on requests after initialize.
        if (method == "initialize") {
            val negotiated = (result["protocolVersion"] as? JsonPrimitive)?.contentOrNull
            if (!negotiated.isNullOrEmpty()) {
                sessionMutex.withLock { protocolVersions[server.name] = negotiated }
            }
        }
        return result
    }

    suspend fun notify(server: McpServer, method: String, params: JsonObject? = null) {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            if (params != null) put("params", params)
        }
        checkTransport(send(server, body))
    }

    suspend fun listTools(server: McpServer, meta: JsonObject? = null): List<McpDiscoveredTool> {
        val all = ArrayList<McpDiscoveredTool>()
        var cursor: String? = null
        var pages = 0
        while (true) {
            if (++pages > MAX_TOOL_LIST_PAGES) {
                throw McpProtocolException(
                    "tools/list exceeded $MAX_TOOL_LIST_PAGES pages; " +
                            "server keeps returning nextCursor (server bug)"
                )
            }
            val params = buildJsonObject {
                if (meta != null) put("_meta", meta)
                if (cursor != null) put("cursor", cursor)
            }
            val result = request(server, "tools/list", params.ifEmpty { null }, nextId())
            all += parseTools(result)
            val next = result["nextCursor"]?.let { it as? JsonPrimitive }?.contentOrNull
            if (next.isNullOrEmpty()) break
            cursor = next
        }
        return all
    }

    fun parseArguments(toolName: String, raw: String): JsonElement = try {
        json.parseToJsonElement(raw)
    } catch (e: Exception) { // githooks:ignore bare-catch
        throw McpProtocolException(
            "invalid JSON in tools/call arguments for '$toolName': ${e.message}", cause = e
        )
    }

    fun parseTools(result: JsonObject): List<McpDiscoveredTool> {
        val tools = result["tools"] as? JsonArray
            ?: throw McpProtocolException("tools/list result missing 'tools' array: $result")
        return tools.map { raw ->
            val tool = raw as? JsonObject
                ?: throw McpProtocolException("tools/list entry is not an object: $raw")
            val name = tool["name"]?.let { it as? JsonPrimitive }?.contentOrNull
                ?: throw McpProtocolException("discovered tool missing required 'name': $tool")
            McpDiscoveredTool(
                name = name,
                description = tool["description"]?.let { it as? JsonPrimitive }?.contentOrNull,
                inputSchemaJson = tool["inputSchema"]?.toString()
            )
        }
    }

    fun parseCallResult(result: JsonObject): McpCallResult {
        val isError = (result["isError"] as? JsonPrimitive)?.booleanOrNull ?: false
        val rawContent = result["content"] as? JsonArray ?: JsonArray(emptyList())
        val blocks = rawContent.map { raw ->
            val block = raw as? JsonObject
                ?: throw McpProtocolException("content block is not an object: $raw")
            val type = block["type"]?.let { it as? JsonPrimitive }?.contentOrNull
            when (type) {
                "text" -> {
                    val text = block["text"]?.let { it as? JsonPrimitive }?.contentOrNull
                        ?: throw McpProtocolException("MCP text content block missing 'text': $block")
                    McpContentBlock.Text(text)
                }

                "image" -> {
                    val mimeType = block["mimeType"]?.let { it as? JsonPrimitive }?.contentOrNull
                        ?: throw McpProtocolException("MCP image content block missing 'mimeType': $block")
                    val data = block["data"]?.let { it as? JsonPrimitive }?.contentOrNull
                        ?: throw McpProtocolException("MCP image content block missing 'data': $block")
                    McpContentBlock.Image(data, mimeType)
                }

                else -> throw McpProtocolException(
                    "MCP tool result contains unsupported block type '${type ?: "unknown"}'; " +
                            "only text and image blocks are supported"
                )
            }
        }
        return McpCallResult(isError = isError, content = blocks)
    }

    private suspend fun send(
        server: McpServer,
        body: JsonObject,
        extraHeaders: Map<String, String> = emptyMap()
    ): HttpResponse {
        val url = when (val transport = server.transport) {
            is McpTransport.Http -> transport.url
        }
        // WHY: read session and version under one lock; server.headers overrides defaults, and initialize omits version header.
        val (session, version) = sessionMutex.withLock {
            sessions[server.name] to protocolVersions[server.name]
        }
        val declaredVersion = extractProtocolVersion(body)
        val effectiveVersion = version ?: declaredVersion
        val sessionHeader = session?.let { mapOf("mcp-session-id" to it) } ?: emptyMap()
        val versionHeader = effectiveVersion?.let { mapOf("MCP-Protocol-Version" to it) } ?: emptyMap()
        // WHY: SEP-2243 requires Mcp-Method and Mcp-Name headers when params._meta carries a protocolVersion.
        val (methodHeader, nameHeader) = if (declaredVersion != null) {
            val method = (body["method"] as? JsonPrimitive)?.contentOrNull
            val params = body["params"] as? JsonObject
            val name = (params?.get("name") as? JsonPrimitive)?.contentOrNull
                ?: (params?.get("uri") as? JsonPrimitive)?.contentOrNull
            val mHeader = method?.let { mapOf("Mcp-Method" to it) } ?: emptyMap()
            val nHeader = name?.let { mapOf("Mcp-Name" to it) } ?: emptyMap()
            mHeader to nHeader
        } else {
            emptyMap<String, String>() to emptyMap<String, String>()
        }
        val response = engine.unary(
            HttpRequest(
                url = url,
                method = "POST",
                headers = DEFAULT_HEADERS + sessionHeader + versionHeader + methodHeader + nameHeader + extraHeaders + server.headers,
                body = body.toString(),
                timeouts = timeouts
            )
        )
        // WHY: clear cached session only if it still matches the one sent, avoiding clobbering a concurrent re-handshake.
        if (isSessionTerminatedResponse(response)) {
            sessionMutex.withLock {
                if (sessions[server.name] == session) {
                    sessions.remove(server.name)
                    if (protocolVersions[server.name] == version) protocolVersions.remove(server.name)
                }
            }
            return response
        }
        val issued = response.headers.entries.firstOrNull { (name, _) ->
            name.equals("mcp-session-id", ignoreCase = true)
        }?.value
        if (issued != null) {
            sessionMutex.withLock { sessions[server.name] = issued }
        }
        return response
    }

    private suspend fun parseResult(response: HttpResponse, expectedId: Long): JsonObject {
        checkTransport(response)
        return parseEnvelope(response, expectedId).let { envelope ->
            if (envelope["jsonrpc"]?.let { (it as? JsonPrimitive)?.contentOrNull } != "2.0") {
                throw McpProtocolException("MCP response missing jsonrpc=2.0: ${envelope}")
            }
            val id = envelope["id"]?.let { (it as? JsonPrimitive)?.content }
            if (id != expectedId.toString()) {
                throw McpProtocolException("MCP response id mismatch: expected $expectedId, got $id")
            }
            (envelope["error"] as? JsonObject)?.let { error ->
                val code = error["code"]?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() }
                val message = error["message"]?.let { (it as? JsonPrimitive)?.contentOrNull }
                    ?: "unknown error"
                throw McpProtocolException("MCP JSON-RPC error: $message", jsonRpcCode = code)
            }
            envelope["result"] as? JsonObject
                ?: throw McpProtocolException("MCP response missing 'result': $envelope")
        }
    }

    private suspend fun parseEnvelope(response: HttpResponse, expectedId: Long): JsonObject {
        val body = response.body ?: throw McpProtocolException(
            "MCP response had empty body (HTTP ${response.statusCode})",
            statusCode = response.statusCode
        )
        val text = body.decodeToString()
        val isSse = response.headers.any { (name, value) ->
            name.equals("Content-Type", ignoreCase = true) && value.contains("text/event-stream")
        }
        return if (isSse) parseSseEnvelope(text, expectedId) else parseJsonEnvelope(text)
    }

    private fun parseJsonEnvelope(text: String): JsonObject = try {
        json.parseToJsonElement(text) as? JsonObject
            ?: throw McpProtocolException("MCP response is not a JSON object: ${text.take(200)}")
    } catch (e: McpProtocolException) {
        throw e
    } catch (e: Exception) { // githooks:ignore bare-catch
        throw McpProtocolException("MCP response is not valid JSON: ${text.take(200)}", cause = e)
    }

    // WHY: MCP Streamable HTTP allows server requests/notifications before the target response, so match by JSON-RPC id instead of taking the first message.
    private suspend fun parseSseEnvelope(text: String, expectedId: Long): JsonObject {
        val events = SseEventParser().parse(SseLineParser().parse(flowOf(text))).toList()
        val envelopes = events
            .filter { it.event == null || it.event == "message" }
            .map { ev ->
                try {
                    json.parseToJsonElement(ev.data) as? JsonObject
                        ?: throw McpProtocolException(
                            "MCP SSE event data is not a JSON object: ${
                                ev.data.take(
                                    200
                                )
                            }"
                        )
                } catch (e: McpProtocolException) {
                    throw e
                } catch (e: Exception) { // githooks:ignore bare-catch
                    throw McpProtocolException(
                        "MCP SSE event data is not valid JSON: ${
                            ev.data.take(
                                200
                            )
                        }", cause = e
                    )
                }
            }
        val idOf = { envelope: JsonObject ->
            (envelope["id"] as? JsonPrimitive)?.content
        }
        val matched = envelopes.firstOrNull { idOf(it) == expectedId.toString() }
        if (matched != null) return matched
        val reason = if (envelopes.isEmpty()) {
            "MCP SSE response contained no message events"
        } else {
            "MCP SSE stream contained ${envelopes.size} message(s) but no JSON-RPC response " +
                    "with id $expectedId (server request/notification messages are not supported); " +
                    "first: ${envelopes.first().toString().take(200)}"
        }
        throw McpProtocolException(reason)
    }

    // WHY: servers signal terminated sessions via HTTP 404 or non-2xx JSON-RPC -32000 with session/not-initialized text.
    private fun isSessionTerminatedResponse(response: HttpResponse): Boolean {
        if (response.statusCode == 404) return true
        val status = response.statusCode ?: return false
        if (status in 200..299) return false
        val detail = response.body?.decodeToString() ?: return false
        return tryOrDefault(false) {
            val error =
                (json.parseToJsonElement(detail) as? JsonObject)?.get("error") as? JsonObject
                    ?: return false
            val code = (error["code"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return false
            code == SESSION_INVALID_CODE &&
                    (error["message"] as? JsonPrimitive)?.contentOrNull.orEmpty().let { message ->
                        message.contains("session", ignoreCase = true) ||
                                message.contains("not initialized", ignoreCase = true)
                    }
        }
    }

    // WHY: extract JSON-RPC error code even on non-2xx HTTP responses so probe() can detect -32601/-32000 fallbacks.
    private fun checkTransport(response: HttpResponse) {
        val status = response.statusCode ?: throw McpProtocolException(
            "MCP transport failure (network error or timeout)"
        )
        if (status !in 200..299) {
            val detail = response.body?.decodeToString()?.take(300) ?: ""
            val rpcCode = tryOrNull {
                (json.parseToJsonElement(detail).jsonObject["error"] as? JsonObject)
                    ?.get("code")?.let { (it as? JsonPrimitive)?.content?.toIntOrNull() }
            }
            throw McpProtocolException(
                "MCP request failed with HTTP $status${if (detail.isNotEmpty()) ": $detail" else ""}",
                jsonRpcCode = rpcCode,
                statusCode = status
            )
        }
    }

    private fun extractProtocolVersion(body: JsonObject): String? {
        val params = body["params"] as? JsonObject ?: return null
        val meta = params["_meta"] as? JsonObject ?: return null
        return (meta["io.modelcontextprotocol/protocolVersion"] as? JsonPrimitive)?.contentOrNull
    }

    // WHY: SEP-2243 maps inputSchema properties annotated with x-mcp-header to Mcp-Param-<HeaderName> HTTP headers.
    fun buildParamHeaders(
        inputSchemaJson: String?,
        arguments: JsonElement
    ): Map<String, String> {
        if (inputSchemaJson.isNullOrEmpty() || arguments !is JsonObject) return emptyMap()
        val schema = tryOrNull {
            json.parseToJsonElement(inputSchemaJson).jsonObject
        } ?: return emptyMap()
        val properties = schema["properties"] as? JsonObject ?: return emptyMap()
        val headers = mutableMapOf<String, String>()
        for ((propName, propSchemaElement) in properties) {
            val propObj = propSchemaElement as? JsonObject ?: continue
            val headerAnnotation = propObj["x-mcp-header"] ?: continue
            val headerName = when (headerAnnotation) {
                is JsonPrimitive -> {
                    val content = headerAnnotation.content
                    if (content.equals("true", ignoreCase = true)) {
                        propName
                    } else if (content.equals("false", ignoreCase = true)) {
                        null
                    } else {
                        content
                    }
                }
                else -> null
            }
            if (headerName.isNullOrEmpty() || !isValidHeaderToken(headerName)) continue
            val argVal = arguments[propName] ?: continue
            val encodedValue = formatParamHeaderValue(argVal) ?: continue
            headers["Mcp-Param-$headerName"] = encodedValue
        }
        return headers
    }

    private fun isValidHeaderToken(name: String): Boolean {
        if (name.isEmpty()) return false
        for (ch in name) {
            val code = ch.code
            if (code < 0x21 || code > 0x7E || ch == ':') return false
        }
        return true
    }

    // WHY: SEP-2243 encodes non-ASCII, control chars, or leading/trailing spaces as =?base64?...?= UTF-8.
    @OptIn(ExperimentalEncodingApi::class)
    private fun formatParamHeaderValue(value: JsonElement): String? {
        val rawStr = when (value) {
            is JsonPrimitive -> {
                if (value.isString) value.content else value.content
            }
            else -> return null
        }
        val isSafeAscii = rawStr.isNotEmpty() &&
                !rawStr.startsWith(' ') &&
                !rawStr.endsWith(' ') &&
                rawStr.all { ch -> ch.code in 0x20..0x7E }
        return if (isSafeAscii) {
            rawStr
        } else {
            val b64 = Base64.encode(rawStr.encodeToByteArray())
            "=?base64?$b64?="
        }
    }

    companion object {

        const val JSONRPC_METHOD_NOT_FOUND = -32601

        const val SESSION_INVALID_CODE = -32000

        // WHY: matches 404 or -32000 "session" errors, excluding "Server not initialized" which triggers legacy fallback in probe().
        fun isSessionTerminated(e: McpProtocolException): Boolean =
            e.statusCode == 404 || (e.jsonRpcCode == SESSION_INVALID_CODE && e.message.orEmpty()
                .let { message ->
                    message.contains("session", ignoreCase = true)
                })

        const val MAX_TOOL_LIST_PAGES = 50

        val DEFAULT_MCP_TIMEOUTS =
            HttpTimeouts(connectMs = 30_000, readMs = 60_000, writeMs = 30_000)

        val DEFAULT_HEADERS = mapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Accept" to "application/json, text/event-stream"
        )

        fun clientInfo(): JsonElement = buildJsonObject {
            put("name", "okia")
            put("version", "0.1.0")
        }
    }
}