package com.niki914.okia.transport

import com.niki914.okia.util.tryOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class OkHttpEngine(
    private val base: OkHttpClient = OkHttpClient(),
    proxyUrl: String = ""
) : HttpEngine {

    // WHY: invalid proxy URIs fall back to direct connection silently because Okia has no logger.
    private val proxy = AtomicReference(parseProxy(proxyUrl))

    override fun updateProxy(proxyUrl: String) {
        proxy.set(parseProxy(proxyUrl))
    }

    private fun parseProxy(url: String): Proxy? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        return tryOrNull {
            val uri = URI(trimmed)
            val host = uri.host ?: return null
            val port = if (uri.port > 0) uri.port else 80
            when (uri.scheme?.lowercase()) {
                "http", "https" -> Proxy(Proxy.Type.HTTP, InetSocketAddress(host, port))
                "socks", "socks5" -> Proxy(Proxy.Type.SOCKS, InetSocketAddress(host, port))
                else -> null
            }
        }
    }

    private fun proxySelector() = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> =
            proxy.get()?.let { listOf(it) } ?: listOf(Proxy.NO_PROXY)

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    // WHY: OkHttp requires a non-null RequestBody for methods like POST even when body is empty.
    private val emptyBody = object : RequestBody() {
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = 0
        override fun writeTo(writer: BufferedSink) = Unit
    }

    override suspend fun stream(request: HttpRequest): StreamResponse =
        suspendCancellableCoroutine { cont ->
            val call = clientFor(request.timeouts).newCall(request.toOkHttpRequest())
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    // WHY: do not overwrite coroutine cancellation with IOException.
                    if (cont.isCancelled) return
                    cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val headers = response.headersMap()
                        if (response.isSuccessful) {
                            cont.resume(
                                StreamResponse.Ok(
                                    response.code,
                                    headers,
                                    lines(call, response)
                                )
                            )
                        } else {
                            val body = response.body?.string() ?: ""
                            response.close()
                            cont.resume(StreamResponse.Error(response.code, headers, body))
                        }
                    } catch (e: Exception) { // githooks:ignore bare-catch
                        response.close()
                        cont.resumeWithException(e)
                    }
                }
            })
        }

    override suspend fun unary(request: HttpRequest): HttpResponse =
        suspendCancellableCoroutine { cont ->
            val call = clientFor(request.timeouts).newCall(request.toOkHttpRequest())
            val maxBytes = request.maxResponseBytes?.takeIf { it > 0L }
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isCancelled) return
                    cont.resume(
                        HttpResponse(
                            statusCode = null,
                            headers = emptyMap(),
                            body = null,
                            errorMessage = formatTransportError(e),
                        )
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val headers = response.headersMap()
                        val contentLength = response.header("Content-Length")?.trim()?.toLongOrNull()
                        if (maxBytes != null && contentLength != null && contentLength > maxBytes) {
                            call.cancel()
                            if (!cont.isCancelled) {
                                cont.resume(
                                    HttpResponse(
                                        statusCode = response.code,
                                        headers = headers,
                                        body = null,
                                        errorMessage = responseTooLargeMessage(maxBytes),
                                    )
                                )
                            }
                            return
                        }
                        val body = if (maxBytes != null) {
                            readBoundedBytes(response.body, maxBytes)
                        } else {
                            response.body?.bytes()
                        }
                        if (maxBytes != null && body == null && response.body != null) {
                            call.cancel()
                            if (!cont.isCancelled) {
                                cont.resume(
                                    HttpResponse(
                                        statusCode = response.code,
                                        headers = headers,
                                        body = null,
                                        errorMessage = responseTooLargeMessage(maxBytes),
                                    )
                                )
                            }
                            return
                        }
                        if (!cont.isCancelled) {
                            cont.resume(HttpResponse(response.code, headers, body))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        if (!cont.isCancelled) {
                            cont.resume(
                                HttpResponse(
                                    statusCode = null,
                                    headers = emptyMap(),
                                    body = null,
                                    errorMessage = formatTransportError(e),
                                )
                            )
                        }
                    } finally {
                        response.close()
                    }
                }
            })
        }

    override fun close(): Unit = Unit

    private fun readBoundedBytes(responseBody: ResponseBody?, maxBytes: Long): ByteArray? {
        if (responseBody == null) return null
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(READ_CHUNK_SIZE)
        var totalRead = 0L
        responseBody.byteStream().use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n == -1) break
                totalRead += n
                if (totalRead > maxBytes) return null
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun formatTransportError(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() }
            ?: error::class.simpleName
            ?: "HTTP transport error"

    private fun clientFor(timeouts: HttpTimeouts): OkHttpClient =
        base.newBuilder()
            .connectTimeout(timeouts.connectMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeouts.readMs, TimeUnit.MILLISECONDS)
            .writeTimeout(timeouts.writeMs, TimeUnit.MILLISECONDS)
            .proxySelector(proxySelector())
            .build()

    // WHY: register call.cancel() on Job completion because blocking reader.read ignores coroutine cancellation.
    private fun lines(call: Call, response: Response): Flow<SseLine> {
        val chunks = flow<String> {
            val context = currentCoroutineContext()
            context[Job]?.invokeOnCompletion { call.cancel() }
            val body = response.body ?: return@flow
            val reader = body.byteStream().bufferedReader()
            val buffer = CharArray(READ_CHUNK_SIZE)
            while (true) {
                context.ensureActive()
                val n = reader.read(buffer)
                if (n == -1) break
                emit(String(buffer, 0, n))
            }
        }
        return flow {
            try {
                // WHY: run blocking SSE reads on Dispatchers.IO so Default pool workers are not starved.
                SseLineParser().parse(chunks.flowOn(Dispatchers.IO)).collect { emit(it) }
            } finally {
                call.cancel()
                response.close()
            }
        }
    }

    private fun HttpRequest.toOkHttpRequest(): Request {
        val customContentType = headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
            ?.value
        val requestBody = when {
            body != null -> {
                // WHY: encode to UTF-8 bytes before creating RequestBody so caller Content-Type is preserved verbatim without OkHttp appending a charset.
                val mediaType = if (customContentType != null) {
                    customContentType.toMediaTypeOrNull()
                } else {
                    jsonMediaType
                }
                body.toByteArray(Charsets.UTF_8).toRequestBody(mediaType)
            }

            method == "GET" || method == "HEAD" || method == "DELETE" -> null
            else -> emptyBody
        }
        val builder = Request.Builder().url(url).method(method, requestBody)
        headers.forEach { (name, value) -> builder.header(name, value) }
        return builder.build()
    }

    private fun Response.headersMap(): Map<String, String> =
        headers.associate { it.first to it.second }

    private companion object {
        const val READ_CHUNK_SIZE = 8192
    }
}