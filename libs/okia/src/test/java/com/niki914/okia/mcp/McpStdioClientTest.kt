// 保护：stdio MCP 客户端的 NDJSON 帧解析、JSON-RPC 分发、握手/工具列表/调用，
// 以及子进程退出后未决请求的失败。用内存队列模拟子进程 I/O，不依赖真实进程。
package com.niki914.okia.mcp

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.niki914.okia.util.runCatchingCancellable
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class McpStdioClientTest {

    /** 读侧：阻塞式队列，测试向其中投递「服务器 stdout」。 */
    private class QueueInputStream : InputStream() {
        private val chunks = LinkedBlockingQueue<ByteArray>()
        private var current = ByteArray(0)
        private var pos = 0

        fun offer(text: String) {
            chunks.put((text + "\n").toByteArray(Charsets.UTF_8))
        }

        fun end() {
            chunks.put(END)
        }

        override fun read(): Int {
            while (pos >= current.size) {
                val next = chunks.take()
                if (next === END) return -1
                current = next
                pos = 0
            }
            return current[pos++].toInt() and 0xFF
        }

        // 关键：覆盖批量读，返回当前可用字节即止（真实进程流也是短读）。
        // 默认 InputStream.read(byte[]) 会循环 read() 直到 EOF，造成读循环永久阻塞。
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (pos >= current.size) {
                val next = chunks.take()
                if (next === END) return -1
                current = next
                pos = 0
            }
            val n = minOf(len, current.size - pos)
            System.arraycopy(current, pos, b, off, n)
            pos += n
            return n
        }

        private companion object {
            val END = ByteArray(0)
        }
    }

    /** 写侧：把客户端写入的字节按行切分，测试可阻塞读取。 */
    private class RecordingOutputStream : OutputStream() {
        private val lines = LinkedBlockingQueue<String>()
        private val sb = StringBuilder()

        @Synchronized // githooks:ignore monitor-lock 测试用流写入的简单互斥，非生产并发路径
        override fun write(b: Int) {
            if (b == '\n'.code) {
                lines.put(sb.toString())
                sb.setLength(0)
            } else {
                sb.append(b.toInt().toChar())
            }
        }

        suspend fun nextLine(): JsonObject = withContext(Dispatchers.IO) {
            val line = lines.poll(5, TimeUnit.SECONDS) ?: error("client wrote no line within 5s")
            Json.parseToJsonElement(line).jsonObject
        }
    }

    private class Harness(
        private val input: QueueInputStream = QueueInputStream(),
        private val output: RecordingOutputStream = RecordingOutputStream(),
    ) {
        val destroyCalls = AtomicInteger()

        fun process() = object : StdioProcess {
            override val input: InputStream = this@Harness.input
            override val output: OutputStream = this@Harness.output
            override fun destroy() {
                destroyCalls.incrementAndGet()
            }
        }

        fun offer(text: String) = input.offer(text)
        fun end() = input.end()
        suspend fun nextRequest() = output.nextLine()
    }

    private fun JsonObject.method() = this["method"]!!.jsonPrimitive.content
    private fun JsonObject.id() = this["id"]!!.jsonPrimitive.content.toLong()

    private fun server(name: String = "fs") = McpServer(
        name = name,
        transport = McpTransport.Stdio(command = "fake"),
        headers = emptyMap(),
        enabled = true,
    )

    private fun result(id: Long, resultJson: String) =
        """{"jsonrpc":"2.0","id":$id,"result":$resultJson}"""

    @Test
    fun `discover performs initialize then initialized then paginated tools list`() = runBlocking(kotlinx.coroutines.Dispatchers.Default) {
        val h = Harness()
        val client = McpStdioClient({ h.process() })

        val discovery = async { client.discoverTools(server()) }

        val init = h.nextRequest()
        assertEquals("initialize", init.method())
        h.offer(result(init.id(), """{"protocolVersion":"2025-06-18","capabilities":{}}"""))

        val initialized = h.nextRequest()
        assertEquals("notifications/initialized", initialized.method())
        assertFalse(initialized.containsKey("id"))

        val page1 = h.nextRequest()
        assertEquals("tools/list", page1.method())
        h.offer(result(page1.id(), """{"tools":[{"name":"a","description":"da"}],"nextCursor":"p2"}"""))

        val page2 = h.nextRequest()
        assertEquals("tools/list", page2.method())
        assertTrue(page2["params"].toString().contains("p2"))
        h.offer(result(page2.id(), """{"tools":[{"name":"b"}]}"""))

        val tools = withTimeout(5_000) { discovery.await() }
        assertEquals(listOf("a", "b"), tools.map { it.name })
        client.close()
    }

    @Test
    fun `callTool sends tools-call and parses text content`() = runBlocking(kotlinx.coroutines.Dispatchers.Default) {
        val h = Harness()
        val client = McpStdioClient({ h.process() })

        val call = async { client.callTool(server(), "read", """{"path":"/x"}""", null) }

        val req = h.nextRequest()
        assertEquals("tools/call", req.method())
        h.offer(result(req.id(), """{"content":[{"type":"text","text":"hello"}]}"""))

        val outcome = withTimeout(5_000) { call.await() }
        assertFalse(outcome.isError)
        assertEquals("hello", (outcome.content.single() as McpContentBlock.Text).text)
        client.close()
    }

    @Test
    fun `json rpc error surfaces with code`() = runBlocking(kotlinx.coroutines.Dispatchers.Default) {
        val h = Harness()
        val client = McpStdioClient({ h.process() })

        val call = async { runCatchingCancellable { client.callTool(server(), "boom", "{}", null) } }
        val req = h.nextRequest()
        h.offer("""{"jsonrpc":"2.0","id":${req.id()},"error":{"code":-32601,"message":"no such tool"}}""")

        val err = withTimeout(5_000) { call.await() }.exceptionOrNull()
        assertTrue("expected McpProtocolException, got $err", err is McpProtocolException)
        assertEquals(-32601, (err as McpProtocolException).jsonRpcCode)
        client.close()
    }

    @Test
    fun `non-json stdout lines are ignored`() = runBlocking(kotlinx.coroutines.Dispatchers.Default) {
        val h = Harness()
        val client = McpStdioClient({ h.process() })

        val call = async { client.callTool(server(), "read", "{}", null) }
        val req = h.nextRequest()

        h.offer("debug: starting server")
        h.offer("not json at all")
        h.offer(result(req.id(), """{"content":[{"type":"text","text":"ok"}]}"""))

        val outcome = withTimeout(5_000) { call.await() }
        assertEquals("ok", (outcome.content.single() as McpContentBlock.Text).text)
        client.close()
    }

    @Test
    fun `process exit fails the pending request`() = runBlocking(kotlinx.coroutines.Dispatchers.Default) {
        val h = Harness()
        val client = McpStdioClient({ h.process() })

        val call = async { runCatchingCancellable { client.callTool(server(), "read", "{}", null) } }
        h.nextRequest()
        h.end() // 子进程 stdout EOF

        val err = withTimeout(5_000) { call.await() }.exceptionOrNull()
        assertTrue("expected McpProtocolException on exit, got $err", err is McpProtocolException)
        client.close()
    }

    @Test
    fun `callTool on non-stdio server fails clearly`() = runBlocking(kotlinx.coroutines.Dispatchers.Default) {
        val h = Harness()
        val client = McpStdioClient({ h.process() })
        val httpServer = McpServer(
            name = "web",
            transport = McpTransport.Http("http://x"),
            headers = emptyMap(),
            enabled = true,
        )

        val err = runCatchingCancellable { client.callTool(httpServer, "t", "{}", null) }.exceptionOrNull()
        assertTrue("expected McpProtocolException, got $err", err is McpProtocolException)
        client.close()
    }
}
