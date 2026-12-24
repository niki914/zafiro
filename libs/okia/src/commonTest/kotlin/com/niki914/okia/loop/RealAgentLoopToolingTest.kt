// githooks:ignore-file file-token-limit
package com.niki914.okia.loop

import com.niki914.okia.event.TurnEvent
import com.niki914.okia.fake.FakeHttpEngine
import com.niki914.okia.fake.FakeProtocolMapper
import com.niki914.okia.fake.RecordingToolExecutor
import com.niki914.okia.fake.localTool
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.hooks.InputHolder
import com.niki914.okia.hooks.ToolCallHolder
import com.niki914.okia.hooks.ToolResultHolder
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.protocol.AnthropicMessagesProtocol
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.okia.transport.HttpTimeouts
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.Test

class RealAgentLoopToolingTest {

    private fun user(text: String) = Message.User(listOf(ContentBlock.Text(text)))

    private fun loopRequest(
        events: List<ProtocolEvent>,
        toolRegistry: ToolRegistry = DefaultToolRegistry(),
        hooks: List<Hooks> = emptyList(),
        input: String = "hi",
        history: List<Message> = listOf(user("hi")),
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
        history = history,
        input = input,
        options = LoopOptions(),
        idleTimeoutSeconds = null,
        toolRegistry = toolRegistry,
        protocolMapper = FakeProtocolMapper(events),
        hooks = hooks,
        httpEngine = FakeHttpEngine(),
        retryPolicy = com.niki914.okia.error.RetryPolicy(),
        onCommit = onCommit
    )

    private suspend fun runLoop(
        request: LoopRequest,
        emitted: MutableList<TurnEvent> = mutableListOf()
    ): TurnResult = RealAgentLoop().run(request) { emitted += it }

    private fun toolTurn(events: List<ProtocolEvent>): LoopRequest = loopRequest(events)

    private fun toolResultOf(message: Message): Message.ToolResult = message as Message.ToolResult

