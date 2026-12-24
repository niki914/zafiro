// githooks:ignore-file file-token-limit
package com.niki914.okia.loop

import com.niki914.okia.error.CallbackException
import com.niki914.okia.error.LLMErrorCode
import com.niki914.okia.error.RetryPolicy
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.fake.FakeHttpEngine
import com.niki914.okia.fake.FakeProtocolMapper
import com.niki914.okia.fake.RecordingToolExecutor
import com.niki914.okia.fake.localTool
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.hooks.HttpRequestHolder
import com.niki914.okia.hooks.SerializationHolder
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.okia.transport.StreamResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RealAgentLoopRetryTest {

    private fun user(text: String) = Message.User(listOf(ContentBlock.Text(text)))

    private fun textOf(message: AssistantMessage): String =
        (message.content.single() as ContentBlock.Text).text

    private fun completed(stopReason: StopReason? = StopReason.Stop) =
        ProtocolEvent.Completed(stopReason = stopReason)

    private fun loopRequest(
        events: Flow<ProtocolEvent>,
        engine: FakeHttpEngine = FakeHttpEngine(),
        onCommit: suspend (List<Message>) -> Unit = {}
    ): LoopRequest = LoopRequest(
        snapshot = RequestSnapshot(
            endpoint = "https://api.test/v1",
            apiKey = "test-key",
            model = "test-model",
            systemPrompt = null,
            temperature = 0.7f,
            maxTokens = 100,
            headers = emptyMap(),
            timeouts = HttpTimeouts(1_000, 1_000, 1_000),
            tools = emptyList()
        ),
        history = listOf(user("hi")),
        input = "hi",
        options = LoopOptions(),
        idleTimeoutSeconds = null,
        toolRegistry = DefaultToolRegistry(),
        protocolMapper = FakeProtocolMapper(events),
        hooks = emptyList(),
        httpEngine = engine,
        retryPolicy = RetryPolicy(),
        onCommit = onCommit
    )

    private fun loopRequest(
        events: List<ProtocolEvent>,
        engine: FakeHttpEngine = FakeHttpEngine(),
        onCommit: suspend (List<Message>) -> Unit = {}
    ): LoopRequest = loopRequest(events.asFlow(), engine = engine, onCommit = onCommit)

    private fun errorResponse(
        status: Int,
        body: String = "boom",
        headers: Map<String, String> = emptyMap()
    ) =
        StreamResponse.Error(status, headers, body)

    private fun okResponse() =
        StreamResponse.Ok(200, mapOf("Content-Type" to "text/event-stream"), emptyFlow())

    private suspend fun runLoop(
        request: LoopRequest,
        emitted: MutableList<TurnEvent> = mutableListOf()
    ): TurnResult = RealAgentLoop().run(request) { emitted += it }

    private class RecordingHooks(private val calls: MutableList<String>) : Hooks {
        override suspend fun beforeInput(input: com.niki914.okia.hooks.InputHolder) {
            calls += "beforeInput"
        }

        override suspend fun afterInput(input: com.niki914.okia.hooks.InputHolder) {
            calls += "afterInput"
        }

        override suspend fun beforeSerialization(request: SerializationHolder) {
            calls += "beforeSerialization"
        }

        override suspend fun afterSerialization(
            request: SerializationHolder,
            httpRequest: HttpRequest
        ) {
            calls += "afterSerialization"
        }

        override suspend fun beforeRequest(request: HttpRequestHolder) {
            calls += "beforeRequest"
        }

        override suspend fun afterRequest(request: HttpRequest) {
            calls += "afterRequest"
        }
    }

    @Test
    fun transient503sRetryThenSucceed() = runTest {
        val engine = FakeHttpEngine()
        var call = 0
        engine.streamResult = { if (call++ < 2) errorResponse(503) else okResponse() }
        val emitted = mutableListOf<TurnEvent>()
        val result = runLoop(loopRequest(listOf(completed()), engine = engine), emitted)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertEquals(3, engine.streamedRequests.size)
        val retries = emitted.filterIsInstance<TurnEvent.RetryScheduled>()
        assertEquals(2, retries.size)
        assertEquals(1, retries[0].attempt)
        assertEquals(2, retries[1].attempt)
        assertEquals(3, retries[0].maxAttempts)
        assertEquals("HTTP 503", retries[0].reason)
        assertTrue(retries[0].delayMs in 450..550)
        assertTrue(retries[1].delayMs in 900..1100)
    }

    @Test
    fun transportRetryExhaustedWithoutTurnPolicyReturnsOriginalCode() = runTest {
        val engine = FakeHttpEngine().apply { streamResult = { errorResponse(503) } }
        val emitted = mutableListOf<TurnEvent>()
        val result = runLoop(loopRequest(listOf(completed()), engine = engine), emitted)

        val failed = result as TurnResult.Failed
        assertEquals(LLMErrorCode.Overloaded, failed.error.code)
        assertEquals(503, failed.error.statusCode)
        assertEquals(4, engine.streamedRequests.size)
        assertEquals(3, emitted.count { it is TurnEvent.RetryScheduled })
    }

    @Test
    fun retryAfterHeaderTakesPriorityOverBackoff() = runTest {
        val engine = FakeHttpEngine()
        var call = 0
        engine.streamResult = {
            if (call++ == 0) errorResponse(
                429,
                headers = mapOf("Retry-After" to "10")
            ) else okResponse()
        }
        val emitted = mutableListOf<TurnEvent>()
        val result = runLoop(loopRequest(listOf(completed()), engine = engine), emitted)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        val retry = emitted.filterIsInstance<TurnEvent.RetryScheduled>().single()
        assertEquals(10_000, retry.delayMs)
    }

    @Test
    fun retryAfterMsHeaderTakesTopPriority() = runTest {
        val engine = FakeHttpEngine()
        var call = 0
        engine.streamResult = {
            if (call++ == 0) {
                errorResponse(
                    429,
                    headers = mapOf("retry-after-ms" to "250", "Retry-After" to "10")
                )
            } else okResponse()
        }
        val emitted = mutableListOf<TurnEvent>()
        runLoop(loopRequest(listOf(completed()), engine = engine), emitted)

        val retry = emitted.filterIsInstance<TurnEvent.RetryScheduled>().single()
        assertEquals(250, retry.delayMs)
    }

    @Test
    fun exponentialBackoffSequenceWithCap() = runTest {
        val engine = FakeHttpEngine().apply { streamResult = { errorResponse(503) } }
        val request = loopRequest(listOf(completed()), engine = engine).copy(
            retryPolicy = RetryPolicy(maxAttempts = 4, baseDelayMs = 100, maxDelayMs = 1_000)
        )
        val emitted = mutableListOf<TurnEvent>()
        runLoop(request, emitted)

        val delays = emitted.filterIsInstance<TurnEvent.RetryScheduled>().map { it.delayMs }
        assertEquals(4, delays.size)
        assertTrue(delays[0] in 90..110)
        assertTrue(delays[1] in 180..220)
        assertTrue(delays[2] in 360..440)
        assertTrue(delays[3] in 720..880)
    }

    @Test
    fun exponentialBackoffCapsAtMaxDelay() = runTest {
        val engine = FakeHttpEngine().apply { streamResult = { errorResponse(503) } }
        val request = loopRequest(listOf(completed()), engine = engine).copy(
            retryPolicy = RetryPolicy(maxAttempts = 6, baseDelayMs = 1_000, maxDelayMs = 1_500)
        )
        val emitted = mutableListOf<TurnEvent>()
        runLoop(request, emitted)

        val delays = emitted.filterIsInstance<TurnEvent.RetryScheduled>().map { it.delayMs }
        assertEquals(6, delays.size)
        assertTrue(delays[0] in 900..1100)
        assertTrue(delays[1] in 1350..1650)
        assertTrue(delays[2] in 1350..1650)
    }

    @Test
    fun auth401FailsImmediatelyWithoutRetry() = runTest {
        val engine = FakeHttpEngine().apply { streamResult = { errorResponse(401) } }
        val emitted = mutableListOf<TurnEvent>()
        val result = runLoop(loopRequest(listOf(completed()), engine = engine), emitted)

        assertEquals(LLMErrorCode.Auth, (result as TurnResult.Failed).error.code)
        assertEquals(1, engine.streamedRequests.size)
        assertTrue(emitted.none { it is TurnEvent.RetryScheduled })
    }

    @Test
    fun clientError400FailsImmediatelyAsParse() = runTest {
        val engine = FakeHttpEngine().apply { streamResult = { errorResponse(400) } }
        val result = runLoop(loopRequest(listOf(completed()), engine = engine))

        assertEquals(LLMErrorCode.Parse, (result as TurnResult.Failed).error.code)
        assertEquals(1, engine.streamedRequests.size)
    }

    @Test
    fun quota402FailsImmediately() = runTest {
        val engine = FakeHttpEngine().apply { streamResult = { errorResponse(402) } }
        val result = runLoop(loopRequest(listOf(completed()), engine = engine))
        assertEquals(LLMErrorCode.Quota, (result as TurnResult.Failed).error.code)
        assertEquals(1, engine.streamedRequests.size)
    }

    @Test
    fun networkErrorRetriesThenFailsWithTransport() = runTest {
        val engine = FakeHttpEngine().apply { streamError = RuntimeException("connection refused") }
        val emitted = mutableListOf<TurnEvent>()
        val result = runLoop(loopRequest(listOf(completed()), engine = engine), emitted)

        assertEquals(LLMErrorCode.Transport, (result as TurnResult.Failed).error.code)
        assertEquals(4, engine.streamedRequests.size)
        assertEquals(3, emitted.count { it is TurnEvent.RetryScheduled })
    }

    @Test
    fun cancellationDuringRetryBackoffPropagates() = runTest {
        val engine = FakeHttpEngine().apply { streamResult = { errorResponse(503) } }
        var caught: CancellationException? = null
        val job = launch {
            try {
                RealAgentLoop().run(loopRequest(listOf(completed()), engine = engine)) { }
            } catch (e: CancellationException) {
                caught = e
            }
        }
        // WHY: advance until the first 503 suspends on retry backoff.
        runCurrent()
        assertTrue(caught == null)
        job.cancel()
        runCurrent()
        assertTrue(caught != null)
    }

    @Test
    fun hooksRunOnEveryRetryAttempt() = runTest {
        val calls = mutableListOf<String>()
        val engine = FakeHttpEngine()
        var call = 0
        engine.streamResult = { if (call++ < 2) errorResponse(503) else okResponse() }
        val request = loopRequest(listOf(completed()), engine = engine).copy(
            hooks = listOf(
                RecordingHooks(calls)
            )
        )

        val result = runLoop(request)
        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        // WHY: Request hooks rerun per transport attempt, whereas Serialization/Input run once per segment/turn.
        assertEquals(3, calls.count { it == "beforeRequest" })
        assertEquals(3, calls.count { it == "afterRequest" })
        assertEquals(1, calls.count { it == "beforeSerialization" })
        assertEquals(1, calls.count { it == "afterSerialization" })
        assertEquals(1, calls.count { it == "beforeInput" })
    }

    @Test
    fun streamInterruptionDropsPartialAndRetriesSegment() = runTest {
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(ProtocolEvent.TextDelta("par")),
                listOf(ProtocolEvent.TextDelta("ok"), completed())
            )
        ).apply {
            interruptRound = 0
            interruptAfterEvents = 1
        }
        val commits = mutableListOf<List<Message>>()
        val emitted = mutableListOf<TurnEvent>()
        val request = loopRequest(emptyFlow(), onCommit = { commits += it }).copy(
            protocolMapper = mapper,
            options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 1))
        )
        val result = runLoop(request, emitted)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertEquals(1, commits.size)
        assertEquals("ok", textOf((commits.single().single() as Message.Assistant).message))
        val retry = emitted.filterIsInstance<TurnEvent.RetryScheduled>().single()
        assertEquals(1, retry.maxAttempts)
        assertTrue(retry.reason.contains("stream"))
    }

    @Test
    fun streamInterruptionWithoutTurnPolicyCommitsPartialAndFails() = runTest {
        val mapper = FakeProtocolMapper(
            listOf(listOf(ProtocolEvent.TextDelta("par")))
        ).apply {
            interruptRound = 0
            interruptAfterEvents = 1
        }
        val commits = mutableListOf<List<Message>>()
        val request =
            loopRequest(emptyFlow(), onCommit = { commits += it }).copy(protocolMapper = mapper)

        val result = runLoop(request)
        val failed = result as TurnResult.Failed
        assertEquals(LLMErrorCode.Transport, failed.error.code)
        assertEquals(1, commits.size)
        assertEquals("par", textOf((commits.single().single() as Message.Assistant).message))
    }

    @Test
    fun segmentRetryReusesCommittedToolResults() = runTest {
        val registry = DefaultToolRegistry()
        val executor = RecordingToolExecutor()
        registry.register(localTool("t1"), executor)
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("c1", "t1", "{}"),
                    completed(StopReason.ToolUse)
                ),
                listOf(
                    ProtocolEvent.ToolCallReady("c2", "t1", "{}"),
                    completed(StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.TextDelta("half")),
                listOf(ProtocolEvent.TextDelta("final"), completed())
            )
        ).apply {
            interruptRound = 2
            interruptAfterEvents = 1
        }
        val request = loopRequest(emptyFlow()).copy(
            protocolMapper = mapper,
            toolRegistry = registry,
            options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 1))
        )
        val result = runLoop(request)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        val lastHistory = mapper.builtHistories.last()
        assertTrue(lastHistory.last() is Message.ToolResult)
        assertEquals(2, lastHistory.count { it is Message.ToolResult })
        assertEquals(2, executor.calls.size)
        assertTrue(
            mapper.builtHistories.none { h ->
                h.any { msg ->
                    msg is Message.Assistant && msg.message.content.any {
                        (it as? ContentBlock.Text)?.text?.contains("half") == true
                    }
                }
            }
        )
    }

    @Test
    fun nestedRetryEscalatesTransportExhaustionToTurnRetry() = runTest {
        val engine = FakeHttpEngine()
        var call = 0
        engine.streamResult = { if (call++ < 2) errorResponse(503) else okResponse() }
        val emitted = mutableListOf<TurnEvent>()
        val request = loopRequest(listOf(completed()), engine = engine).copy(
            retryPolicy = RetryPolicy(maxAttempts = 1),
            options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 1))
        )
        val result = runLoop(request, emitted)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        val retries = emitted.filterIsInstance<TurnEvent.RetryScheduled>()
        assertEquals(2, retries.size)
        assertEquals("HTTP 503", retries[0].reason)
        assertTrue(retries[1].reason.contains("segment"))
        assertEquals(3, engine.streamedRequests.size)
    }

    @Test
    fun turnRetryExhaustedFailsWithRetryExhausted() = runTest {
        val engine = FakeHttpEngine().apply { streamResult = { errorResponse(503) } }
        val emitted = mutableListOf<TurnEvent>()
        val request = loopRequest(listOf(completed()), engine = engine).copy(
            retryPolicy = RetryPolicy(maxAttempts = 1),
            options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 2))
        )
        val result = runLoop(request, emitted)

        val failed = result as TurnResult.Failed
        assertEquals(LLMErrorCode.RetryExhausted, failed.error.code)
        assertEquals(5, emitted.count { it is TurnEvent.RetryScheduled })
        assertEquals(6, engine.streamedRequests.size)
    }

    @Test
    fun toolFailureDoesNotTriggerTurnRetry() = runTest {
        val registry = DefaultToolRegistry()
        val executor = RecordingToolExecutor().apply {
            outcome = ToolCallOutcome.Failure("tool exploded")
        }
        registry.register(localTool("t1"), executor)
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("c1", "t1", "{}"),
                    completed(StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.TextDelta("after"), completed())
            )
        )
        val request = loopRequest(emptyFlow()).copy(
            protocolMapper = mapper,
            toolRegistry = registry,
            options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 3))
        )
        val result = runLoop(request)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertEquals(1, executor.calls.size)
        assertEquals(2, mapper.parseStreamCalls)
    }

    @Test
    fun segmentRetryIsCancellable() = runTest {
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(ProtocolEvent.TextDelta("par")),
                listOf(ProtocolEvent.TextDelta("ok"), completed())
            )
        ).apply {
            interruptRound = 0
            interruptAfterEvents = 1
        }
        var caught: CancellationException? = null
        val job = launch {
            try {
                RealAgentLoop().run(
                    loopRequest(emptyFlow()).copy(
                        protocolMapper = mapper,
                        options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 3))
                    )
                ) { }
            } catch (e: CancellationException) {
                caught = e
            }
        }
        // WHY: advance until stream interruption suspends on segment retry backoff.
        runCurrent()
        assertTrue(caught == null)
        job.cancel()
        runCurrent()
        assertTrue(caught != null)
    }

    @Test
    fun onEventExceptionFailsWithHookFailedWithoutRetry() = runTest {
        // WHY: CallbackException wraps user onEvent failures as non-retryable HookFailed rather than Transport.
        val engine = FakeHttpEngine()
        val emitted = mutableListOf<TurnEvent>()
        val result = RealAgentLoop().run(
            loopRequest(
                listOf(ProtocolEvent.TextDelta("a"), ProtocolEvent.TextDelta("b"), completed()),
                engine = engine
            ).copy(options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 3)))
        ) { event ->
            emitted += event
            if (event is TurnEvent.TextDelta) throw CallbackException(IllegalStateException("ui boom"))
        }
        val failed = result as TurnResult.Failed
        assertEquals(LLMErrorCode.HookFailed, failed.error.code)
        assertEquals(1, engine.streamedRequests.size)
        assertTrue(emitted.none { it is TurnEvent.RetryScheduled })
    }

    @Test
    fun retryableStreamErrorRetriesSegment() = runTest {
        val engine = FakeHttpEngine()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(ProtocolEvent.Error(IllegalStateException("overloaded"), retryable = true)),
                listOf(ProtocolEvent.TextDelta("ok"), completed())
            )
        )
        val emitted = mutableListOf<TurnEvent>()
        val request = loopRequest(emptyFlow(), engine = engine).copy(
            protocolMapper = mapper,
            options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 1))
        )
        val result = runLoop(request, emitted)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertEquals(2, engine.streamedRequests.size)
        assertEquals(1, emitted.count { it is TurnEvent.RetryScheduled })
        assertTrue(
            emitted.filterIsInstance<TurnEvent.RetryScheduled>().single().reason.contains("stream")
        )
    }

    @Test
    fun nonRetryableStreamErrorFailsAsParse() = runTest {
        val mapper = FakeProtocolMapper(
            listOf(listOf(ProtocolEvent.Error(IllegalStateException("bad json"))))
        )
        val emitted = mutableListOf<TurnEvent>()
        val request = loopRequest(emptyFlow()).copy(protocolMapper = mapper)
        val result = runLoop(request, emitted)

        assertEquals(LLMErrorCode.Parse, (result as TurnResult.Failed).error.code)
        assertTrue(emitted.none { it is TurnEvent.RetryScheduled })
    }
}
