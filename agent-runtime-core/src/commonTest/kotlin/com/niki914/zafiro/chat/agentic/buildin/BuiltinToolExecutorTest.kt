// WHY: 保护：BuiltinToolExecutor 的工具查找、缺失报错、RawJson 直通、非取消异常包装与 CancellationException 透传契约。
package com.niki914.zafiro.chat

import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolExecutor
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.chat.agentic.buildin.RawJsonBuiltinTool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class BuiltinToolExecutorTest {

    @Test
    fun execute_invokesBuiltinWithArgumentsJson() = runTest {
        val tool = RecordingBuiltinTool("fake_tool")
        val executor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(tool)))

        val resultJson = executor.execute(
            name = "fake_tool",
            argumentsJson = """{"name":"battery_status"}""",
        )

        assertEquals("fake_tool", tool.lastRequest?.name)
        assertEquals("""{"name":"battery_status"}""", tool.lastRequest?.argumentsJson)
        val json = Json.parseToJsonElement(resultJson).jsonObject
        assertEquals("OK", json["code"]!!.jsonPrimitive.content)
    }

    @Test
    fun execute_returnsLocalToolNotExecutableWhenBuiltinMissing() = runTest {
        val executor = BuiltinToolExecutor(BuiltinToolRegistry(emptyList()))

        val resultJson = executor.execute("missing", "{}")

        val json = Json.parseToJsonElement(resultJson).jsonObject
        assertEquals("LOCAL_TOOL_NOT_EXECUTABLE", json["code"]!!.jsonPrimitive.content)
        assertEquals(
            "Check builtin_tool_flags or py_meta_tools configuration.",
            json["hint"]!!.jsonPrimitive.content,
        )
    }

    @Test
    fun execute_wrapsNonCancellationExceptionAsUnknownError() = runTest {
        val executor = BuiltinToolExecutor(
            BuiltinToolRegistry(
                listOf(
                    ThrowingBuiltinTool(
                        "broken",
                        IllegalStateException("boom")
                    )
                )
            )
        )

        val resultJson = executor.execute("broken", "{}")

        val json = Json.parseToJsonElement(resultJson).jsonObject
        assertEquals("UNKNOWN_ERROR", json["code"]!!.jsonPrimitive.content)
        assertEquals("boom", json["message"]!!.jsonPrimitive.content)
    }

    @Test
    fun execute_returnsRawJsonForRawJsonBuiltin() = runTest {
        val executor = BuiltinToolExecutor(
            BuiltinToolRegistry(listOf(RawJsonBuiltin("raw_json_tool")))
        )

        val resultJson = executor.execute("raw_json_tool", """{"command":"pwd"}""")

        val json = Json.parseToJsonElement(resultJson).jsonObject
        assertEquals("0", json["exit_code"]!!.jsonPrimitive.content)
        assertEquals("/", json["stdout"]!!.jsonPrimitive.content)
    }

    @Test
    fun execute_rethrowsCancellationException() = runTest {
        val executor = BuiltinToolExecutor(
            BuiltinToolRegistry(
                listOf(
                    ThrowingBuiltinTool(
                        "cancel",
                        CancellationException("cancel")
                    )
                )
            )
        )

        assertFailsWith<CancellationException> {
            executor.execute("cancel", "{}")
        }
    }

    private class RecordingBuiltinTool(
        override val name: String,
    ) : BuiltinTool() {
        var lastRequest: BuiltinToolRequest? = null

        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult {
            lastRequest = request
            return BuiltinToolResult.success(message = "ok")
        }
    }

    private class ThrowingBuiltinTool(
        override val name: String,
        private val throwable: Throwable,
    ) : BuiltinTool() {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult {
            throw throwable
        }
    }

    private class RawJsonBuiltin(
        override val name: String,
    ) : BuiltinTool(), RawJsonBuiltinTool {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult {
            error("should not call invoke() for RawJsonBuiltinTool")
        }

        override suspend fun invokeRawJson(request: BuiltinToolRequest): String {
            return """{"exit_code":0,"stdout":"/"}"""
        }
    }
}
