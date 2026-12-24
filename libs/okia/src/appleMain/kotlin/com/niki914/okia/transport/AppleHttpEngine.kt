package com.niki914.okia.transport

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookieAcceptPolicy
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseCancel
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSURLSessionTask
import platform.Foundation.dataTaskWithRequest
import platform.darwin.NSObject
import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal actual fun createDefaultHttpEngine(proxyUrl: String): HttpEngine =
    AppleHttpEngine(proxyUrl = proxyUrl)

@OptIn(ExperimentalAtomicApi::class)
class AppleHttpEngine(
    proxyUrl: String = ""
) : HttpEngine {

    @Volatile
    private var proxyDictionary: Map<Any?, Any?>? = parseAppleProxyDictionary(proxyUrl)

    override fun updateProxy(proxyUrl: String) {
        proxyDictionary = parseAppleProxyDictionary(proxyUrl)
    }

    override suspend fun stream(request: HttpRequest): StreamResponse {
        val urlRequest = buildUrlRequest(request)
        return suspendCancellableCoroutine { cont ->
            val delegate = StreamSessionDelegate(cont)
            // WHY: delegateQueue=null creates a private serial queue so didReceiveResponse, didReceiveData, and didCompleteWithError execute strictly in order.
            val session = NSURLSession.sessionWithConfiguration(
                configuration = createSessionConfig(request.timeouts, isStream = true),
                delegate = delegate,
                delegateQueue = null
            )
            val task = session.dataTaskWithRequest(urlRequest)
            delegate.attach(session, task)
            cont.invokeOnCancellation {
                delegate.cancelBeforeHeaders()
            }
            task.resume()
        }
    }

    override suspend fun unary(request: HttpRequest): HttpResponse {
        val urlRequest = buildUrlRequest(request)
        return suspendCancellableCoroutine { cont ->
            val session = NSURLSession.sessionWithConfiguration(
                createSessionConfig(request.timeouts, isStream = false)
            )
            val resumed = AtomicBoolean(false)
            val task = session.dataTaskWithRequest(urlRequest) { data, response, error ->
                try {
                    if (!resumed.compareAndSet(false, true)) return@dataTaskWithRequest
                    if (cont.isCancelled) return@dataTaskWithRequest
                    if (error != null) {
                        cont.resume(HttpResponse(null, emptyMap(), null))
                        return@dataTaskWithRequest
                    }
                    val httpResp = response as? NSHTTPURLResponse
                    if (httpResp == null) {
                        cont.resume(HttpResponse(null, emptyMap(), null))
                        return@dataTaskWithRequest
                    }
                    cont.resume(
                        HttpResponse(
                            statusCode = httpResp.statusCode.toInt(),
                            headers = httpResp.headersMap(),
                            body = data?.toByteArray() ?: ByteArray(0)
                        )
                    )
                } finally {
                    session.finishTasksAndInvalidate()
                }
            }
            cont.invokeOnCancellation {
                resumed.store(true)
                task.cancel()
                session.invalidateAndCancel()
            }
            task.resume()
        }
    }

    override fun close(): Unit = Unit

    // WHY: ephemeral session per request because connectionProxyDictionary and timeouts are session-level settings; connect/write timeouts have no exact NSURLSession equivalents and approximate via timeoutIntervalForRequest.
    private fun createSessionConfig(
        timeouts: HttpTimeouts,
        isStream: Boolean
    ): NSURLSessionConfiguration {
        val config = NSURLSessionConfiguration.ephemeralSessionConfiguration()
        proxyDictionary?.let { config.connectionProxyDictionary = it }
        val requestTimeoutSec = requestTimeoutSeconds(timeouts)
        config.timeoutIntervalForRequest = requestTimeoutSec
        if (!isStream) {
            val totalSec = (timeouts.connectMs + timeouts.readMs + timeouts.writeMs) / 1000.0
            if (totalSec > 0.0) {
                config.timeoutIntervalForResource = maxOf(requestTimeoutSec, totalSec)
            }
        }
        // WHY: leave timeoutIntervalForResource at Apple's default for streams so long SSE generations are bounded by idle gaps (timeoutIntervalForRequest), not total response duration.
        config.HTTPCookieAcceptPolicy = NSHTTPCookieAcceptPolicy.NSHTTPCookieAcceptPolicyNever
        config.URLCache = null
        return config
    }

    private class StreamSessionDelegate(
        private val cont: CancellableContinuation<StreamResponse>
    ) : NSObject(), NSURLSessionDataDelegateProtocol {

        private val headerResumed = AtomicBoolean(false)
        private val cancelledBeforeHeaders = AtomicBoolean(false)
        private val streamCancelledByConsumer = AtomicBoolean(false)

        private var sessionRef: NSURLSession? = null
        private var taskRef: NSURLSessionDataTask? = null

        private var isSuccessStream: Boolean = false
        private var activeChannel: Channel<ByteArray>? = null

        private var errorStatusCode: Int = 0
        private var errorHeaders: Map<String, String> = emptyMap()
        private var errorBodyChunks: MutableList<ByteArray>? = null

        fun attach(session: NSURLSession, task: NSURLSessionDataTask) {
            sessionRef = session
            taskRef = task
        }

        fun cancelBeforeHeaders() {
            cancelledBeforeHeaders.store(true)
            headerResumed.store(true)
            taskRef?.cancel()
            sessionRef?.invalidateAndCancel()
        }

        override fun URLSession(
            session: NSURLSession,
            dataTask: NSURLSessionDataTask,
            didReceiveResponse: NSURLResponse,
            completionHandler: (NSURLSessionResponseDisposition) -> Unit
        ) {
            if (cancelledBeforeHeaders.load() || cont.isCancelled) {
                completionHandler(NSURLSessionResponseCancel)
                session.invalidateAndCancel()
                return
            }
            val httpResp = didReceiveResponse as? NSHTTPURLResponse
            if (httpResp == null) {
                if (headerResumed.compareAndSet(false, true) && !cont.isCancelled) {
                    cont.resumeWithException(AppleHttpException("Non-HTTP response"))
                }
                completionHandler(NSURLSessionResponseCancel)
                session.invalidateAndCancel()
                return
            }
            val code = httpResp.statusCode.toInt()
            val headers = httpResp.headersMap()
            if (code in 200..299) {
                // WHY: UNLIMITED channel with trySend avoids blocking the serial delegate queue before the caller begins collecting lines.
                val channel = Channel<ByteArray>(Channel.UNLIMITED)
                activeChannel = channel
                isSuccessStream = true
                val lines = buildLinesFlow(channel, dataTask, session)
                if (headerResumed.compareAndSet(false, true)) {
                    if (cont.isCancelled) {
                        channel.close()
                        completionHandler(NSURLSessionResponseCancel)
                        session.invalidateAndCancel()
                        return
                    }
                    cont.resume(StreamResponse.Ok(code, headers, lines))
                    completionHandler(NSURLSessionResponseAllow)
                } else {
                    channel.close()
                    completionHandler(NSURLSessionResponseCancel)
                    session.invalidateAndCancel()
                }
            } else {
                errorStatusCode = code
                errorHeaders = headers
                errorBodyChunks = mutableListOf()
                completionHandler(NSURLSessionResponseAllow)
            }
        }

        override fun URLSession(
            session: NSURLSession,
            dataTask: NSURLSessionDataTask,
            didReceiveData: NSData
        ) {
            val bytes = didReceiveData.toByteArray()
            if (bytes.isEmpty()) return
            if (isSuccessStream) {
                activeChannel?.trySend(bytes)
            } else {
                errorBodyChunks?.add(bytes)
            }
        }

        override fun URLSession(
            session: NSURLSession,
            task: NSURLSessionTask,
            didCompleteWithError: NSError?
        ) {
            try {
                if (isSuccessStream) {
                    val channel = activeChannel
                    if (didCompleteWithError == null || streamCancelledByConsumer.load()) {
                        channel?.close()
                    } else {
                        // WHY: pass an Exception cause so RealAgentLoop classifies mid-stream failures as retryable Transport errors.
                        channel?.close(AppleHttpException(didCompleteWithError))
                    }
                } else if (headerResumed.compareAndSet(false, true) && !cont.isCancelled) {
                    if (didCompleteWithError != null) {
                        cont.resumeWithException(AppleHttpException(didCompleteWithError))
                    } else {
                        val body = joinChunks(errorBodyChunks).decodeToString()
                        cont.resume(StreamResponse.Error(errorStatusCode, errorHeaders, body))
                    }
                }
            } finally {
                // WHY: NSURLSession strongly retains its delegate until invalidated; always release on completion.
                session.finishTasksAndInvalidate()
                sessionRef = null
                taskRef = null
                errorBodyChunks = null
            }
        }

        private fun buildLinesFlow(
            channel: Channel<ByteArray>,
            task: NSURLSessionDataTask,
            session: NSURLSession
        ): Flow<SseLine> {
            val chunks = flow {
                val context = currentCoroutineContext()
                val decoder = Utf8StreamDecoder()
                for (bytes in channel) {
                    context.ensureActive()
                    val text = decoder.feed(bytes)
                    if (text.isNotEmpty()) emit(text)
                }
                val tail = decoder.flush()
                if (tail.isNotEmpty()) emit(tail)
            }
            return flow {
                try {
                    SseLineParser().parse(chunks).collect { emit(it) }
                } finally {
                    streamCancelledByConsumer.store(true)
                    channel.close()
                    task.cancel()
                    session.invalidateAndCancel()
                }
            }
        }

        private fun joinChunks(chunks: List<ByteArray>?): ByteArray {
            if (chunks.isNullOrEmpty()) return ByteArray(0)
            if (chunks.size == 1) return chunks[0]
            val total = chunks.sumOf { it.size }
            val result = ByteArray(total)
            var offset = 0
            for (chunk in chunks) {
                chunk.copyInto(result, destinationOffset = offset)
                offset += chunk.size
            }
            return result
        }
    }
}
