// WHY: 保护：AppleHttpEngine 的 NSURLSession 委托回调绑定、SSE 流式读取、非 2xx 错误体回传、unary 兜底与取消释放，写坏会导致 Apple 端流卡死、错误吞失或会话泄漏
package com.niki914.okia.transport

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.posix.AF_INET
import platform.posix.SO_NOSIGPIPE
import platform.posix.SO_REUSEADDR
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.read
import platform.posix.setsockopt
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.usleep
import platform.posix.write
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class)
class AppleHttpEngineTest {

    private val engine = AppleHttpEngine()
    private val timeouts = HttpTimeouts(connectMs = 5_000, readMs = 5_000, writeMs = 5_000)

    @Test
    fun stream2xxDeliversHeadersAndSseLines() = runBlocking {
        val sseBody = "data: {\"text\":\"你好\"}\n\n: ping\n\ndata: [DONE]\n"
        val raw = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream\r\n")
            append("X-Trace-Id: apple-1\r\n")
            append("Content-Length: ${sseBody.encodeToByteArray().size}\r\n")
            append("Connection: close\r\n\r\n")
            append(sseBody)
        }
        withLoopbackServer(handler = { clientFd -> writeAll(clientFd, raw) }) { port ->
            val response = withTimeout(5_000) {
                engine.stream(
                    HttpRequest(
                        url = "http://127.0.0.1:$port/v1/chat",
                        method = "POST",
                        headers = mapOf("Authorization" to "Bearer test"),
                        body = "{\"stream\":true}",
                        timeouts = timeouts
                    )
                )
            }
            assertTrue(response is StreamResponse.Ok)
            assertEquals(200, response.statusCode)
            assertEquals("apple-1", response.headers["X-Trace-Id"])
            val lines = withTimeout(5_000) { response.lines.toList() }
            assertEquals(
                listOf("data: {\"text\":\"你好\"}", "", null, "", "data: [DONE]"),
                lines.map { it.data }
            )
        }
    }

    @Test
    fun streamNon2xxBuffersBodyIntoStreamError() = runBlocking {
        val body = "{\"error\":\"rate limited\"}"
        val raw = buildString {
            append("HTTP/1.1 429 Too Many Requests\r\n")
            append("Content-Type: application/json\r\n")
            append("Retry-After: 3\r\n")
            append("Content-Length: ${body.encodeToByteArray().size}\r\n")
            append("Connection: close\r\n\r\n")
            append(body)
        }
        withLoopbackServer(handler = { clientFd -> writeAll(clientFd, raw) }) { port ->
            val response = withTimeout(5_000) {
                engine.stream(
                    HttpRequest(
                        url = "http://127.0.0.1:$port/v1/chat",
                        method = "POST",
                        headers = emptyMap(),
                        body = "{}",
                        timeouts = timeouts
                    )
                )
            }
            assertTrue(response is StreamResponse.Error)
            assertEquals(429, response.statusCode)
            assertEquals(body, response.body)
        }
    }

    @Test
    fun unaryReturnsStatusHeadersAndBody() = runBlocking {
        val body = "{\"ok\":true}"
        val raw = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/json\r\n")
            append("Mcp-Session-Id: sess-42\r\n")
            append("Content-Length: ${body.encodeToByteArray().size}\r\n")
            append("Connection: close\r\n\r\n")
            append(body)
        }
        withLoopbackServer(handler = { clientFd -> writeAll(clientFd, raw) }) { port ->
            val response = withTimeout(5_000) {
                engine.unary(
                    HttpRequest(
                        url = "http://127.0.0.1:$port/mcp",
                        method = "POST",
                        headers = emptyMap(),
                        body = "{\"jsonrpc\":\"2.0\"}",
                        timeouts = timeouts
                    )
                )
            }
            assertEquals(200, response.statusCode)
            assertEquals("sess-42", response.headers["Mcp-Session-Id"])
            assertEquals(body, response.body?.decodeToString())
        }
    }

    @Test
    fun unaryPropagatesTransportErrorIntoErrorMessage() = runBlocking {
        val closedPort = allocateUnusedPort()
        val response = withTimeout(5_000) {
            engine.unary(
                HttpRequest(
                    url = "http://127.0.0.1:$closedPort/unreachable",
                    method = "GET",
                    headers = emptyMap(),
                    body = null,
                    timeouts = HttpTimeouts(connectMs = 2_000, readMs = 2_000, writeMs = 2_000)
                )
            )
        }
        assertNull(response.statusCode)
        assertNull(response.body)
        assertFalse(response.errorMessage.isNullOrBlank())
    }

    @Test
    fun unaryRejectsResponseWhenContentLengthExceedsMaxResponseBytes() = runBlocking {
        val body = "0123456789"
        val raw = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/plain\r\n")
            append("Content-Length: ${body.length}\r\n")
            append("Connection: close\r\n\r\n")
            append(body)
        }
        withLoopbackServer(handler = { clientFd -> writeAll(clientFd, raw) }) { port ->
            val response = withTimeout(5_000) {
                engine.unary(
                    HttpRequest(
                        url = "http://127.0.0.1:$port/large",
                        method = "GET",
                        headers = emptyMap(),
                        body = null,
                        timeouts = timeouts,
                        maxResponseBytes = 5,
                    )
                )
            }
            assertEquals(200, response.statusCode)
            assertNull(response.body)
            assertTrue(response.errorMessage?.contains("5") == true)
        }
    }

    @Test
    fun unaryRejectsChunkedResponseWhenStreamedBodyExceedsMaxResponseBytes() = runBlocking {
        val raw = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/plain\r\n")
            append("Transfer-Encoding: chunked\r\n\r\n")
            append("4\r\n0123\r\n")
            append("6\r\n456789\r\n")
            append("0\r\n\r\n")
        }
        withLoopbackServer(handler = { clientFd -> writeAll(clientFd, raw) }) { port ->
            val response = withTimeout(5_000) {
                engine.unary(
                    HttpRequest(
                        url = "http://127.0.0.1:$port/chunked",
                        method = "GET",
                        headers = emptyMap(),
                        body = null,
                        timeouts = timeouts,
                        maxResponseBytes = 6,
                    )
                )
            }
            assertEquals(200, response.statusCode)
            assertNull(response.body)
            assertTrue(response.errorMessage?.contains("6") == true)
        }
    }

    @Test
    fun unaryPreservesCustomContentTypeAndDefaultsToJsonWhenOmitted() = runBlocking {
        val okRaw = "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
        var customRawReq = ""
        withLoopbackServer(
            onRequest = { customRawReq = it },
            handler = { clientFd -> writeAll(clientFd, okRaw) },
        ) { port ->
            withTimeout(5_000) {
                engine.unary(
                    HttpRequest(
                        url = "http://127.0.0.1:$port/plain",
                        method = "POST",
                        headers = mapOf("content-type" to "text/plain"),
                        body = "hello",
                        timeouts = timeouts,
                    )
                )
            }
        }
        var defaultRawReq = ""
        withLoopbackServer(
            onRequest = { defaultRawReq = it },
            handler = { clientFd -> writeAll(clientFd, okRaw) },
        ) { port ->
            withTimeout(5_000) {
                engine.unary(
                    HttpRequest(
                        url = "http://127.0.0.1:$port/json",
                        method = "POST",
                        headers = emptyMap(),
                        body = "{}",
                        timeouts = timeouts,
                    )
                )
            }
        }
        assertTrue(customRawReq.contains("content-type: text/plain", ignoreCase = true))
        assertTrue(defaultRawReq.contains("Content-Type: application/json; charset=utf-8", ignoreCase = true))
    }

    @Test
    fun streamStopsPromptlyWhenConsumerCancelsMidStream() = runBlocking {
        val keepOpen = AtomicBoolean(true)
        val header = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n"
        val firstChunk = "data: first\n\n"
        val encodedChunk = "${firstChunk.length.toString(16)}\r\n$firstChunk\r\n"
        withLoopbackServer(
            handler = { clientFd ->
                writeAll(clientFd, header + encodedChunk)
                var waited = 0
                while (keepOpen.load() && waited < 3_000) {
                    usleep(10_000u)
                    waited += 10
                }
            }
        ) { port ->
            try {
                val response = withTimeout(5_000) {
                    engine.stream(
                        HttpRequest(
                            url = "http://127.0.0.1:$port/v1/stream",
                            method = "POST",
                            headers = emptyMap(),
                            body = "{}",
                            timeouts = timeouts
                        )
                    )
                }
                assertTrue(response is StreamResponse.Ok)
                val received = withTimeout(2_000) { response.lines.take(1).toList() }
                assertEquals(listOf("data: first"), received.map { it.data })
            } finally {
                keepOpen.store(false)
            }
        }
    }

    private suspend fun withLoopbackServer(
        onRequest: (String) -> Unit = {},
        handler: (Int) -> Unit,
        block: suspend (port: Int) -> Unit
    ) {
        val (serverFd, port) = bindLoopbackSocket()
        val queue = dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)
        dispatch_async(queue) {
            val clientFd = accept(serverFd, null, null)
            if (clientFd >= 0) {
                try {
                    enableNoSigPipe(clientFd)
                    onRequest(drainRequestHeaders(clientFd))
                    handler(clientFd)
                } finally {
                    close(clientFd)
                }
            }
        }
        try {
            block(port)
        } finally {
            close(serverFd)
        }
    }

    private fun allocateUnusedPort(): Int {
        val (fd, port) = bindLoopbackSocket()
        close(fd)
        return port
    }

    private fun bindLoopbackSocket(): Pair<Int, Int> {
        val fd = socket(AF_INET, SOCK_STREAM, 0)
        assertTrue(fd >= 0, "failed to create loopback socket")
        memScoped {
            val reuse = alloc<IntVar>()
            reuse.value = 1
            setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, reuse.ptr, sizeOf<IntVar>().toUInt())

            val addr = alloc<sockaddr_in>()
            addr.sin_len = sizeOf<sockaddr_in>().toUByte()
            addr.sin_family = AF_INET.toUByte()
            addr.sin_port = 0u
            val ip = addr.sin_addr.ptr.reinterpret<UByteVar>()
            ip[0] = 127u
            ip[1] = 0u
            ip[2] = 0u
            ip[3] = 1u

            assertEquals(
                0,
                bind(fd, addr.ptr.reinterpret(), sizeOf<sockaddr_in>().toUInt()),
                "failed to bind loopback socket"
            )
            assertEquals(0, listen(fd, 4), "failed to listen on loopback socket")

            val bound = alloc<sockaddr_in>()
            val len = alloc<socklen_tVar>()
            len.value = sizeOf<sockaddr_in>().toUInt()
            assertEquals(
                0,
                getsockname(fd, bound.ptr.reinterpret(), len.ptr),
                "failed to inspect bound port"
            )
            val rawPort = bound.sin_port.toInt()
            val port = ((rawPort and 0xFF) shl 8) or ((rawPort ushr 8) and 0xFF)
            return fd to port
        }
    }

    private fun enableNoSigPipe(fd: Int) = memScoped {
        val on = alloc<IntVar>()
        on.value = 1
        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, on.ptr, sizeOf<IntVar>().toUInt())
    }

    private fun drainRequestHeaders(clientFd: Int): String = memScoped {
        val buf = allocArray<ByteVar>(4096)
        // WHY: consume the incoming HTTP request before writing the response so NSURLSession does not observe a premature TCP reset on POST bodies.
        val n = read(clientFd, buf, 4096u).toInt()
        if (n <= 0) return ""
        ByteArray(n) { i -> buf[i] }.decodeToString()
    }

    private fun writeAll(clientFd: Int, text: String) {
        val bytes = text.encodeToByteArray()
        bytes.usePinned { pinned ->
            var offset = 0
            while (offset < bytes.size) {
                val written = write(clientFd, pinned.addressOf(offset), (bytes.size - offset).toULong())
                if (written <= 0) break
                offset += written.toInt()
            }
        }
    }
}
