package com.niki914.okia.mcp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.niki914.okia.util.runCatchingCancellable

/**
 * MCP stdio 子进程抽象。okia 不认识进程 API：宿主（Android app / JVM 测试）
 * 提供实现，okia 只消费流。`launch` 失败返回 null 表示无法启动。
 */
interface StdioProcess {
    val input: java.io.InputStream
    val output: java.io.OutputStream

    /** 终止子进程并释放资源（幂等）。 */
    fun destroy()
}

/** stdio MCP 子进程工厂（宿主注入，可替换为内存管道用于测试）。 */
fun interface StdioProcessLauncher {
    fun launch(transport: McpTransport.Stdio): StdioProcess?
}

/**
 * MCP stdio 传输客户端：initialize 握手 → initialized 通知 → tools/list；
 * tools/call 走同一会话。每台服务器惰性启动一个子进程并复用（与 HTTP
 * 客户端「按服务器名缓存会话」同构）。
 *
 * 生命周期：首次发现/调用时启动；启动失败 → 抛弃缓存、下次重试。读循环在
 * 进程退出时把该会话从缓存移除并回调 [onSessionClosed]，后续请求重新拉起，
 * 与 HTTP 客户端「会话终止后重建」的自愈语义对齐。
 *
 * Design source: MCP stdio transport（2025-06-18）；codex rmcp stdio。
 */
class McpStdioClient(
    private val launcher: StdioProcessLauncher,
    /** 会话因进程退出而关闭时的回调（默认空，测试可注入断言）。 */
    private val onSessionClosed: (serverName: String) -> Unit = {},
) : McpClient {

    private class Entry(val session: StdioSession, val process: StdioProcess)

    private val sessions = HashMap<String, Entry>()
    private val mutex = Mutex()

    @Volatile
    private var closed = false

    override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> {
        val session = sessionFor(server)
        handshake(session)
        return listTools(session)
    }

    override suspend fun callTool(
        server: McpServer,
        toolName: String,
        argumentsJson: String,
        inputSchemaJson: String?,
    ): McpCallResult {
        val session = sessionFor(server)
        val arguments = parseArguments(toolName, argumentsJson)
        val result = session.request(
            "tools/call",
            buildJsonObject {
                put("name", toolName)
                put("arguments", arguments)
            }
        )
        return parseCallResult(result)
    }

    /** 释放所有子进程（Agent 关闭 / 测试收尾）。 */
    suspend fun close() {
        closed = true
        val toClose = mutex.withLock {
            val snapshot = sessions.values.toList()
            sessions.clear()
            snapshot
        }
        toClose.forEach { entry ->
            runCatchingCancellable { entry.session.close() }
            runCatchingCancellable { entry.process.destroy() }
        }
    }

    private suspend fun sessionFor(server: McpServer): StdioSession {
        // 快路径：已有会话直接用
        mutex.withLock { sessions[server.name] }?.let { return it.session }
        if (closed) throw McpProtocolException("stdio MCP client is closed")
        val transport = server.transport as? McpTransport.Stdio
            ?: throw McpProtocolException("server '${server.name}' is not a stdio transport")
        val process = launcher.launch(transport)
            ?: throw McpProtocolException("failed to launch stdio MCP process for '${server.name}'")

        // 会话关闭双向绑定：读循环退出时通过名称感知「自己仍是当前会话才移除」
        val name = server.name
        lateinit var session: StdioSession
        session = StdioSession(
            input = process.input,
            output = process.output,
            onClose = {
                scope.launch {
                    mutex.withLock {
                        if (sessions[name]?.session === session) {
                            sessions.remove(name)
                            onSessionClosed(name)
                        }
                    }
                    runCatchingCancellable { process.destroy() }
                }
            },
        )

        return mutex.withLock {
            sessions[name]?.let { existing ->
                // 并发首启：另一个协程已建立，丢弃本次
                runCatchingCancellable { session.close() }
                runCatchingCancellable { process.destroy() }
                return@withLock existing.session
            }
            sessions[name] = Entry(session, process)
            session
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun handshake(session: StdioSession) {
        session.request(
            "initialize",
            buildJsonObject {
                put("protocolVersion", PROTOCOL_VERSION)
                put("capabilities", buildJsonObject {})
                put("clientInfo", McpWire.clientInfo())
            }
        )
        session.notify("notifications/initialized")
    }

    private suspend fun listTools(session: StdioSession): List<McpDiscoveredTool> {
        val all = ArrayList<McpDiscoveredTool>()
        var cursor: String? = null
        var pages = 0
        while (true) {
            if (++pages > McpWire.MAX_TOOL_LIST_PAGES) {
                throw McpProtocolException("tools/list exceeded ${McpWire.MAX_TOOL_LIST_PAGES} pages (server bug)")
            }
            val params = buildJsonObject {
                if (cursor != null) put("cursor", cursor)
            }
            val result = session.request("tools/list", params.ifEmpty { null })
            all += parseTools(result)
            val next = (result["nextCursor"] as? JsonPrimitive)?.contentOrNull
            if (next.isNullOrEmpty()) break
            cursor = next
        }
        return all
    }

    private fun parseTools(result: JsonObject): List<McpDiscoveredTool> {
        val tools = result["tools"] as? JsonArray
            ?: throw McpProtocolException("tools/list result missing 'tools' array")
        return tools.map { raw ->
            val tool = raw as? JsonObject
                ?: throw McpProtocolException("tools/list entry is not an object")
            val toolName = (tool["name"] as? JsonPrimitive)?.contentOrNull
                ?: throw McpProtocolException("discovered tool missing required 'name'")
            McpDiscoveredTool(
                name = toolName,
                description = (tool["description"] as? JsonPrimitive)?.contentOrNull,
                inputSchemaJson = tool["inputSchema"]?.toString(),
            )
        }
    }

    private fun parseArguments(toolName: String, raw: String): JsonElement {
        return try {
            JSON.parseToJsonElement(raw)
        } catch (e: Exception) { // githooks:ignore bare-catch
            throw McpProtocolException("invalid JSON in tools/call arguments for '$toolName': ${e.message}", cause = e)
        }
    }

    private fun parseCallResult(result: JsonObject): McpCallResult {
        val isError = (result["isError"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false
        val rawContent = result["content"] as? JsonArray ?: JsonArray(emptyList())
        val blocks = rawContent.map { raw ->
            val block = raw as? JsonObject
                ?: throw McpProtocolException("content block is not an object")
            when ((block["type"] as? JsonPrimitive)?.contentOrNull) {
                "text" -> McpContentBlock.Text(
                    (block["text"] as? JsonPrimitive)?.contentOrNull
                        ?: throw McpProtocolException("text block missing 'text'")
                )

                "image" -> McpContentBlock.Image(
                    data = (block["data"] as? JsonPrimitive)?.contentOrNull
                        ?: throw McpProtocolException("image block missing 'data'"),
                    mimeType = (block["mimeType"] as? JsonPrimitive)?.contentOrNull
                        ?: throw McpProtocolException("image block missing 'mimeType'"),
                )

                else -> throw McpProtocolException("unsupported stdio content block type")
            }
        }
        return McpCallResult(isError = isError, content = blocks)
    }

    companion object {
        const val PROTOCOL_VERSION = "2025-06-18"
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}
