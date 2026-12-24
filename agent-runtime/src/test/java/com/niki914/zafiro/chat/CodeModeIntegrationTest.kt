// WHY: 保护：CodeMode Android 沙箱桥接策略（AgentTenantContext 透传、图片拒绝、maxOutputTokens 截断落盘与 TextToolResult 拆包）。
package com.niki914.zafiro.chat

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
import com.niki914.okia.tooling.ToolKind
import com.niki914.zafiro.chat.agentic.AgentTenantContext
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.codemode.CodeModeResultFormatter
import com.niki914.zafiro.chat.agentic.codemode.CodeModeToolCatalogAdapter
import com.niki914.zafiro.chat.util.SilentLoggerRule
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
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
