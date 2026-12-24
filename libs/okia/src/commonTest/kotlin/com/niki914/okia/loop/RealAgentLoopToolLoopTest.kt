package com.niki914.okia.loop

import com.niki914.okia.error.LLMErrorCode
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.fake.FakeHttpEngine
import com.niki914.okia.fake.FakeProtocolMapper
import com.niki914.okia.fake.RecordingToolExecutor
import com.niki914.okia.fake.localTool
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.hooks.SegmentBoundaryHolder
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.okia.transport.HttpTimeouts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RealAgentLoopToolLoopTest {

    private fun user(text: String) = Message.User(listOf(ContentBlock.Text(text)))

    private fun toolCall(id: String = "call1", name: String = "tool", args: String = "{}") =
        ContentBlock.ToolCall(id, name, args)

    private fun assistant(
        text: String? = null,
        vararg calls: ContentBlock.ToolCall
    ): Message.Assistant =
        Message.Assistant(
            AssistantMessage(
                content = buildList {
                    text?.let { add(ContentBlock.Text(it)) }
                    addAll(calls)
                },
                stopReason = if (calls.isNotEmpty()) StopReason.ToolUse else StopReason.Stop
            )
        )

    private fun protocolEvent(vararg events: ProtocolEvent): List<ProtocolEvent> = events.toList()

    private fun loopRequest(
        events: List<ProtocolEvent>,
        toolRegistry: ToolRegistry = DefaultToolRegistry(),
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
        toolRegistry = toolRegistry,
        protocolMapper = FakeProtocolMapper(events),
        hooks = emptyList(),
        httpEngine = FakeHttpEngine(),
        retryPolicy = com.niki914.okia.error.RetryPolicy(),
        onCommit = onCommit
    )

    private fun loopRequest(
        events: Flow<ProtocolEvent>,
        toolRegistry: ToolRegistry = DefaultToolRegistry(),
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
        toolRegistry = toolRegistry,
        protocolMapper = FakeProtocolMapper(events),
        hooks = emptyList(),
        httpEngine = FakeHttpEngine(),
        retryPolicy = com.niki914.okia.error.RetryPolicy(),
        onCommit = onCommit
    )

    private suspend fun runLoop(
        request: LoopRequest,
        emitted: MutableList<TurnEvent> = mutableListOf()
    ): TurnResult = RealAgentLoop().run(request) { emitted += it }

    private fun eventTypes(emitted: List<TurnEvent>): List<String> =
        emitted.map { it::class.simpleName!!.removePrefix("TurnEvent\$") }

    private fun toolResultOf(message: Message): Message.ToolResult = message as Message.ToolResult

    @Test
    fun toolUseExecutesThenNextRoundTextCompletesTurn() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val commits = mutableListOf<List<Message>>()
        val emitted = mutableListOf<TurnEvent>()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallStarted("call1", "tool"),
                    ProtocolEvent.ToolCallDelta("call1", "tool", "{\"q\":1}"),
                    ProtocolEvent.ToolCallReady("call1", "tool", "{\"q\":1}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(
                    ProtocolEvent.TextDelta("answer"),
                    ProtocolEvent.Completed(stopReason = StopReason.Stop)
                )
            )
        )

        val result = runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry
            ) { commits += it }.copy(protocolMapper = mapper),
            emitted
        )

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertEquals(1, executor.calls.size)
        assertEquals("{\"q\":1}", executor.calls.single().argumentsJson)
        assertEquals(3, commits.size)
        val assistant1 = commits[0].single() as Message.Assistant
        assertEquals(StopReason.ToolUse, assistant1.message.stopReason)
        assertEquals(
            listOf("tool"),
            assistant1.message.content.filterIsInstance<ContentBlock.ToolCall>().map { it.name })
        val toolResult = toolResultOf(commits[1].single())
        assertEquals("call1", toolResult.callId)
        assertEquals(ToolCallOutcome.Success("ok"), toolResult.outcome)
        val assistant2 = commits[2].single() as Message.Assistant
        assertEquals("answer", (assistant2.message.content.single() as ContentBlock.Text).text)
    }

    @Test
    fun secondRoundHistoryIncludesToolResult() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(
                    ProtocolEvent.TextDelta("answer"),
                    ProtocolEvent.Completed(stopReason = StopReason.Stop)
                )
            )
        )

        runLoop(loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper))

        val second = mapper.builtHistories[1]
        assertEquals(3, second.size)
        assertTrue(second[1] is Message.Assistant)
        assertTrue(second[2] is Message.ToolResult)
    }

    @Test
    fun toolCallEventStreamSequence() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val emitted = mutableListOf<TurnEvent>()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallStarted("call1", "tool"),
                    ProtocolEvent.ToolCallDelta("call1", "tool", "{\"q\":1}"),
                    ProtocolEvent.ToolCallReady("call1", "tool", "{\"q\":1}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(
            loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper),
            emitted
        )

        assertEquals(
            listOf(
                "TurnStarted", "ToolCallStarted", "ToolCallDelta", "ToolCallReady",
                "ToolRunning", "ToolSucceeded", "TurnCompleted"
            ),
            eventTypes(emitted)
        )
        val ready = emitted.filterIsInstance<TurnEvent.ToolCallReady>().single()
        assertEquals("{\"q\":1}", ready.toolCall.argumentsJson)
        val succeeded = emitted.filterIsInstance<TurnEvent.ToolSucceeded>().single()
        assertEquals(ToolCallOutcome.Success("ok"), succeeded.outcome)
    }

    @Test
    fun multipleToolCallsCommitInOrder() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val commits = mutableListOf<List<Message>>()
        val emitted = mutableListOf<TurnEvent>()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallStarted("call1", "tool"),
                    ProtocolEvent.ToolCallDelta("call1", "tool", "{\"i\":1}"),
                    ProtocolEvent.ToolCallReady("call1", "tool", "{\"i\":1}"),
                    ProtocolEvent.ToolCallStarted("call2", "tool"),
                    ProtocolEvent.ToolCallDelta("call2", "tool", "{\"i\":2}"),
                    ProtocolEvent.ToolCallReady("call2", "tool", "{\"i\":2}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry
            ) { commits += it }.copy(protocolMapper = mapper),
            emitted
        )

        assertEquals(2, executor.calls.size)
        assertEquals("{\"i\":1}", executor.calls[0].argumentsJson)
        assertEquals("{\"i\":2}", executor.calls[1].argumentsJson)
        val toolResults = commits[1].map { toolResultOf(it) }
        assertEquals(listOf("call1", "call2"), toolResults.map { it.callId })
        val running = emitted.filterIsInstance<TurnEvent.ToolRunning>()
        val succeeded = emitted.filterIsInstance<TurnEvent.ToolSucceeded>()
        assertEquals(2, running.size)
        assertEquals(2, succeeded.size)
        val order = eventTypes(emitted)
        assertTrue(order.indexOf("ToolRunning") < order.indexOf("ToolSucceeded"))
    }

    @Test
    fun toolLoopMultipleRounds() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("c1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(
                    ProtocolEvent.ToolCallReady("c2", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(
                    ProtocolEvent.TextDelta("done"),
                    ProtocolEvent.Completed(stopReason = StopReason.Stop)
                )
            )
        )

        val result =
            runLoop(loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper))

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertEquals(2, executor.calls.size)
        assertEquals(3, mapper.builtHistories.size)
    }

    @Test
    fun toolThenLengthCompletesWithLength() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Length))
            )
        )

        val result =
            runLoop(loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper))

        assertEquals(TurnResult.Completed(CompletionReason.Length), result)
    }

    @Test
    fun unknownToolFeedsBackFailureAndContinues() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("known"), executor) }
        val emitted = mutableListOf<TurnEvent>()
        val commits = mutableListOf<List<Message>>()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "missing", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(
                    ProtocolEvent.Completed(stopReason = StopReason.Stop)
                )
            )
        )

        val result = runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry
            ) { commits += it }.copy(protocolMapper = mapper),
            emitted
        )

        assertTrue(result is TurnResult.Completed)
        assertTrue(executor.calls.isEmpty())
        assertTrue(emitted.none { it is TurnEvent.TurnFailed })

        emitted.filterIsInstance<TurnEvent.ToolFailed>().single().outcome as ToolCallOutcome.Failure

        assertEquals(3, commits.size)
        val assistant1 = commits[0].single() as Message.Assistant
        assertEquals(
            listOf("missing"),
            assistant1.message.content.filterIsInstance<ContentBlock.ToolCall>().map { it.name }
        )
        val toolResult = toolResultOf(commits[1].single())
        assertEquals("call1", toolResult.callId)
        assertEquals("missing", toolResult.toolName)

        val secondRoundHistory = mapper.builtHistories[1]
        assertEquals("missing", (secondRoundHistory.last() as Message.ToolResult).toolName)
    }

    @Test
    fun toolUseWithoutToolCallBlockFallsBackToStop() = runTest {
        // WHY: StopReason.ToolUse with no ToolCall blocks must fall back to Stop to avoid an infinite loop.
        val mapper = FakeProtocolMapper(
            listOf(ProtocolEvent.Completed(stopReason = StopReason.ToolUse))
        )
        val result = runLoop(loopRequest(emptyList()).copy(protocolMapper = mapper))
        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
    }

    @Test
    fun executorExceptionFailsTurnWithToolExecutionFailed() = runTest {
        val executor =
            RecordingToolExecutor().apply { executeError = RuntimeException("executor bug") }
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val mapper = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
            )
        )

        val result =
            runLoop(loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper))

        val failed = result as TurnResult.Failed
        assertEquals(LLMErrorCode.ToolExecutionFailed, failed.error.code)
        assertTrue(failed.error.message.contains("tool"))
        assertTrue(failed.error.message.contains("execution failed"))
        assertEquals(1, executor.calls.size)
    }

    @Test
    fun streamErrorInSecondRoundFailsTurn() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val commits = mutableListOf<List<Message>>()
        val engine = FakeHttpEngine()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                emptyList()
            )
        )

        val result = runLoop(
            loopRequest(emptyList(), toolRegistry = registry) { commits += it }
                .copy(protocolMapper = mapper, httpEngine = engine),
            mutableListOf()
        )
        val failed = result as TurnResult.Failed
        assertEquals(LLMErrorCode.Parse, failed.error.code)
        assertEquals(2, commits.size)
    }

    @Test
    fun toolExecutionRunsConcurrently() = runTest {
        val executor1 = RecordingToolExecutor().apply { executeDelayMs = 100 }
        val executor2 = RecordingToolExecutor().apply { executeDelayMs = 100 }
        val registry = DefaultToolRegistry().apply {
            register(localTool("t1"), executor1)
            register(localTool("t2"), executor2)
        }
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("c1", "t1", "{}"),
                    ProtocolEvent.ToolCallReady("c2", "t2", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper))

        assertEquals(1, executor1.calls.size)
        assertEquals(1, executor2.calls.size)
        // WHY: virtual time stays <= 100ms only when both 100ms tool calls run concurrently.
        assertTrue(currentTime <= 100L)
    }

    @Test
    fun cancellationDuringToolExecutionPropagates() = runTest {
        val executor = RecordingToolExecutor().apply { executeDelayMs = 10_000 }
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val events = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
            )
        )
        var caught: CancellationException? = null
        val job = launch {
            try {
                RealAgentLoop().run(
                    loopRequest(emptyList(), toolRegistry = registry).copy(
                        protocolMapper = events
                    )
                ) {}
            } catch (e: CancellationException) {
                caught = e
            }
        }
        runCurrent()
        // WHY: wait until tool execution actually starts before cancelling.
        while (executor.calls.isEmpty()) runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(caught != null)
    }

    // WHY: 保护：beforeNextSegment 追加的插话必须先经 onCommit 落盘并进入下一段请求历史，否则搭便车消息会丢失或延迟一轮。
    @Test
    fun beforeNextSegmentAppendCommitsAndReachesNextSegment() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val commits = mutableListOf<List<Message>>()
        var boundaryHistorySize = -1
        val hooks = listOf(object : Hooks {
            override suspend fun beforeNextSegment(boundary: SegmentBoundaryHolder) {
                boundaryHistorySize = boundary.history.size
                boundary.append(listOf(user("steer now")))
            }
        })
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(
                    ProtocolEvent.TextDelta("adjusted"),
                    ProtocolEvent.Completed(stopReason = StopReason.Stop)
                )
            )
        )

        val result = runLoop(
            loopRequest(emptyList(), toolRegistry = registry) { commits += it }
                .copy(protocolMapper = mapper, hooks = hooks)
        )

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertEquals(3, boundaryHistorySize)
        assertTrue(commits.any { it == listOf(user("steer now")) })
        assertEquals(user("steer now"), mapper.builtHistories[1][3])
    }
}
