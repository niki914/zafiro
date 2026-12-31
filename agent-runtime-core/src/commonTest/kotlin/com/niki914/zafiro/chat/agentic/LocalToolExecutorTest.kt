// WHY: 保护：LocalToolExecutor 对内置工具、自定义 Python 工具、结构化/文本结果解码与未支持平台能力兜底的契约。
package com.niki914.zafiro.chat

import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolKind
import com.niki914.zafiro.chat.agentic.LocalToolExecutor
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolExecutor
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.chat.agentic.buildin.RawJsonBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.settings.RuntimeEnvironment
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalToolExecutorTest {
    @BeforeTest
    fun setUp() {
        installSilentLoggerForTest()
        installRuntimeSettingsGatewayForTest()
    }

    @AfterTest
    fun tearDown() {
        RuntimeEnvironment.clearForTest()
        ServiceRegistry.clearForTest()
    }

    private fun descriptor(name: String) =
        ToolDescriptor(name, "desc ${name}", null, ToolKind.Local)

    private fun builtinResolved(vararg tools: BuiltinTool): ResolvedTools =
        ResolvedTools(builtinTools = tools.map { LocalTool.Builtin(it.name, it.name, it) })

    private fun pyResolved(tools: List<LocalTool.Py>): ResolvedTools =
        ResolvedTools(customPyTools = tools)

    @Test
    fun execute_builtinSuccess_mapsToSuccessOutcome() = runTest {
        val tool = OkBuiltinTool("alpha")
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(tool))),
            currentTools = { builtinResolved(tool) },
        )

        val outcome = executor.execute(call("alpha", "{}"))

        assertTrue(outcome is ToolCallOutcome.Success)
        assertEquals(tool.resultJson(), outcome.contentOrNull())
    }

    @Test
    fun execute_builtinFailure_mapsToFailureWithMessageAndContent() = runTest {
        val tool = FailingBuiltinTool("alpha", "boom")
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(tool))),
            currentTools = { builtinResolved(tool) },
        )

        val outcome = executor.execute(call("alpha", "{}"))

        assertTrue(outcome is ToolCallOutcome.Failure)
        assertEquals("boom", outcome.message)
        assertEquals(tool.resultJson(), outcome.content)
    }

    @Test
    fun execute_pySuccess_mapsToSuccessOutcome() = runTest {
        val py = LocalTool.Py("py_a", "desc", "print('hi')", null)
        val executor = LocalToolExecutor(
            customPyToolRunner = { _, _ -> """{"ok":true,"stdout":"hi"}""" },
            currentTools = { pyResolved(listOf(py)) },
        )

        val outcome = executor.execute(call("py_a", "{}"))

        assertTrue(outcome is ToolCallOutcome.Success)
    }

    @Test
    fun execute_pyFailure_mapsToFailure() = runTest {
        val py = LocalTool.Py("py_b", "desc", "raise RuntimeError()", null)
        val executor = LocalToolExecutor(
            customPyToolRunner = { _, _ ->
                BuiltinToolResult.failure(code = "DENIED", message = "denied").toJsonString()
            },
            currentTools = { pyResolved(listOf(py)) },
        )

        val outcome = executor.execute(call("py_b", "{}"))

        assertTrue(outcome is ToolCallOutcome.Failure)
        assertEquals("denied", outcome.message)
    }

    @Test
    fun execute_pyWithoutPlatformHook_returnsUnsupportedCapabilityFailure() = runTest {
        val py = LocalTool.Py("py_unsupported", "desc", "print('x')", null)
        val executor = LocalToolExecutor(
            currentTools = { pyResolved(listOf(py)) },
        )

        val outcome = executor.execute(call("py_unsupported", "{}"))

        assertTrue(outcome is ToolCallOutcome.Failure)
        assertEquals(true, outcome.content?.contains("UNSUPPORTED_CAPABILITY"))
    }

    @Test
    fun execute_unknownName_mapsToFailureStructuredError() = runTest {
        val executor = LocalToolExecutor(currentTools = { ResolvedTools() })

        val outcome = executor.execute(call("missing", "{}"))

        assertTrue(outcome is ToolCallOutcome.Failure)
        assertEquals(true, outcome.content?.contains("LOCAL_TOOL_NOT_EXECUTABLE"))
    }

    @Test
    fun execute_hermesStructuredError_mapsToFailure() = runTest {
        val tool = RawJsonTool(
            "terminal",
            """{"stdout":"","stderr":"","exit_code":127,"error":{"code":"CMD_NOT_FOUND","message":"command not found: nope"}}""",
        )
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(tool))),
            currentTools = { builtinResolved(tool) },
        )

        val outcome = executor.execute(call("terminal", "{}"))

        assertTrue(outcome is ToolCallOutcome.Failure)
        assertEquals("command not found: nope", outcome.message)
        assertEquals(tool.raw, outcome.content)
    }

    @Test
    fun execute_hermesNonZeroExitCode_mapsToFailure() = runTest {
        val tool = RawJsonTool(
            "terminal",
            """{"stdout":"","stderr":"sh: nope: not found","exit_code":127}""",
        )
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(tool))),
            currentTools = { builtinResolved(tool) },
        )

        val outcome = executor.execute(call("terminal", "{}"))

        assertTrue(outcome is ToolCallOutcome.Failure)
        assertEquals("sh: nope: not found", outcome.message)
    }

    @Test
    fun execute_hermesSuccessJson_mapsToSuccess() = runTest {
        val tool = RawJsonTool(
            "terminal",
            """{"stdout":"hi","stderr":"","exit_code":0}""",
        )
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(tool))),
            currentTools = { builtinResolved(tool) },
        )

        val outcome = executor.execute(call("terminal", "{}"))

        assertTrue(outcome is ToolCallOutcome.Success)
    }

    @Test
    fun execute_textProtocolSuccess_mapsToSuccessOutcome() = runTest {
        val tool = TextProtocolBuiltinTool("texty", successPayload = "payload-ok")
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(tool))),
            currentTools = { builtinResolved(tool) },
        )

        val outcome = executor.execute(call("texty", "{}"))

        assertTrue(outcome is ToolCallOutcome.Success)
        assertEquals(tool.rawResult(), outcome.contentOrNull())
    }

    @Test
    fun execute_textProtocolFailure_mapsToFailureOutcome() = runTest {
        val tool = TextProtocolBuiltinTool(
            "texty_bad",
            failure = TextToolResult.failure("E1", "bad"),
        )
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(tool))),
            currentTools = { builtinResolved(tool) },
        )

        val outcome = executor.execute(call("texty_bad", "{}"))

        assertTrue(outcome is ToolCallOutcome.Failure)
        assertEquals("bad", outcome.message)
    }

    @Test
    fun onInterrupt_returnsInterrupted() {
        val executor = LocalToolExecutor(currentTools = { ResolvedTools() })

        assertEquals(
            ToolCallOutcome.Interrupted(content = "Tool execution was interrupted by user."),
            executor.onInterrupt(call("a", "{}")),
        )
    }

    @Test
    fun custom_py_toolsWrite_successAndEnabled_registersInlineAndInvokesCallback() = runTest {
        val writeResult = BuiltinToolResult.success(
            message = "ok",
            data = buildJsonObject {
                put("name", JsonPrimitive("py_my_tool"))
                put("description", JsonPrimitive("d"))
                put("schema_json", JsonPrimitive("{\"type\":\"object\"}"))
                put("enabled", JsonPrimitive(true))
            },
        )
        val manageTool = StaticBuiltinTool("py_meta_tools", writeResult)
        var written: LocalTool.Py? = null
        val inline = mutableMapOf<String, LocalTool.Py>()
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(manageTool))),
            currentTools = { builtinResolved(manageTool) },
            inlineCustomPyTools = inline,
            onCustomPyToolWritten = { written = it },
        )
        val args = """{"action":"write","name":"py_my_tool","code":"def main():\n    pass"}"""

        executor.execute(call("py_meta_tools", args))

        assertTrue(inline.containsKey("py_my_tool"))
        assertEquals("py_my_tool", written?.name)
        assertEquals("{\"type\":\"object\"}", written?.inputSchemaJson)
    }

    @Test
    fun custom_py_toolsWrite_enabledFalse_doesNotRegister() = runTest {
        val writeResult = BuiltinToolResult.success(
            message = "ok",
            data = buildJsonObject {
                put("name", JsonPrimitive("py_off_tool"))
                put("enabled", JsonPrimitive(false))
            },
        )
        val manageTool = StaticBuiltinTool("py_meta_tools", writeResult)
        var written: LocalTool.Py? = null
        val inline = mutableMapOf<String, LocalTool.Py>()
        val executor = LocalToolExecutor(
            builtinToolExecutor = BuiltinToolExecutor(BuiltinToolRegistry(listOf(manageTool))),
            currentTools = { builtinResolved(manageTool) },
            inlineCustomPyTools = inline,
            onCustomPyToolWritten = { written = it },
        )
        val args =
            """{"action":"write","name":"py_off_tool","code":"def main():\n    pass","enabled":false}"""

        executor.execute(call("py_meta_tools", args))

        assertNull(inline["py_off_tool"])
        assertNull(written)
    }

    @Test
    fun custom_py_toolsWrite_inlineTool_executesViaInlineFallback() = runTest {
        val inline = mutableMapOf<String, LocalTool.Py>()
        val executor = LocalToolExecutor(
            customPyToolRunner = { _, _ -> """{"ok":true,"stdout":"ran"}""" },
            currentTools = { ResolvedTools() },
            inlineCustomPyTools = inline,
            onCustomPyToolWritten = {},
        )
        inline["py_my_tool"] = LocalTool.Py("py_my_tool", "d", "print('ran')", null)

        val outcome = executor.execute(call("py_my_tool", "{}"))

        assertTrue(outcome is ToolCallOutcome.Success)
    }

    private class StaticBuiltinTool(
        override val name: String,
        private val result: BuiltinToolResult,
    ) : BuiltinTool() {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult = result
    }

    private fun call(name: String, args: String): ToolCallContext =
        ToolCallContext("id-$name", name, descriptor(name), args)

    private fun ToolCallOutcome.contentOrNull(): String? = when (this) {
        is ToolCallOutcome.Success -> content
        is ToolCallOutcome.Failure -> content
        is ToolCallOutcome.Intercepted -> content
        is ToolCallOutcome.Interrupted -> content
        is ToolCallOutcome.Unknown -> content
    }

    private class OkBuiltinTool(
        override val name: String,
    ) : BuiltinTool() {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult =
            BuiltinToolResult.success(message = "ok")

        fun resultJson(): String = BuiltinToolResult.success(message = "ok").toJsonString()
    }

    private class FailingBuiltinTool(
        override val name: String,
        private val message: String,
    ) : BuiltinTool() {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult =
            BuiltinToolResult.failure(code = "E", message = message)

        fun resultJson(): String =
            BuiltinToolResult.failure(code = "E", message = message).toJsonString()
    }

    private class RawJsonTool(
        override val name: String,
        val raw: String,
    ) : BuiltinTool(), RawJsonBuiltinTool {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult =
            BuiltinToolResult.failure(code = "RAW_OUTPUT_TOOL", message = "raw")

        override suspend fun invokeRawJson(request: BuiltinToolRequest): String = raw
    }

    private class TextProtocolBuiltinTool(
        override val name: String,
        private val successPayload: String? = null,
        private val failure: TextToolResult? = null,
    ) : BuiltinTool(), RawJsonBuiltinTool {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult =
            BuiltinToolResult.failure(code = "RAW_OUTPUT_TOOL", message = "raw")

        override suspend fun invokeRawJson(request: BuiltinToolRequest): String =
            successPayload?.let { TextToolResultCodec.encode(TextToolResult.success(it)) }
                ?: TextToolResultCodec.encode(
                    TextToolResult.failure(failure!!.code!!, failure.message!!)
                )

        fun rawResult(): String =
            TextToolResultCodec.encode(TextToolResult.success(successPayload!!))
    }
}
