// WHY: 保护：CodeMode KMP 桥接与格式化契约（目录过滤 codemode/write/edit、AgentTenantContext 透传、图片拒绝、maxOutputTokens 截断与导出回调、错误头去重、TextToolResult 拆包）。
package com.niki914.zafiro.chat.agentic.codemode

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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodeModeRuntimeCoreTest {

    @Test
    fun catalogAdapterExcludesCodemodeWriteAndEdit() {
        val executor = object : ToolExecutor {
            override suspend fun execute(call: ToolCallContext): ToolCallOutcome =
                ToolCallOutcome.Success("ok")

            override fun onInterrupt(call: ToolCallContext): ToolCallOutcome =
                ToolCallOutcome.Interrupted()
        }
        val registry = DefaultToolRegistry()
        listOf("shell", "write", "edit", "codemode").forEach { name ->
            registry.register(ToolDescriptor(name, "desc", null, ToolKind.Local), executor)
        }

        val bundle = CodeModeToolCatalogAdapter.build(registry, { false }, null)

        assertEquals(listOf("shell"), bundle.tools.map { it.name })
    }

    @Test
    fun catalogAdapterAndBridgePropagatesTenantContextAndRejectsImages() = runTest {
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
    fun resultFormatterRejectsImagesAndTruncatesWithOptionalExporter() {
        val imgResult = CodeModeResult.Success(
            value = null,
            output = listOf(CodeModeOutputItem.Image("abc", "image/png")),
            calls = emptyList(),
            storeWrites = CodeModeStoreWrites(),
        )
        val imgFormatted = CodeModeResultFormatter.format(imgResult, maxOutputTokens = null)
        assertEquals(TextToolResult.Status.Failure, imgFormatted.status)

        val longResult = CodeModeResult.Success(
            value = null,
            output = listOf(CodeModeOutputItem.Text("x".repeat(2000))),
            calls = emptyList(),
            storeWrites = CodeModeStoreWrites(),
        )

        var exportedBytes = 0
        val withExport = CodeModeResultFormatter.format(
            result = longResult,
            maxOutputTokens = 64,
            outputExporter = { full ->
                exportedBytes = full.length
                "/tmp/tool_output/deadbeef.log"
            },
        )
        assertEquals(TextToolResult.Status.Success, withExport.status)
        assertTrue(withExport.payload.contains("[Output truncated:"))
        assertTrue(withExport.payload.contains("[Full output: /tmp/tool_output/deadbeef.log]"))
        assertEquals(2000, exportedBytes)

        val inMemoryOnly = CodeModeResultFormatter.format(
            result = longResult,
            maxOutputTokens = 64,
            outputExporter = null,
        )
        assertTrue(inMemoryOnly.payload.contains("[Output truncated:"))
        assertFalse(inMemoryOnly.payload.contains("[Full output:"))
    }

    @Test
    fun resultFormatterDoesNotDuplicateErrorHeaderWhenStackContainsIt() {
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
        val formatted = CodeModeResultFormatter.format(failure, maxOutputTokens = null)
        val occurrences = formatted.message.orEmpty().split("TypeError: boom").size - 1
        assertEquals(1, occurrences)
    }

    @Test
    fun bridgeUnwrapsTextToolResultEnvelope() = runTest {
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
