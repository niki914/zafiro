// WHY: 保护：CodeMode 开关分流（含已缓存 MCP 与内联 CustomPy）、TurnPrefixComposer 命名空间签名去重、PromptComposer 静态分段及沙箱桥接策略（AgentTenantContext 透传、图片拒绝、store 重置、maxOutputTokens 截断落盘）。
package com.niki914.zafiro.chat

import com.niki914.codemode.CodeModeCallStatus
import com.niki914.codemode.CodeModeError
import com.niki914.codemode.CodeModeErrorKind
import com.niki914.codemode.CodeModeOutputItem
import com.niki914.codemode.CodeModeResult
import com.niki914.codemode.CodeModeStoreWrites
import com.niki914.codemode.CodeModeToolContext
import com.niki914.codemode.CodeModeToolException
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolExecutor
import com.niki914.okia.tooling.ToolExposure
import com.niki914.okia.tooling.ToolKind
import com.niki914.zafiro.chat.agentic.AgentTenantContext
import com.niki914.zafiro.chat.agentic.PromptComposer
import com.niki914.zafiro.chat.agentic.PromptComposerInput
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.buildin.impl.CodeModeBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.NotifyBuiltin
import com.niki914.zafiro.chat.agentic.buildin.impl.ShellBuiltin
import com.niki914.zafiro.chat.agentic.codemode.CodeModeResultFormatter
import com.niki914.zafiro.chat.agentic.codemode.CodeModeToolCatalogAdapter
import com.niki914.zafiro.chat.util.SilentLoggerRule
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CodeModeIntegrationTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun synchronizer_toggleOnOffOn_updatesLocalMcpAndInlinePyExposure() {
        var currentTools: ResolvedTools? = null
        val synchronizer = ToolRegistrySynchronizer { currentTools }

        val codemode = LocalTool.Builtin("codemode", "cm", CodeModeBuiltin())
        val shell = LocalTool.Builtin("shell", "sh", ShellBuiltin())
        val notify = LocalTool.Builtin("notify", "nf", NotifyBuiltin())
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

        assertEquals(ToolExposure.ModelOnly, synchronizer.toolRegistry.find("codemode")?.descriptor?.exposure)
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

        assertNull(synchronizer.toolRegistry.find("codemode"))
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
        assertTrue(first!!.contains("mcp__docs"))

        assertNull(composer.codemodeNamespaceNotice(codeModeEnabled = true, tools = toolsV1))

        val toolsV2 = ResolvedTools(
            mcpServers = listOf(
                McpServerDefinition.Http("docs", "http://localhost/mcp", enabled = true),
                McpServerDefinition.Http("git", "http://localhost/git", enabled = true),
            ),
        )
        val second = composer.codemodeNamespaceNotice(codeModeEnabled = true, tools = toolsV2)
        assertNotNull(second)
        assertTrue(second!!.contains("mcp__git"))

        composer.reset()
        assertNotNull(composer.codemodeNamespaceNotice(codeModeEnabled = true, tools = toolsV2))
    }

    @Test
    fun promptComposer_omitsCustomPyWhenCodeModeEnabled() {
        val tools = ResolvedTools(
            builtinTools = listOf(
                LocalTool.Builtin("codemode", "cm", CodeModeBuiltin()),
                LocalTool.Builtin("shell", "sh", ShellBuiltin()),
                LocalTool.Builtin("notify", "nf", NotifyBuiltin()),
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

    @Test
    fun catalogAdapterAndBridge_propagatesTenantContext_andRejectsImages() = runTest {
        val registry = DefaultToolRegistry()
        var capturedTenantId: String? = null

        registry.register(
            ToolDescriptor(name = "echo_tenant", description = "echo", kind = ToolKind.Local),
            object : ToolExecutor {
                override suspend fun execute(call: ToolCallContext): ToolCallOutcome {
                    capturedTenantId = currentCoroutineContext()[AgentTenantContext]?.tenantId
                    return ToolCallOutcome.Success("ok")
                }

                override fun onInterrupt(call: ToolCallContext) = ToolCallOutcome.Interrupted("stopped")
            },
        )
        registry.register(
            ToolDescriptor(name = "img_tool", description = "img", kind = ToolKind.Local),
            object : ToolExecutor {
                override suspend fun execute(call: ToolCallContext): ToolCallOutcome {
                    return ToolCallOutcome.Success(
                        content = "img",
                        images = listOf(ContentBlock.Image("/tmp/a.png", "image/png")),
                    )
                }

                override fun onInterrupt(call: ToolCallContext) = ToolCallOutcome.Interrupted("stopped")
            },
        )

        val bundle = CodeModeToolCatalogAdapter.build(
            toolRegistry = registry,
            isCustomPyTool = { false },
            tenantContext = AgentTenantContext(tenantId = "tenant-42"),
        )
        val echoTool = bundle.tools.first { it.name == "echo_tenant" }
        echoTool.execute(JsonObject(emptyMap()), CodeModeToolContext("echo_tenant", 1))
        assertEquals("tenant-42", capturedTenantId)

        val imgTool = bundle.tools.first { it.name == "img_tool" }
        var threw = false
        try {
            imgTool.execute(JsonObject(emptyMap()), CodeModeToolContext("img_tool", 2))
        } catch (_: CodeModeToolException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun resultFormatter_rejectsImageItems_andTruncatesWithExport() {
        val exportDir = tempFolder.newFolder("tool_output")

        val imgResult = CodeModeResult.Success(
            value = null,
            output = listOf(CodeModeOutputItem.Image("abc", "image/png")),
            calls = emptyList(),
            storeWrites = CodeModeStoreWrites(),
        )
        val imgFormatted = CodeModeResultFormatter.format(imgResult, maxOutputTokens = null, exportDir = exportDir)
        assertEquals(TextToolResult.Status.Failure, imgFormatted.status)

        val longResult = CodeModeResult.Success(
            value = null,
            output = listOf(CodeModeOutputItem.Text("x".repeat(2000))),
            calls = emptyList(),
            storeWrites = CodeModeStoreWrites(),
        )
        val longFormatted = CodeModeResultFormatter.format(longResult, maxOutputTokens = 64, exportDir = exportDir)
        assertEquals(TextToolResult.Status.Success, longFormatted.status)
        assertTrue(longFormatted.payload.contains("[Output truncated:"))
        assertTrue(longFormatted.payload.contains("[Full output:"))
        assertEquals(1, exportDir.listFiles()?.size)
    }

    @Test
    fun resultFormatter_doesNotDuplicateErrorHeaderWhenStackContainsIt() {
        val exportDir = tempFolder.newFolder("tool_output_dup")
        val failure = CodeModeResult.Failure(
            error = CodeModeError(
                kind = CodeModeErrorKind.SCRIPT,
                message = "boom",
                name = "TypeError",
                stack = "TypeError: boom\n    at script.js:1",
            ),
            output = emptyList(),
            calls = emptyList(),
        )
        val formatted = CodeModeResultFormatter.format(failure, maxOutputTokens = null, exportDir = exportDir)
        val occurrences = formatted.message.orEmpty().split("TypeError: boom").size - 1
        assertEquals(1, occurrences)
    }

    @Test
    fun bridge_unwrapsTextToolResultEnvelope() = runTest {
        val registry = DefaultToolRegistry()
        registry.register(
            ToolDescriptor(name = "text_tool", description = "text", kind = ToolKind.Local),
            object : ToolExecutor {
                override suspend fun execute(call: ToolCallContext): ToolCallOutcome =
                    ToolCallOutcome.Success("#!tool-result\n#!status: success\n\nhello")

                override fun onInterrupt(call: ToolCallContext) = ToolCallOutcome.Interrupted("stopped")
            },
        )
        val bundle = CodeModeToolCatalogAdapter.build(
            toolRegistry = registry,
            isCustomPyTool = { false },
            tenantContext = null,
        )
        val result = bundle.tools.first { it.name == "text_tool" }
            .execute(JsonObject(emptyMap()), CodeModeToolContext("text_tool", 1))
        assertEquals(JsonPrimitive("hello"), result)
    }
}
