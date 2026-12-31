package com.niki914.zafiro.chat

import com.niki914.zafiro.chat.agentic.stream.ToolEventFormatter
import com.niki914.zafiro.chat.agentic.stream.ToolRenderMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class ToolEventFormatterTest {

    @Test
    fun format_onlyFormatsToolEventsAndHonorsRenderMode() {
        val running = LlmStreamEvent.ToolRunning(
            ToolCallStatus(
                callId = "call-1",
                name = "search",
                label = "Search",
                kind = ToolCallKind.Local
            )
        )

        val append = ToolEventFormatter.format(running, ToolRenderMode.AppendOnly)
        val replace = ToolEventFormatter.format(running, ToolRenderMode.ReplaceStatus)

        assertEquals("Calling tool: Search", append?.text)
        assertFalse(append?.replacePreviousStatus ?: true)
        assertEquals("Calling tool: Search", replace?.text)
        assertTrue(replace?.replacePreviousStatus ?: false)
        assertNull(
            ToolEventFormatter.format(
                LlmStreamEvent.Completed,
                ToolRenderMode.AppendOnly
            )
        )
    }
}