    @Test
    fun beforeToolCallRewriteArgumentsReachesExecutor() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val hooks = listOf(object : Hooks {
            override suspend fun beforeToolCall(call: ToolCallHolder) {
                call.write("{\"q\":\"rewritten\"}", "h1")
            }
        })
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{\"q\":1}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry,
                hooks = hooks
            ).copy(protocolMapper = mapper)
        )

        assertEquals("{\"q\":\"rewritten\"}", executor.calls.single().argumentsJson)
    }

    @Test
    fun toolCallReadyWithoutDeltaCarriesFinalArgumentsToExecutor() = runTest {
        // WHY: ToolCallReady carries the authoritative arguments for response-only protocols that emit no Delta.
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{\"q\":1,\"k\":\"v\"}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper))

        assertEquals("{\"q\":1,\"k\":\"v\"}", executor.calls.single().argumentsJson)
    }

    @Test
    fun beforeToolCallWriteOutcomeBlocksExecutionAndStopsLaterHooks() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val calls = mutableListOf<String>()
        val hooks = listOf(
            object : Hooks {
                override suspend fun beforeToolCall(call: ToolCallHolder) {
                    calls += "h1"
                    call.writeOutcome(ToolCallOutcome.Intercepted("blocked", "cached", false), "h1")
                }
            },
            object : Hooks {
                override suspend fun beforeToolCall(call: ToolCallHolder) {
                    calls += "h2"
                }
            }
        )
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry,
                hooks = hooks
            ).copy(protocolMapper = mapper)
        )

        assertTrue(executor.calls.isEmpty())
        assertEquals(listOf("h1"), calls)
        val toolResult = mapper.builtHistories.last().last() as Message.ToolResult
        assertEquals(
            ToolCallOutcome.Intercepted("blocked", "cached", false),
            toolResult.outcome
        )
    }

    @Test
    fun blockedToolSkipsAfterToolCall() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        var afterCalls = 0
        val hooks = listOf(object : Hooks {
            override suspend fun beforeToolCall(call: ToolCallHolder) {
                call.writeOutcome(ToolCallOutcome.Intercepted("blocked"), "h1")
            }

            override suspend fun afterToolCall(call: ToolCallHolder, result: ToolResultHolder) {
                afterCalls++
            }
        })
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry,
                hooks = hooks
            ).copy(protocolMapper = mapper)
        )

        assertEquals(0, afterCalls)
    }

    @Test
    fun beforeToolCallExceptionBecomesFailureOutcomeAndTurnContinues() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val hooks = listOf(object : Hooks {
            override suspend fun beforeToolCall(call: ToolCallHolder) {
                throw IllegalStateException("hook bug")
            }
        })
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        val result = runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry,
                hooks = hooks
            ).copy(protocolMapper = mapper)
        )

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertTrue(executor.calls.isEmpty())
        val toolResult = mapper.builtHistories.last().last() as Message.ToolResult
        val failure = toolResult.outcome as ToolCallOutcome.Failure
        assertTrue(failure.message.contains("beforeToolCall hook failed"))
    }

    @Test
    fun afterToolCallRewriteOutcomeReachesEncode() = runTest {
        val executor =
            RecordingToolExecutor().apply { outcome = ToolCallOutcome.Success("original") }
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val hooks = listOf(object : Hooks {
            override suspend fun afterToolCall(call: ToolCallHolder, result: ToolResultHolder) {
                result.write(ToolCallOutcome.Success("replaced"), "h1")
            }
        })
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry,
                hooks = hooks
            ).copy(protocolMapper = mapper)
        )

        val toolResult = mapper.builtHistories.last().last() as Message.ToolResult
        assertEquals(ToolCallOutcome.Success("replaced"), toolResult.outcome)
    }

    @Test
    fun afterToolCallExceptionBecomesFailureOutcome() = runTest {
        val executor = RecordingToolExecutor().apply { outcome = ToolCallOutcome.Success("ok") }
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val hooks = listOf(object : Hooks {
            override suspend fun afterToolCall(call: ToolCallHolder, result: ToolResultHolder) {
                throw IllegalStateException("after bug")
            }
        })
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        val result = runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry,
                hooks = hooks
            ).copy(protocolMapper = mapper)
        )

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        val toolResult = mapper.builtHistories.last().last() as Message.ToolResult
        assertTrue((toolResult.outcome as ToolCallOutcome.Failure).message.contains("afterToolCall hook failed"))
    }

    private suspend fun runWithOutcome(outcome: ToolCallOutcome): List<TurnEvent> {
        val executor = RecordingToolExecutor().apply { this.outcome = outcome }
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )
        val emitted = mutableListOf<TurnEvent>()
        runLoop(
            loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper),
            emitted
        )
        return emitted
    }

    @Test
    fun successMapsToToolSucceeded() = runTest {
        val emitted = runWithOutcome(ToolCallOutcome.Success("x"))
        assertEquals(1, emitted.filterIsInstance<TurnEvent.ToolSucceeded>().size)
        assertTrue(emitted.none { it is TurnEvent.ToolFailed })
    }

    @Test
    fun failureMapsToToolFailed() = runTest {
        val emitted = runWithOutcome(ToolCallOutcome.Failure("nope"))
        assertEquals(1, emitted.filterIsInstance<TurnEvent.ToolFailed>().size)
        assertTrue(emitted.none { it is TurnEvent.ToolSucceeded })
    }

    @Test
    fun interceptedIsErrorFalseMapsToSucceeded() = runTest {
        val emitted = runWithOutcome(ToolCallOutcome.Intercepted("cached", "data", false))
        assertEquals(1, emitted.filterIsInstance<TurnEvent.ToolSucceeded>().size)
    }

    @Test
    fun interceptedIsErrorTrueMapsToFailed() = runTest {
        val emitted = runWithOutcome(ToolCallOutcome.Intercepted("denied", null, true))
        assertEquals(1, emitted.filterIsInstance<TurnEvent.ToolFailed>().size)
    }

    @Test
    fun interruptedAndUnknownMapToFailed() = runTest {
        val interrupted = runWithOutcome(ToolCallOutcome.Interrupted("partial"))
        assertEquals(1, interrupted.filterIsInstance<TurnEvent.ToolFailed>().size)
        val unknown = runWithOutcome(ToolCallOutcome.Unknown("state unknown"))
        assertEquals(1, unknown.filterIsInstance<TurnEvent.ToolFailed>().size)
    }

    @Test
    fun toolEventsCarryFullOutcome() = runTest {
        val emitted = runWithOutcome(ToolCallOutcome.Failure("nope", "detail"))
        val failed = emitted.filterIsInstance<TurnEvent.ToolFailed>().single()
        assertEquals("nope", (failed.outcome as ToolCallOutcome.Failure).message)
        assertEquals("detail", (failed.outcome as ToolCallOutcome.Failure).content)
    }

    @Test
    fun thinkingBlocksEmitStartedDeltaEndedAndMixedContent() = runTest {
        val commits = mutableListOf<List<Message>>()
        val emitted = mutableListOf<TurnEvent>()
        val mapper = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ThinkingDelta("re"),
                ProtocolEvent.ThinkingDelta("ason"),
                ProtocolEvent.TextDelta("ans"),
                ProtocolEvent.TextDelta("wer"),
                ProtocolEvent.Completed(stopReason = StopReason.Stop)
            )
        )

        runLoop(loopRequest(emptyList()) { commits += it }.copy(protocolMapper = mapper), emitted)

        val types = emitted.map { it::class.simpleName!!.removePrefix("TurnEvent\$") }
        assertEquals(
            listOf(
                "TurnStarted", "ThinkingStarted", "ThinkingDelta",
                "ThinkingEnded", "TextStarted", "TextDelta", "TextEnded", "TurnCompleted"
            ),
            types
        )
        val assistant = (commits.single().single() as Message.Assistant).message
        assertEquals(
            listOf(ContentBlock.Thinking("reason"), ContentBlock.Text("answer")),
            assistant.content
        )
        val ended = emitted.filterIsInstance<TurnEvent.ThinkingEnded>().single()
        assertEquals("reason", ended.content)
    }

    @Test
    fun alternatingThinkingTextBlocksFlushWithoutResidue() = runTest {
        // WHY: flushing a block must reset its buffer as well as its started flag so alternating blocks do not leak prior content.
        val commits = mutableListOf<List<Message>>()
        val emitted = mutableListOf<TurnEvent>()
        val mapper = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ThinkingDelta("think-1"),
                ProtocolEvent.TextDelta("answer-1"),
                ProtocolEvent.ThinkingDelta("think-2"),
                ProtocolEvent.TextDelta("answer-2"),
                ProtocolEvent.Completed(stopReason = StopReason.Stop)
            )
        )

        runLoop(loopRequest(emptyList()) { commits += it }.copy(protocolMapper = mapper), emitted)

        val assistant = (commits.single().single() as Message.Assistant).message
        assertEquals(
            listOf(
                ContentBlock.Thinking("think-1"),
                ContentBlock.Text("answer-1"),
                ContentBlock.Thinking("think-2"),
                ContentBlock.Text("answer-2")
            ),
            assistant.content
        )
        assertEquals(
            listOf("think-1", "think-2"),
            emitted.filterIsInstance<TurnEvent.ThinkingEnded>().map { it.content }
        )
        assertEquals(
            listOf("answer-1", "answer-2"),
            emitted.filterIsInstance<TurnEvent.TextEnded>().map { it.content }
        )
    }

    @Test
    fun interleavedToolCallKeepsProviderBlockOrder() = runTest {
        // WHY: ToolCallReady flushes active thinking/text before appending so provider block order and event indices stay intact.
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val commits = mutableListOf<List<Message>>()
        val emitted = mutableListOf<TurnEvent>()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ThinkingDelta("think-a"),
                    ProtocolEvent.ToolCallStarted("call1", "tool"),
                    ProtocolEvent.ToolCallDelta("call1", "tool", """{"q":1}"""),
                    ProtocolEvent.ToolCallReady("call1", "tool", """{"q":1}"""),
                    ProtocolEvent.ThinkingDelta("think-b"),
                    ProtocolEvent.TextDelta("answer"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(
                    ProtocolEvent.TextDelta("done"),
                    ProtocolEvent.Completed(stopReason = StopReason.Stop)
                )
            )
        )

        runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry
            ) { commits += it }.copy(protocolMapper = mapper),
            emitted
        )

        val assistant1 = commits[0].single() as Message.Assistant
        assertEquals(
            listOf(
                ContentBlock.Thinking("think-a"),
                ContentBlock.ToolCall("call1", "tool", """{"q":1}"""),
                ContentBlock.Thinking("think-b"),
                ContentBlock.Text("answer")
            ),
            assistant1.message.content
        )
        val ready = emitted.filterIsInstance<TurnEvent.ToolCallReady>().single()
        assertEquals(1, ready.index)
        assertEquals(
            listOf("think-a", "think-b"),
            emitted.filterIsInstance<TurnEvent.ThinkingEnded>().map { it.content }
        )
        val thinkingEndedIndex =
            emitted.indexOfFirst { it is TurnEvent.ThinkingEnded && it.content == "think-a" }
        val toolCallReadyIndex = emitted.indexOfFirst { it is TurnEvent.ToolCallReady }
        assertTrue(thinkingEndedIndex < toolCallReadyIndex)
    }

    @Test
    fun thinkingSignatureRecordedOnFinalMessage() = runTest {
        val commits = mutableListOf<List<Message>>()
        val mapper = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ThinkingDelta("reason"),
                ProtocolEvent.ThinkingSignature("sig-123"),
                ProtocolEvent.Completed(stopReason = StopReason.Stop)
            )
        )

        runLoop(loopRequest(emptyList()) { commits += it }.copy(protocolMapper = mapper))

        val assistant = (commits.single().single() as Message.Assistant).message
        assertEquals("sig-123", assistant.reasoningSignature)
    }

    @Test
    fun thinkingSignatureCarriedOnThinkingBlock() = runTest {
        // WHY: Anthropic replay requires block-level Thinking.signature; message-level reasoningSignature alone downgrades thinking to text.
        val commits = mutableListOf<List<Message>>()
        val mapper = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ThinkingDelta("reason"),
                ProtocolEvent.ThinkingSignature("sig-123"),
                ProtocolEvent.Completed(stopReason = StopReason.Stop)
            )
        )

        runLoop(loopRequest(emptyList()) { commits += it }.copy(protocolMapper = mapper))

        val assistant = (commits.single().single() as Message.Assistant).message
        val thinking = assistant.content.single() as ContentBlock.Thinking
        assertEquals("sig-123", thinking.signature)
    }

    @Test
    fun anthropicReplayPreservesThinkingBlockWithSignature() = runTest {
        val commits = mutableListOf<List<Message>>()
        val mapper = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ThinkingDelta("reason"),
                ProtocolEvent.ThinkingSignature("sig-123"),
                ProtocolEvent.Completed(stopReason = StopReason.Stop)
            )
        )
        runLoop(loopRequest(emptyList()) { commits += it }.copy(protocolMapper = mapper))
        val assistantMessage = (commits.single().single() as Message.Assistant).message

        val request = runBlocking {
            AnthropicMessagesProtocol().buildRequest(
                RequestSnapshot(
                    endpoint = "https://api.anthropic.com/v1/messages",
                    apiKey = "sk-test",
                    model = "claude-sonnet-4",
                    systemPrompt = null,
                    temperature = 0.7f,
                    maxTokens = 100,
                    headers = emptyMap(),
                    timeouts = HttpTimeouts(1_000, 1_000, 1_000),
                    tools = emptyList()
                ),
                listOf(Message.Assistant(assistantMessage))
            )
        }
        val content = Json.parseToJsonElement(request.body!!).jsonObject["messages"]!!.jsonArray[0]
            .jsonObject["content"]!!.jsonArray
        val thinkingBlock = content.firstOrNull {
            it.jsonObject["type"]?.jsonPrimitive?.contentOrNull == "thinking"
        }
        assertNotNull(thinkingBlock, "thinking 块应保留（当前被转成 text 块）")
        assertEquals("sig-123", thinkingBlock!!.jsonObject["signature"]!!.jsonPrimitive.content)
        assertEquals("reason", thinkingBlock.jsonObject["thinking"]!!.jsonPrimitive.content)
    }

    @Test
    fun opaquePayloadAttachedToThinkingBlock() = runTest {
        // WHY: loop attaches protocol-opaque reasoning payloads to Thinking blocks without interpreting them.
        val commits = mutableListOf<List<Message>>()
        val mapper = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ThinkingOpaquePayload("openai-responses:reasoning:v1:{\"items\":[{}]}"),
                ProtocolEvent.ThinkingDelta("reason"),
                ProtocolEvent.Completed(stopReason = StopReason.Stop)
            )
        )

        runLoop(loopRequest(emptyList()) { commits += it }.copy(protocolMapper = mapper))

        val assistant = (commits.single().single() as Message.Assistant).message
        val thinking = assistant.content.single() as ContentBlock.Thinking
        assertEquals("reason", thinking.text)
        assertEquals("openai-responses:reasoning:v1:{\"items\":[{}]}", thinking.opaquePayload)
    }

    @Test
    fun opaquePayloadOnlyStillCommitsThinkingBlock() = runTest {
        // WHY: payload-only reasoning responses emit no ThinkingDelta yet still require a Thinking block.
        val commits = mutableListOf<List<Message>>()
        val mapper = FakeProtocolMapper(
            listOf(
                ProtocolEvent.ThinkingOpaquePayload("openai-responses:reasoning:v1:{\"items\":[{}]}"),
                ProtocolEvent.Completed(stopReason = StopReason.Stop)
            )
        )

        runLoop(loopRequest(emptyList()) { commits += it }.copy(protocolMapper = mapper))

        val assistant = (commits.single().single() as Message.Assistant).message
        val thinking = assistant.content.single() as ContentBlock.Thinking
        assertEquals("", thinking.text)
        assertEquals("openai-responses:reasoning:v1:{\"items\":[{}]}", thinking.opaquePayload)
    }

    @Test
    fun textAndToolCallMixedMessageCommittedWhole() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val commits = mutableListOf<List<Message>>()
        val emitted = mutableListOf<TurnEvent>()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.TextDelta("let me"),
                    ProtocolEvent.ToolCallStarted("call1", "tool"),
                    ProtocolEvent.ToolCallDelta("call1", "tool", "{}"),
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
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

        val assistant = (commits[0].single() as Message.Assistant).message
        assertEquals(
            listOf(ContentBlock.Text("let me"), ContentBlock.ToolCall("call1", "tool", "{}")),
            assistant.content
        )
        assertEquals(1, executor.calls.size)
    }

    @Test
    fun toolCallNotInPartialUntilReady() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val emitted = mutableListOf<TurnEvent>()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallStarted("call1", "tool"),
                    ProtocolEvent.ToolCallDelta("call1", "tool", "{}"),
                    ProtocolEvent.ToolCallReady("call1", "tool", "{}"),
                    ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(
            loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper),
            emitted
        )

        val started = emitted.filterIsInstance<TurnEvent.ToolCallStarted>().single()
        assertTrue(started.partial.content.none { it is ContentBlock.ToolCall })
        val delta = emitted.filterIsInstance<TurnEvent.ToolCallDelta>().single()
        assertTrue(delta.partial.content.none { it is ContentBlock.ToolCall })
        val ready = emitted.filterIsInstance<TurnEvent.ToolCallReady>().single()
        assertTrue(ready.partial.content.any { it is ContentBlock.ToolCall })
    }

    @Test
    fun inputRewriteAppliesOnlyFirstRequest() = runTest {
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
        val hooks = listOf(object : Hooks {
            override suspend fun beforeInput(input: InputHolder) {
                input.write("rewritten", "h1")
            }
        })

        runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry,
                hooks = hooks
            ).copy(protocolMapper = mapper)
        )

        val firstUser = mapper.builtHistories[0].last() as Message.User
        assertEquals("rewritten", ((firstUser.content.single() as ContentBlock.Text).text))
        assertFalse(mapper.builtHistories[1].last() is Message.User)
    }

    @Test
    fun truncatedLengthTurnFailsToolCallsWithoutExecuting() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val committed = mutableListOf<List<Message>>()
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{\"q\":1"),
                    ProtocolEvent.Completed(stopReason = StopReason.Length)
                )
            )
        )
        val emitted = mutableListOf<TurnEvent>()

        val result = runLoop(
            loopRequest(
                emptyList(),
                toolRegistry = registry,
                onCommit = { committed += it }
            ).copy(protocolMapper = mapper),
            emitted
        )

        assertEquals(TurnResult.Completed(CompletionReason.Length), result)
        assertTrue(executor.calls.isEmpty(), "truncated tool call must not run")
        // WHY: truncated Length turns must not execute partial tool calls yet must emit Failure ToolResults to close the turn.
        val toolResults = committed.flatten().filterIsInstance<Message.ToolResult>()
        assertEquals(listOf("call1"), toolResults.map { it.callId })
        val outcome = toolResults.single().outcome
        assertTrue(outcome is ToolCallOutcome.Failure)
        assertTrue((outcome as ToolCallOutcome.Failure).message.contains("output limit"))
        assertEquals(1, emitted.count { it is TurnEvent.ToolFailed })
    }

    @Test
    fun stopReasonStopWithToolCallsStillExecutesThem() = runTest {
        val executor = RecordingToolExecutor()
        val registry = DefaultToolRegistry().apply { register(localTool("tool"), executor) }
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("call1", "tool", "{\"q\":1}"),
                    ProtocolEvent.Completed(stopReason = StopReason.Stop)
                ),
                listOf(ProtocolEvent.Completed(stopReason = StopReason.Stop))
            )
        )

        runLoop(loopRequest(emptyList(), toolRegistry = registry).copy(protocolMapper = mapper))

        // WHY: non-truncated Stop with pending tool calls still executes them so no unclosed call remains.
        assertEquals("{\"q\":1}", executor.calls.single().argumentsJson)
    }
}
