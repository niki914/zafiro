// WHY: 保护：CodeMode 开关分流（含已缓存 MCP 与内联 CustomPy）、TurnPrefixComposer 命名空间签名去重与 PromptComposer 静态分段契约。
package com.niki914.zafiro.chat

import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolExecutor
import com.niki914.okia.tooling.ToolExposure
import com.niki914.okia.tooling.ToolKind
import com.niki914.zafiro.chat.agentic.PromptComposer
import com.niki914.zafiro.chat.agentic.PromptComposerInput
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodeModeExposureTest {

    @BeforeTest
    fun setUp() {
        installSilentLoggerForTest()
    }

    @Test
    fun synchronizer_toggleOnOffOn_updatesLocalMcpAndInlinePyExposure() {
        var currentTools: ResolvedTools? = null
        val synchronizer = ToolRegistrySynchronizer { currentTools }

        val codemode = LocalTool.Builtin(CODEMODE_TOOL_NAME, "cm", StubTool(CODEMODE_TOOL_NAME))
        val shell = LocalTool.Builtin("shell", "sh", StubTool("shell"))
        val notify = LocalTool.Builtin("notify", "nf", StubTool("notify"))
        val py = LocalTool.Py("my_py", "py", "print(1)", null)

        val mcpExecutor = object : ToolExecutor {
            override suspend fun execute(call: ToolCallContext) = ToolCallOutcome.Success("ok")
            override fun onInterrupt(call: ToolCallContext) = ToolCallOutcome.Interrupted("stopped")
        }
        synchronizer.toolRegistry.register(
            ToolDescriptor(
                name = "search",
                description = "mcp search",
                kind = ToolKind.Mcp("docs"),
                wireName = "mcp__docs__search",
                exposure = ToolExposure.Direct,
            ),
            mcpExecutor,
        )

        currentTools = ResolvedTools(
            builtinTools = listOf(codemode, shell, notify),
            customPyTools = listOf(py),
        )
        synchronizer.syncLocalTools(currentTools!!)
        synchronizer.syncMcpToolExposure(ToolExposure.Collapsed)

        assertEquals(ToolExposure.ModelOnly, synchronizer.toolRegistry.find(CODEMODE_TOOL_NAME)?.descriptor?.exposure)
        assertEquals(ToolExposure.Direct, synchronizer.toolRegistry.find("shell")?.descriptor?.exposure)
        assertEquals(ToolExposure.Collapsed, synchronizer.toolRegistry.find("notify")?.descriptor?.exposure)
        assertEquals(ToolExposure.Collapsed, synchronizer.toolRegistry.find("my_py")?.descriptor?.exposure)
        assertEquals(ToolExposure.Collapsed, synchronizer.toolRegistry.find("mcp__docs__search")?.descriptor?.exposure)

        currentTools = ResolvedTools(
            builtinTools = listOf(shell, notify),
            customPyTools = listOf(py),
        )
        synchronizer.syncLocalTools(currentTools!!)
        synchronizer.syncMcpToolExposure(ToolExposure.Direct)

        assertNull(synchronizer.toolRegistry.find(CODEMODE_TOOL_NAME))
        assertEquals(ToolExposure.Direct, synchronizer.toolRegistry.find("notify")?.descriptor?.exposure)
        assertEquals(ToolExposure.Direct, synchronizer.toolRegistry.find("my_py")?.descriptor?.exposure)
        assertEquals(ToolExposure.Direct, synchronizer.toolRegistry.find("mcp__docs__search")?.descriptor?.exposure)

        currentTools = ResolvedTools(builtinTools = listOf(codemode, shell))
        synchronizer.syncLocalTools(currentTools!!)
        synchronizer.registerCustomPyToolNow(py)
        assertEquals(ToolExposure.Collapsed, synchronizer.toolRegistry.find("my_py")?.descriptor?.exposure)
    }

    @Test
    fun turnPrefixComposer_deduplicatesAndReemitsOnChangeOrReset() {
        val composer = TurnPrefixComposer()
        val toolsV1 = ResolvedTools(
            mcpServers = listOf(
                McpServerDefinition.Http("docs", "http://localhost/mcp", enabled = true),
            ),
        )
        val first = composer.codemodeNamespaceNotice(codeModeEnabled = true, tools = toolsV1)
        assertNotNull(first)
        assertTrue(first.contains("mcp__docs"))

        assertNull(composer.codemodeNamespaceNotice(codeModeEnabled = true, tools = toolsV1))

        val toolsV2 = ResolvedTools(
            mcpServers = listOf(
                McpServerDefinition.Http("docs", "http://localhost/mcp", enabled = true),
                McpServerDefinition.Http("git", "http://localhost/git", enabled = true),
            ),
        )
        val second = composer.codemodeNamespaceNotice(codeModeEnabled = true, tools = toolsV2)
        assertNotNull(second)
        assertTrue(second.contains("mcp__git"))

        composer.reset()
        assertNotNull(composer.codemodeNamespaceNotice(codeModeEnabled = true, tools = toolsV2))
    }

    @Test
    fun promptComposer_omitsCustomPyWhenCodeModeEnabled() {
        val tools = ResolvedTools(
            builtinTools = listOf(
                LocalTool.Builtin(CODEMODE_TOOL_NAME, "cm", StubTool(CODEMODE_TOOL_NAME)),
                LocalTool.Builtin("shell", "sh", StubTool("shell")),
                LocalTool.Builtin("notify", "nf", StubTool("notify")),
            ),
            customPyTools = listOf(
                LocalTool.Py("secret_py", "desc", "print(1)", null),
            ),
        )
        val result = PromptComposer().compose(PromptComposerInput(additionalInstructions = "sys", tools = tools))
        assertTrue(result.finalSystemPrompt.contains("## CodeMode"))
        assertFalse(result.finalSystemPrompt.contains("<custom_py_tools>"))
        assertFalse(result.finalSystemPrompt.contains("secret_py"))
    }

    private class StubTool(override val name: String) : BuiltinTool() {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult =
            BuiltinToolResult.success("ok")
    }
}
