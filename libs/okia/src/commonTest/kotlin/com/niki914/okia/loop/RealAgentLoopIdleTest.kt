package com.niki914.okia.loop

import com.niki914.okia.error.RetryPolicy
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.fake.FakeHttpEngine
import com.niki914.okia.fake.FakeProtocolMapper
import com.niki914.okia.fake.RecordingToolExecutor
import com.niki914.okia.fake.localTool
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.protocol.OpenAIChatCompletionProtocol
import com.niki914.okia.protocol.ProtocolCompatMapper
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.okia.transport.SseLine
import com.niki914.okia.transport.StreamResponse
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RealAgentLoopIdleTest {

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

    private suspend fun runLoop(
        request: LoopRequest,
        emitted: MutableList<TurnEvent> = mutableListOf()
    ): TurnResult = RealAgentLoop().run(request) { emitted += it }

    @Test
    fun activeStreamWithRegularDeltasDoesNotTimeOut() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val request = loopRequest(events).copy(idleTimeoutSeconds = 1)
        val result = async { runLoop(request) }
        // WHY: SharedFlow(replay=0) requires collector subscription before emitting.
        runCurrent()

        repeat(5) {
            events.emit(ProtocolEvent.TextDelta("x"))
            runCurrent()
            advanceTimeBy(500)
            runCurrent()
        }
        events.emit(completed())
        runCurrent()

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result.await())
    }

    @Test
    fun longThinkingWithRegularDeltasDoesNotTimeOut() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val request = loopRequest(events).copy(idleTimeoutSeconds = 1)
        val result = async { runLoop(request) }
        runCurrent()

        repeat(6) {
            events.emit(ProtocolEvent.ThinkingDelta("t"))
            runCurrent()
            advanceTimeBy(500)
            runCurrent()
        }
        events.emit(completed())
        runCurrent()

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result.await())
    }

    @Test
    fun silenceBeyondThresholdCommitsPartialAndReturnsIdleTimeout() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val commits = mutableListOf<List<Message>>()
        val emitted = mutableListOf<TurnEvent>()
        val request = loopRequest(events, onCommit = { commits += it }).copy(idleTimeoutSeconds = 1)
        val result = async { runLoop(request, emitted) }
        runCurrent()

        events.emit(ProtocolEvent.TextDelta("par"))
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(TurnResult.IdleTimeout, result.await())
        assertEquals(1, commits.size)
        assertEquals("par", textOf((commits.single().single() as Message.Assistant).message))
        val idleEvent = emitted.filterIsInstance<TurnEvent.TurnIdleTimeout>().single()
        assertEquals("par", textOf(idleEvent.message))
    }

    @Test
    fun keepAliveLinesDoNotResetIdleTimer() = runTest {
        // WHY: SSE keep-alive comments emit no ProtocolEvent, so they must not reset the agent idle timer.
        val protocol = OpenAIChatCompletionProtocol()
        val mapper = ProtocolCompatMapper.from(protocol)
        val lines = flow {
            repeat(20) {
                emit(SseLine(null))
                delay(100)
            }
        }
        val engine = FakeHttpEngine().apply {
            streamResult = {
                StreamResponse.Ok(200, mapOf("Content-Type" to "text/event-stream"), lines)
            }
        }
        val request = loopRequest(emptyFlow(), engine = engine).copy(
            protocolMapper = mapper,
            idleTimeoutSeconds = 1
        )
        val result = runLoop(request)

        assertEquals(TurnResult.IdleTimeout, result)
    }

    @Test
    fun emptyLinesAlsoNotAgentActivity() = runTest {
        val protocol = OpenAIChatCompletionProtocol()
        val mapper = ProtocolCompatMapper.from(protocol)
        val lines = flow {
            repeat(20) {
                emit(SseLine(""))
                delay(100)
            }
        }
        val engine = FakeHttpEngine().apply {
            streamResult = {
                StreamResponse.Ok(200, mapOf("Content-Type" to "text/event-stream"), lines)
            }
        }
        val request = loopRequest(emptyFlow(), engine = engine).copy(
            protocolMapper = mapper,
            idleTimeoutSeconds = 1
        )
        assertEquals(TurnResult.IdleTimeout, runLoop(request))
    }

    @Test
    fun slowToolExecutionDoesNotTriggerIdle() = runTest {
        val registry = DefaultToolRegistry()
        val executor = RecordingToolExecutor().apply { executeDelayMs = 3_000 }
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
            idleTimeoutSeconds = 1
        )
        val result = runLoop(request)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
    }

    @Test
    fun nullIdleTimeoutDoesNotInterruptSilentStream() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val request = loopRequest(events)
        val result = async { runLoop(request) }
        runCurrent()

        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(result.isActive)

        events.emit(completed())
        runCurrent()
        assertEquals(TurnResult.Completed(CompletionReason.Stop), result.await())
    }

    @Test
    fun zeroIdleTimeoutDisablesDetection() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val request = loopRequest(events).copy(idleTimeoutSeconds = 0)
        val result = async { runLoop(request) }
        runCurrent()

        advanceTimeBy(5_000)
        runCurrent()
        assertTrue(result.isActive)

        events.emit(completed())
        runCurrent()
        assertEquals(TurnResult.Completed(CompletionReason.Stop), result.await())
    }

    @Test
    fun idleTimeoutIsTerminalNotRetried() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val emitted = mutableListOf<TurnEvent>()
        val request = loopRequest(events).copy(
            idleTimeoutSeconds = 1,
            options = LoopOptions(turnRetryPolicy = RetryPolicy(maxAttempts = 3))
        )
        val result = async { runLoop(request, emitted) }
        runCurrent()

        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(TurnResult.IdleTimeout, result.await())
        assertTrue(emitted.none { it is TurnEvent.RetryScheduled })
        assertEquals(1, emitted.count { it is TurnEvent.TurnIdleTimeout })
        assertTrue(emitted.none { it is TurnEvent.TurnFailed })
    }

    @Test
    fun idleTimerResetsOnEveryAgentEvent() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val request = loopRequest(events).copy(idleTimeoutSeconds = 1)
        val result = async { runLoop(request) }
        runCurrent()

        events.emit(ProtocolEvent.TextDelta("a"))
        runCurrent()
        advanceTimeBy(900)
        runCurrent()
        events.emit(ProtocolEvent.TextDelta("b"))
        runCurrent()
        advanceTimeBy(900)
        runCurrent()
        events.emit(ProtocolEvent.TextDelta("c"))
        runCurrent()
        events.emit(completed())
        runCurrent()

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result.await())
    }
}
