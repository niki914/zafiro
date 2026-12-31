package com.niki914.zafiro.chat.agentic.buildin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TextResultBuiltinToolTest {

    @Test
    fun invokeTextReturnsSuccess_invokeRawReturnsEncodedToolResultString() = runTest {
        val tool = object : TextResultBuiltinTool() {
            override val name: String = "test_tool"
            override suspend fun invokeText(request: BuiltinToolRequest): TextToolResult =
                TextToolResult.success("test payload")
        }

        val result = tool.invokeRaw(BuiltinToolRequest("test_tool", "{}"))

        assertTrue(result.startsWith("#!tool-result"))
        assertTrue(result.contains("#!status: success"))
        assertTrue(result.contains("test payload"))
    }

    @Test
    fun invokeTextThrowsRuntimeException_invokeRawReturnsUnknownErrorFailure() = runTest {
        val tool = object : TextResultBuiltinTool() {
            override val name: String = "test_tool"
            override suspend fun invokeText(request: BuiltinToolRequest): TextToolResult =
                throw RuntimeException("something went wrong")
        }

        val result = tool.invokeRaw(BuiltinToolRequest("test_tool", "{}"))

        assertTrue(result.startsWith("#!tool-result"))
        assertTrue(result.contains("#!status: failure"))
        assertTrue(result.contains("#!code: UNKNOWN_ERROR"))
        assertTrue(result.contains("something went wrong"))
    }

    @Test
    fun invokeTextThrowsCancellationException_invokeRawRethrows() = runTest {
        val tool = object : TextResultBuiltinTool() {
            override val name: String = "test_tool"
            override suspend fun invokeText(request: BuiltinToolRequest): TextToolResult =
                throw CancellationException("cancelled")
        }

        assertFailsWith<CancellationException> {
            tool.invokeRaw(BuiltinToolRequest("test_tool", "{}"))
        }
    }
}
