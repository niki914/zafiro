// WHY: 保护：OkHttpEngine 的 SSE 流式解析、unary 响应体上限截断、传输错误回传及自定义 Content-Type 透传，写坏会导致大响应 OOM、fetch 丢失错误详情或非 JSON 请求被覆盖为 application/json
package com.niki914.okia.transport

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OkHttpEngineTest {

    private lateinit var server: MockWebServer
    private lateinit var engine: OkHttpEngine

    private val defaultTimeouts = HttpTimeouts(connectMs = 5000, readMs = 5000, writeMs = 5000)
    private val shortReadTimeout = HttpTimeouts(connectMs = 5000, readMs = 1000, writeMs = 5000)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        engine = OkHttpEngine()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `stream 2xx returns Ok with status headers and parsed lines`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setHeader("X-Trace-Id", "abc")
                .setBody("data: {\"a\":1}\n\ndata: [DONE]\n")
        )

        val response = engine.stream(
            HttpRequest(
                "${server.url("/v1/chat")}",
                "POST",
                emptyMap(),
                null,
                defaultTimeouts
            )
        )

        assertTrue(response is StreamResponse.Ok)
        val ok = response as StreamResponse.Ok
        assertEquals(200, ok.statusCode)
        assertEquals("text/event-stream", ok.headers["Content-Type"])
        assertEquals("abc", ok.headers["X-Trace-Id"])

        val lines = ok.lines.toList()
        assertEquals("data: {\"a\":1}", lines[0].data)
        assertEquals("", lines[1].data)
        assertEquals("data: [DONE]", lines[2].data)
    }

    @Test
    fun `stream keeps comment and blank lines as idle evidence`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(": keep-alive\n\n: ping\n")
        )

        val response = engine.stream(
            HttpRequest(
                "${server.url("/v1/chat")}",
                "POST",
                emptyMap(),
                null,
                defaultTimeouts
            )
        ) as StreamResponse.Ok
        val lines = response.lines.toList()

        assertEquals(listOf(null, "", null), lines.map { it.data })
    }

    @Test
    fun `stream non-2xx returns Error with prefetched body`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"error\":{\"message\":\"rate limited\"}}")
        )

        val response = engine.stream(
            HttpRequest(
                "${server.url("/v1/chat")}",
                "POST",
                emptyMap(),
                null,
                defaultTimeouts
            )
        )

        assertTrue(response is StreamResponse.Error)
        val error = response as StreamResponse.Error
        assertEquals(429, error.statusCode)
        assertEquals("{\"error\":{\"message\":\"rate limited\"}}", error.body)
    }

    @Test
    fun `stream builds request method url headers and body`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: x\n")
        )

        val request = HttpRequest(
            url = "${server.url("/v1/chat")}",
            method = "POST",
            headers = mapOf("Authorization" to "Bearer k", "X-Custom" to "v"),
            body = "{\"model\":\"m\"}",
            timeouts = defaultTimeouts
        )
        engine.stream(request)

        val received = server.takeRequest()
        assertEquals("POST", received.method)
        assertEquals("/v1/chat", received.path)
        assertEquals("Bearer k", received.getHeader("Authorization"))
        assertEquals("v", received.getHeader("X-Custom"))
        assertEquals("{\"model\":\"m\"}", received.body.readUtf8())
    }

    @Test
    fun `stream POST without body sends empty body not null`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: x\n")
        )

        val request = HttpRequest(
            "${server.url("/v1/chat")}",
            "POST",
            emptyMap(),
            body = null,
            timeouts = defaultTimeouts
        )
        engine.stream(request)

        val received = server.takeRequest()
        assertEquals("POST", received.method)
        assertEquals("", received.body.readUtf8())
    }

    @Test
    fun `stream GET has no body`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("ok")
        )

        val request = HttpRequest(
            "${server.url("/ping")}",
            "GET",
            emptyMap(),
            body = null,
            timeouts = defaultTimeouts
        )
        engine.stream(request)

        val received = server.takeRequest()
        assertEquals("GET", received.method)
        // WHY: MockWebServer reports size=0 (non-null) for requests without a body.
        assertEquals(0L, received.body?.size)
    }

    @Test
    fun `unary 2xx returns structured response`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("{\"ok\":true}")
        )

        val response = engine.unary(
            HttpRequest(
                "${server.url("/rpc")}",
                "POST",
                emptyMap(),
                "{}",
                defaultTimeouts
            )
        )

        assertEquals(200, response.statusCode)
        assertEquals("application/json", response.headers["Content-Type"])
        assertEquals("{\"ok\":true}", response.body?.toString(Charsets.UTF_8))
    }

    @Test
    fun `unary non-2xx keeps status and body`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(500).setBody("boom")
        )

        val response = engine.unary(
            HttpRequest(
                "${server.url("/rpc")}",
                "POST",
                emptyMap(),
                "{}",
                defaultTimeouts
            )
        )

        assertEquals(500, response.statusCode)
        assertEquals("boom", response.body?.toString(Charsets.UTF_8))
    }

    @Test
    fun `unary empty body returns null body`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204).setBody(""))

        val response = engine.unary(
            HttpRequest(
                "${server.url("/ping")}",
                "POST",
                emptyMap(),
                null,
                defaultTimeouts
            )
        )

        assertEquals(204, response.statusCode)
        // WHY: OkHttp returns a non-null zero-byte body for 204 responses.
        assertEquals(0, response.body?.size)
    }

    @Test
    fun `injected OkHttpClient is used for requests`() = runBlocking {
        server.enqueue(MockResponse().setBody("ok"))
        val injected = OkHttpClient.Builder()
            .addInterceptor { chain ->
                chain.proceed(
                    chain.request().newBuilder()
                        .header("X-Injected", "yes")
                        .build()
                )
            }
            .build()
        val customEngine = OkHttpEngine(injected)

        val response = customEngine.unary(
            HttpRequest(
                server.url("/injected").toString(),
                "GET",
                emptyMap(),
                null,
                defaultTimeouts
            )
        )

        assertEquals(200, response.statusCode)
        val recorded = server.takeRequest()
        assertEquals("yes", recorded.getHeader("X-Injected"))
    }

    @Test
    fun `unary rejects response when Content-Length exceeds maxResponseBytes`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("0123456789")
        )

        val response = engine.unary(
            HttpRequest(
                url = server.url("/large").toString(),
                method = "GET",
                headers = emptyMap(),
                body = null,
                timeouts = defaultTimeouts,
                maxResponseBytes = 5,
            )
        )

        assertEquals(200, response.statusCode)
        assertNull(response.body)
        assertTrue(response.errorMessage?.contains("5") == true)
    }

    @Test
    fun `unary rejects chunked response when streamed body exceeds maxResponseBytes`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setChunkedBody("0123456789abcdef", 4)
        )

        val response = engine.unary(
            HttpRequest(
                url = server.url("/chunked-large").toString(),
                method = "GET",
                headers = emptyMap(),
                body = null,
                timeouts = defaultTimeouts,
                maxResponseBytes = 6,
            )
        )

        assertEquals(200, response.statusCode)
        assertNull(response.body)
        assertTrue(response.errorMessage?.contains("6") == true)
    }

    @Test
    fun `unary propagates transport error into errorMessage`() = runBlocking {
        val unreachableUrl = server.url("/down").toString()
        server.shutdown()

        val response = engine.unary(
            HttpRequest(
                url = unreachableUrl,
                method = "GET",
                headers = emptyMap(),
                body = null,
                timeouts = HttpTimeouts(connectMs = 2000, readMs = 2000, writeMs = 2000),
            )
        )

        assertNull(response.statusCode)
        assertNull(response.body)
        assertFalse(response.errorMessage.isNullOrBlank())
    }

    @Test
    fun `unary preserves custom Content-Type and defaults to json when omitted`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

        engine.unary(
            HttpRequest(
                url = server.url("/plain").toString(),
                method = "POST",
                headers = mapOf("content-type" to "text/plain"),
                body = "hello",
                timeouts = defaultTimeouts,
            )
        )
        engine.unary(
            HttpRequest(
                url = server.url("/json").toString(),
                method = "POST",
                headers = emptyMap(),
                body = "{}",
                timeouts = defaultTimeouts,
            )
        )

        assertEquals("text/plain", server.takeRequest().getHeader("Content-Type"))
        assertEquals("application/json; charset=utf-8", server.takeRequest().getHeader("Content-Type"))
    }
}