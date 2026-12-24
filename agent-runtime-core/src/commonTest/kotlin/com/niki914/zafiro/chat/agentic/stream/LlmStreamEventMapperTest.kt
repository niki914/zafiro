package com.niki914.zafiro.chat.agentic.stream

import com.niki914.zafiro.chat.installSilentLoggerForTest

import com.niki914.okia.error.LLMError
import com.niki914.okia.event.StopCause
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.zafiro.chat.LlmErrorCode
import com.niki914.zafiro.chat.LlmStreamEvent
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.BeforeTest
import kotlin.test.Test
import com.niki914.okia.error.LLMErrorCode as OkiaLLMErrorCode
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class LlmStreamEventMapperTest {
    @BeforeTest
    fun setUpLogger() {
        installSilentLoggerForTest()
    }

    @Test
    fun `TurnStarted maps to RoundStarted`() {
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnStarted("hello"),
            startedAtMs = 0L,
        )
        assertEquals(LlmStreamEvent.RoundStarted, result)
    }

    @Test
    fun `TextDelta maps with delta and cumulative fullText from partial`() {
        LlmStreamEventMapper.map(
            TurnEvent.TextStarted(0, AssistantMessage(content = listOf(ContentBlock.Text("he")))),
            startedAtMs = 0L,
        )
        val partial = AssistantMessage(content = listOf(ContentBlock.Text("helo")))
        val startedAtMs = Clock.System.now().toEpochMilliseconds() - 500L
        val result = LlmStreamEventMapper.map(
            TurnEvent.TextDelta(index = 0, delta = "lo", partial = partial),
            startedAtMs = startedAtMs,
        )
        val delta = result as LlmStreamEvent.TextDelta
        assertEquals("lo", delta.delta)
        assertEquals("helo", delta.fullText)
        // WHY: wall-clock timing has ms jitter around 500ms (~8 chars/s), so assert a tolerance range.
        assertTrue(delta.charsPerSecond!! in 7.9f..8.1f)
    }

    @Test
    fun `TextStarted maps to full delta and following deltas are incremental`() {
        // WHY: OKIA delivers the first text chunk in TextStarted without a delta field, so Mapper emits full partial as delta.
        val started = LlmStreamEventMapper.map(
            TurnEvent.TextStarted(0, AssistantMessage(listOf(ContentBlock.Text("你好")))),
            0L,
        ) as LlmStreamEvent.TextDelta
        assertEquals("你好", started.delta)
        assertEquals("你好", started.fullText)

        val next = LlmStreamEventMapper.map(
            TurnEvent.TextDelta(
                0,
                "！有什么",
                AssistantMessage(listOf(ContentBlock.Text("你好！有什么")))
            ),
            0L,
        ) as LlmStreamEvent.TextDelta
        assertEquals("！有什么", next.delta)
        assertEquals("你好！有什么", next.fullText)

        val accumulated = started.delta + next.delta
        assertEquals(next.fullText, accumulated)
    }

    @Test
    fun `TextStarted marks segment start for downstream pacer reset`() {
        val result = LlmStreamEventMapper.map(
            TurnEvent.TextStarted(0, AssistantMessage(listOf(ContentBlock.Text("hi")))),
            0L,
        ) as LlmStreamEvent.TextDelta
        assertTrue(result.isSegmentStart)

        val next = LlmStreamEventMapper.map(
            TurnEvent.TextDelta(0, "!", AssistantMessage(listOf(ContentBlock.Text("hi!")))),
            0L,
        ) as LlmStreamEvent.TextDelta
        assertFalse(next.isSegmentStart)
    }

    @Test
    fun `TextEnded resets accumulation for next block`() {
        LlmStreamEventMapper.map(
            TurnEvent.TextStarted(0, AssistantMessage(listOf(ContentBlock.Text("first")))),
            0L,
        )
        assertNull(
            LlmStreamEventMapper.map(
                TurnEvent.TextEnded(
                    0,
                    "first",
                    AssistantMessage(emptyList())
                ), 0L
            )
        )

        val next = LlmStreamEventMapper.map(
            TurnEvent.TextStarted(0, AssistantMessage(listOf(ContentBlock.Text("second")))),
            0L,
        ) as LlmStreamEvent.TextDelta
        assertEquals("second", next.delta)
    }

    @Test
    fun `TurnCompleted resets accumulation across turns`() {
        LlmStreamEventMapper.map(
            TurnEvent.TextStarted(0, AssistantMessage(listOf(ContentBlock.Text("answer1")))),
            0L,
        )
        LlmStreamEventMapper.map(
            TurnEvent.TurnCompleted(AssistantMessage(listOf(ContentBlock.Text("answer1")))),
            0L,
        )

        val next = LlmStreamEventMapper.map(
            TurnEvent.TextStarted(0, AssistantMessage(listOf(ContentBlock.Text("answer2")))),
            0L,
        ) as LlmStreamEvent.TextDelta
        assertEquals("answer2", next.delta)
        assertEquals("answer2", next.fullText)
    }

    @Test
    fun `ToolRunning maps with tool call identity`() {
        val call = ContentBlock.ToolCall(id = "c1", name = "search", argumentsJson = "{}")
        val result = LlmStreamEventMapper.map(
            TurnEvent.ToolRunning(0, call, AssistantMessage(emptyList())),
            0L,
        )
        val running = result as LlmStreamEvent.ToolRunning
        assertEquals("c1", running.call.callId)
        assertEquals("search", running.call.name)
    }

    @Test
    fun `ToolSucceeded outcome Success maps to ToolSucceeded`() {
        val call = ContentBlock.ToolCall(id = "c1", name = "search", argumentsJson = "{}")
        val result = LlmStreamEventMapper.map(
            TurnEvent.ToolSucceeded(
                0,
                call,
                ToolCallOutcome.Success("payload"),
                AssistantMessage(emptyList())
            ),
            0L,
        )
        val succeeded = result as LlmStreamEvent.ToolSucceeded
        assertEquals("payload", succeeded.outputText)
    }

    @Test
    fun `ToolSucceeded outcome Intercepted without error maps to ToolSucceeded`() {
        val call = ContentBlock.ToolCall(id = "c1", name = "search", argumentsJson = "{}")
        val result = LlmStreamEventMapper.map(
            TurnEvent.ToolSucceeded(
                0,
                call,
                ToolCallOutcome.Intercepted("cached", "payload"),
                AssistantMessage(emptyList())
            ),
            0L,
        )
        assertEquals(LlmStreamEvent.ToolSucceeded::class, result!!::class)
    }

    @Test
    fun `ToolSucceeded outcome Intercepted with error maps to ToolFailed`() {
        val call = ContentBlock.ToolCall(id = "c1", name = "search", argumentsJson = "{}")
        val result = LlmStreamEventMapper.map(
            TurnEvent.ToolSucceeded(
                0,
                call,
                ToolCallOutcome.Intercepted("denied", isError = true),
                AssistantMessage(emptyList())
            ),
            0L,
        )
        val failed = result as LlmStreamEvent.ToolFailed
        assertEquals("denied", failed.message)
    }

    @Test
    fun `ToolSucceeded outcome Failure maps to ToolFailed`() {
        val call = ContentBlock.ToolCall(id = "c1", name = "search", argumentsJson = "{}")
        val result = LlmStreamEventMapper.map(
            TurnEvent.ToolSucceeded(
                0,
                call,
                ToolCallOutcome.Failure("boom", "detail"),
                AssistantMessage(emptyList())
            ),
            0L,
        )
        val failed = result as LlmStreamEvent.ToolFailed
        assertEquals("boom", failed.message)
        assertEquals("detail", failed.resultText)
    }

    @Test
    fun `ToolFailed maps message from outcome`() {
        val call = ContentBlock.ToolCall(id = "c1", name = "search", argumentsJson = "{}")
        val result = LlmStreamEventMapper.map(
            TurnEvent.ToolFailed(
                0,
                call,
                ToolCallOutcome.Failure("failed"),
                AssistantMessage(emptyList())
            ),
            0L,
        )
        assertEquals("failed", (result as LlmStreamEvent.ToolFailed).message)
    }

    @Test
    fun `ToolCallStarted maps to ToolPending and other intent events are dropped`() {
        val partial = AssistantMessage(emptyList())
        val call = ContentBlock.ToolCall("c", "t", "{}")

        val started = LlmStreamEventMapper.map(
            TurnEvent.ToolCallStarted(0, partial, callId = "c1", toolName = "terminal"),
            0L,
        )
        val pending = started as LlmStreamEvent.ToolPending
        assertEquals("c1", pending.call.callId)
        assertEquals("terminal", pending.call.name)

        val dropped = listOf(
            TurnEvent.ToolCallDelta(0, "{}", partial),
            TurnEvent.ToolCallReady(0, call, partial),
        )
        dropped.forEach {
            assertNull(LlmStreamEventMapper.map(it, 0L))
        }
    }

    @Test
    fun `RetryScheduled maps to Retrying event`() {
        val result = LlmStreamEventMapper.map(
            TurnEvent.RetryScheduled(1, 3, 100L, "rate limit"),
            0L,
        )
        val mapped = result as LlmStreamEvent.Retrying
        assertEquals(1, mapped.attempt)
        assertEquals(3, mapped.maxAttempts)
        assertEquals(100L, mapped.delayMs)
        assertEquals("rate limit", mapped.reason)
    }

    @Test
    fun `TurnFailed with RetryExhausted carries scheduled attempts`() {
        // WHY: attempts is counted from structured RetryScheduled events rather than parsed from error text.
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        LlmStreamEventMapper.map(TurnEvent.RetryScheduled(1, 3, 100L, "transport"), 0L)
        LlmStreamEventMapper.map(TurnEvent.RetryScheduled(2, 3, 100L, "transport"), 0L)
        LlmStreamEventMapper.map(TurnEvent.RetryScheduled(3, 3, 100L, "transport"), 0L)
        val error = LLMError(OkiaLLMErrorCode.RetryExhausted, "retry exhausted (Transport)")
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnFailed(AssistantMessage(emptyList()), error),
            0L,
        )
        val mapped = result as LlmStreamEvent.Error
        assertEquals(LlmErrorCode.RetryExhausted, mapped.code)
        assertEquals(3, mapped.attempts)
    }

    @Test
    fun `TurnFailed without retries has null attempts`() {
        val error = LLMError(OkiaLLMErrorCode.Transport, "connection reset")
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnFailed(AssistantMessage(emptyList()), error),
            0L,
        )
        assertNull((result as LlmStreamEvent.Error).attempts)
    }

    @Test
    fun `RetryScheduled resets text accumulation`() {
        val partial = assistantPartial("hello world")
        LlmStreamEventMapper.map(TurnEvent.TextStarted(0, partial), 0L)

        LlmStreamEventMapper.map(TurnEvent.RetryScheduled(1, 3, 100L, "x"), 0L)

        val replay = LlmStreamEventMapper.map(
            TurnEvent.TextStarted(0, assistantPartial("fresh text")),
            0L,
        ) as LlmStreamEvent.TextDelta
        assertEquals("fresh text", replay.delta)
    }

    private fun assistantPartial(text: String) =
        AssistantMessage(content = listOf(ContentBlock.Text(text)))

    private fun thinkingPartial(text: String) =
        AssistantMessage(content = listOf(ContentBlock.Thinking(text)))

    @Test
    fun `ThinkingStarted maps to ThinkingStarted with fresh id and full text`() {
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        val result = LlmStreamEventMapper.map(
            TurnEvent.ThinkingStarted(1, thinkingPartial("deep think")),
            0L,
        )
        assertEquals(LlmStreamEvent.ThinkingStarted(0, "deep think"), result)
    }

    @Test
    fun `ThinkingDelta re-emits ThinkingStarted with same id and updated full text`() {
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        LlmStreamEventMapper.map(
            TurnEvent.ThinkingStarted(1, thinkingPartial("dee")),
            0L,
        )
        val result = LlmStreamEventMapper.map(
            TurnEvent.ThinkingDelta(1, "p", thinkingPartial("deep think")),
            0L,
        )
        assertEquals(LlmStreamEvent.ThinkingStarted(0, "deep think"), result)
    }

    @Test
    fun `ThinkingEnded maps to ThinkingEnded with final content`() {
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        LlmStreamEventMapper.map(
            TurnEvent.ThinkingStarted(1, thinkingPartial("deep think")),
            0L,
        )
        val result = LlmStreamEventMapper.map(
            TurnEvent.ThinkingEnded(1, "deep think", thinkingPartial("deep think")),
            0L,
        )
        assertEquals(LlmStreamEvent.ThinkingEnded(0, "deep think"), result)
    }
}
