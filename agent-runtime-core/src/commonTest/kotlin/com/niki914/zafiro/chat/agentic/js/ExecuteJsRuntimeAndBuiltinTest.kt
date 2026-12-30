// WHY: 保护：execute_js 的 fetch 协议校验与错误处理、超时截断与部分输出、语法/运行时错误格式化、超长输出导出、执行前 preflight 拦截及 codemode 目录排除。
package com.niki914.zafiro.chat.agentic.js

import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolExecutor
import com.niki914.okia.tooling.ToolKind
import com.niki914.okia.transport.HttpResponse
import com.niki914.zafiro.chat.agentic.ExecutionPreflightEvaluator
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec
import com.niki914.zafiro.chat.agentic.buildin.impl.ExecuteJsBuiltin
import com.niki914.zafiro.chat.agentic.codemode.CodeModeOutputExporter
import com.niki914.zafiro.chat.agentic.codemode.CodeModeToolCatalogAdapter
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExecuteJsRuntimeAndBuiltinTest {

    private suspend fun invokeBuiltin(
        builtin: ExecuteJsBuiltin,
        code: String,
        timeoutMs: Long? = null,
    ): TextToolResult {
        val args = buildJsonObject {
            put("code", code)
            if (timeoutMs != null) put("timeout_ms", timeoutMs)
        }
        val raw = builtin.invokeRaw(
            BuiltinToolRequest(
                name = builtin.name,
                argumentsJson = Json.encodeToString(JsonObject.serializer(), args),
            ),
        )
        return requireNotNull(TextToolResultCodec.decode(raw)) { "Expected encoded TextToolResult: $raw" }
    }

    @Test
    fun fetchReturnsTextJsonAndNon2xxOkFalse() = runTest {
        val engine = FakeHttpEngine { req ->
            if (req.url.endsWith("/missing")) {
                HttpResponse(
                    statusCode = 404,
                    headers = mapOf("content-type" to "text/plain"),
                    body = "not found".encodeToByteArray(),
                )
            } else {
                HttpResponse(
                    statusCode = 200,
                    headers = mapOf("content-type" to "application/json"),
                    body = """{"hello":"world"}""".encodeToByteArray(),
                )
            }
        }
        val builtin = ExecuteJsBuiltin(
            paths = testSandboxPaths(),
            fileSystem = FakeJsSandboxFileSystem(),
            httpEngineProvider = { engine },
            preflight = ExecutionPreflightEvaluator(listExecutionRules = { emptyList() }),
        )

        val result = invokeBuiltin(
            builtin = builtin,
            code = """
                const okRes = await fetch("https://example.com/api", { method: "POST", body: "hi" });
                const data = await okRes.json();
                const missRes = await fetch("https://example.com/missing");
                return { ok: okRes.ok, hello: data.hello, missOk: missRes.ok, missText: await missRes.text() };
            """.trimIndent(),
        )

        assertEquals(TextToolResult.Status.Success, result.status)
        assertTrue(result.payload.contains("\"hello\":\"world\""))
        assertTrue(result.payload.contains("\"missOk\":false"))
        assertEquals(JsHttpHostBridge.DEFAULT_MAX_RESPONSE_BYTES, engine.recordedRequests.first().maxResponseBytes)
    }

    @Test
    fun fetchRejectsDisallowedSchemeAndTransportErrorMessage() = runTest {
        val engine = FakeHttpEngine {
            HttpResponse(
                statusCode = null,
                headers = emptyMap(),
                body = null,
                errorMessage = "Response body exceeds max size",
            )
        }
        val builtin = ExecuteJsBuiltin(
            paths = testSandboxPaths(),
            fileSystem = FakeJsSandboxFileSystem(),
            httpEngineProvider = { engine },
            preflight = ExecutionPreflightEvaluator(listExecutionRules = { emptyList() }),
        )

        val result = invokeBuiltin(
            builtin = builtin,
            code = """
                let schemeErr = "";
                try { await fetch("file:///etc/passwd"); } catch (e) { schemeErr = e.message; }
                let transportErr = "";
                try { await fetch("https://example.com/huge"); } catch (e) { transportErr = e.message; }
                return { schemeErr, transportErr };
            """.trimIndent(),
        )

        assertEquals(TextToolResult.Status.Success, result.status)
        assertTrue(result.payload.contains("http:// and https://"))
        assertTrue(result.payload.contains("Response body exceeds max size"))
        assertEquals(1, engine.recordedRequests.size)
    }

    @Test
    fun timeoutInterruptsScriptAndPreservesPartialConsoleOutput() = runTest {
        val builtin = ExecuteJsBuiltin(
            paths = testSandboxPaths(),
            fileSystem = FakeJsSandboxFileSystem(),
            httpEngineProvider = { FakeHttpEngine() },
            preflight = ExecutionPreflightEvaluator(listExecutionRules = { emptyList() }),
        )

        val result = invokeBuiltin(
            builtin = builtin,
            code = """
                console.log("partial-line-before-timeout");
                while (true) {}
            """.trimIndent(),
            timeoutMs = 1_000L,
        )

        assertEquals(TextToolResult.Status.Failure, result.status)
        assertEquals("TIMEOUT", result.code)
        assertTrue(result.message.orEmpty().contains("partial-line-before-timeout"))
        assertTrue(result.message.orEmpty().contains("[Execution timed out: partial output shown]"))
    }

    @Test
    fun formatsScriptErrorsAndExportsTruncatedOutput() = runTest {
        var exportedSize = 0
        val exporter: CodeModeOutputExporter = { full ->
            exportedSize = full.length
            "/sandbox/Zafiro/tool_output/deadbeef.log"
        }
        val builtin = ExecuteJsBuiltin(
            paths = testSandboxPaths(),
            fileSystem = FakeJsSandboxFileSystem(),
            httpEngineProvider = { FakeHttpEngine() },
            outputExporter = exporter,
            preflight = ExecutionPreflightEvaluator(listExecutionRules = { emptyList() }),
        )

        val errorResult = invokeBuiltin(builtin, "throw new TypeError('bad input');")
        assertEquals(TextToolResult.Status.Failure, errorResult.status)
        assertEquals("SCRIPT_ERROR", errorResult.code)
        assertTrue(errorResult.message.orEmpty().contains("TypeError: bad input"))

        val largeResult = invokeBuiltin(builtin, "return 'x'.repeat(60000);")
        assertEquals(TextToolResult.Status.Success, largeResult.status)
        assertTrue(largeResult.payload.contains("[Full output: /sandbox/Zafiro/tool_output/deadbeef.log]"))
        assertEquals(60_000, exportedSize)
    }

    @Test
    fun preflightBlockReturnsCommandBlockedWithoutRunningJs() = runTest {
        val fs = FakeJsSandboxFileSystem()
        val preflight = ExecutionPreflightEvaluator(
            listExecutionRules = {
                listOf(
                    RuntimeExecutionRule(
                        id = "rule-rm",
                        name = "Block fs.rm",
                        enabledMode = RuntimeExecutionRuleEnabledMode.ALWAYS,
                        patterns = listOf("""\bfs\.rm\b"""),
                    ),
                )
            },
        )
        val builtin = ExecuteJsBuiltin(
            paths = testSandboxPaths(),
            fileSystem = fs,
            httpEngineProvider = { FakeHttpEngine() },
            preflight = preflight,
        )

        val result = invokeBuiltin(
            builtin = builtin,
            code = """
                fs.write("should_not_exist.txt", "nope");
                fs.rm("should_not_exist.txt");
            """.trimIndent(),
        )

        assertEquals(TextToolResult.Status.Failure, result.status)
        assertEquals("COMMAND_BLOCKED", result.code)
        assertTrue(result.message.orEmpty().contains("matched_rule_id: rule-rm"))
        assertFalse(fs.exists("/sandbox/Zafiro/workspace/should_not_exist.txt"))
    }

    @Test
    fun codeModeCatalogExcludesExecuteJs() {
        val executor = object : ToolExecutor {
            override suspend fun execute(call: ToolCallContext): ToolCallOutcome =
                ToolCallOutcome.Success("ok")

            override fun onInterrupt(call: ToolCallContext): ToolCallOutcome =
                ToolCallOutcome.Interrupted()
        }
        val registry = DefaultToolRegistry()
        listOf("memory", "execute_js", "codemode").forEach { name ->
            registry.register(ToolDescriptor(name, "desc", null, ToolKind.Local), executor)
        }

        val bundle = CodeModeToolCatalogAdapter.build(registry, { false }, null)

        assertEquals(listOf("memory"), bundle.tools.map { it.name })
    }
}
