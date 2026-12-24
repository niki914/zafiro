// WHY: 保护：LlmStreamEventMapper 跨工具轮思考块单调编号与 TurnCompleted/TurnFailed/TurnIdleTimeout/TurnAborted 终态映射契约。
package com.niki914.zafiro.chat.agentic.stream

import com.niki914.okia.error.LLMError
import com.niki914.okia.event.StopCause
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.StopReason
import com.niki914.zafiro.chat.LlmErrorCode
import com.niki914.zafiro.chat.LlmStreamEvent
import com.niki914.zafiro.chat.installSilentLoggerForTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import com.niki914.okia.error.LLMErrorCode as OkiaLLMErrorCode

class LlmStreamEventMapperTerminalTest {

    @BeforeTest
    fun setUpLogger() {
        installSilentLoggerForTest()
    }

    private fun thinkingPartial(text: String) =
        AssistantMessage(content = listOf(ContentBlock.Thinking(text)))

    @Test
    fun `New round reusing same index gets a distinct id without merge across tool rounds`() {
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        val first = LlmStreamEventMapper.map(
            TurnEvent.ThinkingStarted(0, thinkingPartial("first block")),
            0L,
        )
        LlmStreamEventMapper.map(
            TurnEvent.ThinkingEnded(0, "first block", thinkingPartial("first block")),
            0L,
        )
        // WHY: StreamState resets block index to 0 after a tool round, so Mapper assigns a fresh monotonic id.
        val second = LlmStreamEventMapper.map(
            TurnEvent.ThinkingStarted(0, thinkingPartial("second block")),
            0L,
        )
        assertEquals(LlmStreamEvent.ThinkingStarted(0, "first block"), first)
        assertEquals(LlmStreamEvent.ThinkingStarted(1, "second block"), second)
    }

    @Test
    fun `Second thinking block in same partial emits only its own segment text`() {
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        val firstPartial = AssistantMessage(content = listOf(ContentBlock.Thinking("first")))
        LlmStreamEventMapper.map(TurnEvent.ThinkingStarted(0, firstPartial), 0L)
        LlmStreamEventMapper.map(TurnEvent.ThinkingEnded(0, "first", firstPartial), 0L)

        val secondPartial = AssistantMessage(
            content = listOf(
                ContentBlock.Thinking("first"),
                ContentBlock.Text("mid"),
                ContentBlock.Thinking("second"),
            )
        )
        val started = LlmStreamEventMapper.map(TurnEvent.ThinkingStarted(2, secondPartial), 0L)
        val delta = LlmStreamEventMapper.map(
            TurnEvent.ThinkingDelta(
                2,
                "!",
                secondPartial.copy(content = secondPartial.content.dropLast(1) + ContentBlock.Thinking("second!")),
            ),
            0L,
        )
        assertEquals(LlmStreamEvent.ThinkingStarted(1, "second"), started)
        assertEquals(LlmStreamEvent.ThinkingStarted(1, "second!"), delta)
    }

    @Test
    fun `Thinking with blank text produces no event`() {
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        assertNull(
            LlmStreamEventMapper.map(
                TurnEvent.ThinkingStarted(0, thinkingPartial("")),
                0L,
            )
        )
        assertNull(
            LlmStreamEventMapper.map(
                TurnEvent.ThinkingDelta(0, "", thinkingPartial("  ")),
                0L,
            )
        )
        assertNull(
            LlmStreamEventMapper.map(
                TurnEvent.ThinkingEnded(0, "", thinkingPartial("")),
                0L,
            )
        )
    }

    @Test
    fun `TurnAborted with active thinking maps to ThinkingEnded because interrupted counts as done`() {
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        LlmStreamEventMapper.map(
            TurnEvent.ThinkingStarted(3, thinkingPartial("half thought")),
            0L,
        )
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnAborted(AssistantMessage(emptyList()), StopCause.UserStop),
            0L,
        )
        assertEquals(LlmStreamEvent.ThinkingEnded(0, "half thought"), result)
    }

    @Test
    fun `TurnAborted without active thinking stays null`() {
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnAborted(AssistantMessage(emptyList()), StopCause.UserStop),
            0L,
        )
        assertNull(result)
    }

    @Test
    fun `TurnCompleted maps to Completed terminal marker`() {
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnCompleted(AssistantMessage(content = listOf(ContentBlock.Text("answer")))),
            0L,
        )
        assertEquals(LlmStreamEvent.Completed, result)
    }

    @Test
    fun `TurnCompleted with Length maps to OutputTruncated error`() {
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnCompleted(
                AssistantMessage(
                    content = listOf(ContentBlock.Text("cut off mid-sen")),
                    stopReason = StopReason.Length,
                )
            ),
            0L,
        )
        val mapped = result as LlmStreamEvent.Error
        assertNull(mapped.message)
        assertEquals(LlmErrorCode.OutputTruncated, mapped.code)
    }

    @Test
    fun `TurnFailed maps to Error with mapped code`() {
        val error = LLMError(OkiaLLMErrorCode.Transport, "boom")
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnFailed(AssistantMessage(emptyList()), error),
            0L,
        )
        val mapped = result as LlmStreamEvent.Error
        assertEquals("boom", mapped.message)
        assertEquals(LlmErrorCode.Transport, mapped.code)
    }

    @Test
    fun `TurnFailed maps Auth to LlmErrorCode Auth`() {
        val error = LLMError(OkiaLLMErrorCode.Auth, "invalid key")
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnFailed(AssistantMessage(emptyList()), error),
            0L,
        )
        assertEquals(LlmErrorCode.Auth, (result as LlmStreamEvent.Error).code)
    }

    @Test
    fun `TurnFailed maps ContextOverflow to Parse`() {
        val error = LLMError(OkiaLLMErrorCode.ContextOverflow, "context too long")
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnFailed(AssistantMessage(emptyList()), error),
            0L,
        )
        assertEquals(LlmErrorCode.Parse, (result as LlmStreamEvent.Error).code)
    }

    @Test
    fun `TurnFailed with blank message yields null message`() {
        // WHY: fallback copy belongs to the UI/Service layer; Mapper emits null for blank error messages.
        val error = LLMError(OkiaLLMErrorCode.Auth, " ")
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnFailed(AssistantMessage(emptyList()), error),
            0L,
        )
        assertNull((result as LlmStreamEvent.Error).message)
    }

    @Test
    fun `TurnFailed with blank message and statusCode carries HTTP status message`() {
        val error = LLMError(OkiaLLMErrorCode.Parse, " ", statusCode = 404)
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnFailed(AssistantMessage(emptyList()), error),
            0L,
        )
        assertEquals("HTTP 404", (result as LlmStreamEvent.Error).message)
    }

    @Test
    fun `TurnIdleTimeout maps to Error with null message and IdleTimeout code`() {
        val result = LlmStreamEventMapper.map(
            TurnEvent.TurnIdleTimeout(AssistantMessage(emptyList())),
            0L,
        )
        val mapped = result as LlmStreamEvent.Error
        assertNull(mapped.message)
        assertEquals(LlmErrorCode.IdleTimeout, mapped.code)
    }

    @Test
    fun `TurnAborted does not produce an error event`() {
        // WHY: LlmStreamEventMapper is a stateful singleton, so TurnStarted resets state between tests.
        LlmStreamEventMapper.map(TurnEvent.TurnStarted("q"), 0L)
        assertNull(
            LlmStreamEventMapper.map(
                TurnEvent.TurnAborted(AssistantMessage(emptyList()), StopCause.UserStop),
                0L,
            )
        )
    }
}
