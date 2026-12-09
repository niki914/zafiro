package com.niki914.zafiro.api.telemetry

import org.junit.Assert.assertEquals
import org.junit.Test

class MetricsSanitizeLabelTest {
    @Test
    fun `preserves model identifier symbols and page CamelCase`() {
        assertEquals(
            "anthropic/claude-3.7-sonnet:thinking@2025",
            sanitizeLabel("  anthropic/claude-3.7-sonnet:thinking@2025  "),
        )
        assertEquals("Settings_Mcp", sanitizeLabel("Settings_Mcp"))
    }

    @Test
    fun `strips disallowed characters, collapses whitespace to underscore, and truncates at 80`() {
        assertEquals("my_model", sanitizeLabel("my model!?#"))
        assertEquals("unknown", sanitizeLabel("   !!!   "))
        assertEquals(80, sanitizeLabel("a".repeat(120)).length)
    }
}
