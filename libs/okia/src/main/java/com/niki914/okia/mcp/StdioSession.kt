package com.niki914.okia.mcp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.niki914.okia.util.runCatchingCancellable
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.Volatile

/**
 * 运行中的 stdio MCP 子进程：持有 I/O 句柄与一个按 JSON-RPC id 分发响应的
 * 读循环。命令（[McpTransport.Stdio]）如何落到具体进程由宿主注入的
 * [StdioProcessLauncher] 决定——okia 不直接依赖 Android/JVM 进程 API，
 * 便于在 JVM 单测里以假管道验证帧解析与请求分发。
 *
 * 通信约定：stdio 传输使用换行分隔的 JSON（NDJSON），每行一个 JSON-RPC 消息；
 * 服务器写到 stdout 的非 JSON 行（日志）被忽略，stderr 由宿主自行消费。
 */
class StdioSession(
    private val input: InputStream,
    private val output: OutputStream,
    private val onClose: () -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val writeMutex = Mutex()
    private val idCounter = AtomicLong(0)

    // 请求 id → 等待响应的 Channel（读循环按 id 投递）
    private val pending = ConcurrentHashMap<Long, Channel<JsonObject>>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var closed = false

    private var readerJob: Job

    init {
        readerJob = scope.launch { readLoop() }
    }

    fun nextId(): Long = idCounter.incrementAndGet()

    /** 发送一行 JSON-RPC 消息（请求或通知）。 */
    private suspend fun send(line: String) {
        if (closed) throw McpProtocolException("stdio session is closed")
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
                output.write(bytes)
                output.flush()
            }
        }
    }

    /**
     * 发送请求并等待同 id 响应。超时 / 会话关闭 → 抛 [McpProtocolException]。
     * JSON-RPC error 由调用方（McpStdioClient）解析为上层错误。
     */
    suspend fun request(method: String, params: JsonObject?): JsonObject {
        val id = nextId()
        val channel = Channel<JsonObject>(capacity = 1)
        pending[id] = channel
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }
        return try {
            send(body.toString())
            val envelope = channel.receiveCatching().getOrNull()
                ?: throw McpProtocolException("stdio session closed while awaiting '$method'")
            unwrap(envelope)
        } finally {
            pending.remove(id)
        }
    }

    /** 发送通知（无 id、无响应）。 */
    suspend fun notify(method: String, params: JsonObject? = null) {
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            if (params != null) put("params", params)
        }
        send(body.toString())
    }

    private fun unwrap(envelope: JsonObject): JsonObject {
        val id = (envelope["id"] as? JsonPrimitive)?.content
        if (envelope["jsonrpc"]?.let { (it as? JsonPrimitive)?.contentOrNull } != "2.0") {
            throw McpProtocolException("stdio response missing jsonrpc=2.0: ${envelope.toString().take(200)}")
        }
        (envelope["error"] as? JsonObject)?.let { error ->
            val code = (error["code"] as? JsonPrimitive)?.content?.toIntOrNull()
            val message = (error["message"] as? JsonPrimitive)?.contentOrNull ?: "unknown error"
            throw McpProtocolException("MCP JSON-RPC error: $message (id=$id)", jsonRpcCode = code)
        }
        return envelope["result"] as? JsonObject
            ?: throw McpProtocolException("stdio response missing 'result' (id=$id): ${envelope.toString().take(200)}")
    }

    private suspend fun readLoop() {
        try {
            val reader = input.bufferedReader(Charsets.UTF_8)
            while (!closed) {
                val line = withContext(Dispatchers.IO) { reader.readLine() } ?: break
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val envelope = runCatchingCancellable {
                    json.parseToJsonElement(trimmed) as? JsonObject
                }.getOrNull() ?: continue // 非 JSON 行（服务器日志）忽略
                // 仅处理「响应」（有 id 且无 method）；服务器主动请求/通知暂不支持（与 HTTP 客户端同口径收窄）
                val id = (envelope["id"] as? JsonPrimitive)?.content?.toLongOrNull() ?: continue
                if (envelope.containsKey("method")) continue
                pending[id]?.trySend(envelope)
            }
        } catch (e: Exception) { // githooks:ignore bare-catch
            // 读循环因流关闭/异常退出：把失败传递给所有等待者
        } finally {
            closed = true
            val exc = McpProtocolException("stdio transport closed")
            pending.values.forEach { it.trySend(errorEnvelope(exc)) }
            onClose()
        }
    }

    // 会话关闭时给等待者的伪响应（携带 error，经 unwrap 抛 McpProtocolException）
    private fun errorEnvelope(e: McpProtocolException): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("error", buildJsonObject {
            put("code", e.jsonRpcCode ?: -32000)
            put("message", e.message ?: "stdio transport closed")
        })
    }

    suspend fun close() {
        if (closed) return
        closed = true
        runCatchingCancellable { readerJob.cancelAndJoin() }
        runCatchingCancellable { input.close() }
        runCatchingCancellable { output.close() }
        onClose()
    }
}
