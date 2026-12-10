// WHY: 保护：MCP 服务端注册与执行自定义 Python 工具时的启用/暴露过滤、内置重名优先、以及执行成功/失败到 isError 的映射
package com.niki914.zafiro.mcp.service

import com.niki914.zafiro.chat.agentic.ToolExecutionPreflight
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.TextResultBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.python.CustomPyToolExecutor
import com.niki914.zafiro.chat.agentic.python.PyExecOutput
import com.niki914.zafiro.chat.util.SilentLoggerRule
import com.niki914.zafiro.settings.model.RuntimeCustomPyTool
import com.niki914.zafiro.settings.model.RuntimeMcpServiceConfig
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL

class McpToolAdapterCustomPyToolsTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    @Test
    fun registersOnlyEnabledAndExposedCustomPyTools() {
        val adapter = McpToolAdapter(builtinRegistry = BuiltinToolRegistry(emptyList()))
        val config = RuntimeMcpServiceConfig(
            exposedTools = setOf("py_enabled_exposed", "py_disabled_exposed"),
        )
        val server = adapter.buildServer(
            config = config,
            customPyTools = listOf(
                RuntimeCustomPyTool(
                    name = "py_enabled_exposed",
                    description = "Allowed tool",
                    code = "def main():\n    print('ok')",
                    enabled = true,
                ),
                RuntimeCustomPyTool(
                    name = "py_disabled_exposed",
                    description = "Disabled tool",
                    code = "def main():\n    print('no')",
                    enabled = false,
                ),
                RuntimeCustomPyTool(
                    name = "py_enabled_hidden",
                    description = "Not exposed",
                    code = "def main():\n    print('hidden')",
                    enabled = true,
                ),
            ),
        )

        assertEquals(setOf("py_enabled_exposed"), server.tools.keys)
    }

    @Test
    fun prefersBuiltinToolOnNameCollision() {
        val builtin = FakeBuiltinTool(name = "py_collision", description = "Builtin wins")
        val adapter = McpToolAdapter(builtinRegistry = BuiltinToolRegistry(listOf(builtin)))
        val config = RuntimeMcpServiceConfig(exposedTools = setOf("py_collision"))

        val server = adapter.buildServer(
            config = config,
            customPyTools = listOf(
                RuntimeCustomPyTool(
                    name = "py_collision",
                    description = "Custom loses",
                    code = "def main():\n    print('custom')",
                    enabled = true,
                ),
            ),
        )

        assertEquals("Builtin wins", server.tools["py_collision"]?.tool?.description)
    }

    @Test
    fun exposesAndExecutesCustomPyToolOverMcp() = runBlocking {
        withRunningMcpService(
            exec = { _, _ -> PyExecOutput(output = "hello from py", file = null, timedOut = false) },
        ) { port ->
            val listResponse = postMcp(
                port = port,
                body = """{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}""",
            )
            val listedNames = listResponse["result"]!!.jsonObject["tools"]!!.jsonArray
                .map { it.jsonObject["name"]!!.jsonPrimitive.content }
            assertEquals(listOf("py_greet"), listedNames)

            val okResponse = postMcp(
                port = port,
                body = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"py_greet","arguments":{"name":"zafiro"}}}""",
            )
            val okResult = okResponse["result"]!!.jsonObject
            assertFalse(okResult["isError"]?.jsonPrimitive?.booleanOrNull == true)
            assertTrue(
                okResult["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
                    .contains("hello from py"),
            )
        }
    }

    @Test
    fun marksFailedCustomPyToolCallAsMcpError() = runBlocking {
        withRunningMcpService(
            exec = { _, _ -> throw IllegalStateException("boom") },
        ) { port ->
            val errResponse = postMcp(
                port = port,
                body = """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"py_greet","arguments":{"name":"zafiro"}}}""",
            )
            val errResult = errResponse["result"]!!.jsonObject
            assertTrue(errResult["isError"]?.jsonPrimitive?.booleanOrNull == true)
        }
    }

    private suspend fun withRunningMcpService(
        exec: suspend (code: String, timeoutMs: Long) -> PyExecOutput,
        block: suspend (port: Int) -> Unit,
    ) {
        val port = findFreePort()
        val executor = CustomPyToolExecutor(
            exec = exec,
            preflight = ToolExecutionPreflight(listExecutionRules = { emptyList() }),
            exportDir = null,
        )
        val adapter = McpToolAdapter(
            builtinRegistry = BuiltinToolRegistry(emptyList()),
            customPyToolExecutor = executor,
        )
        val customTools = listOf(
            RuntimeCustomPyTool(
                name = "py_greet",
                description = "Greet user",
                code = "def main(name: str):\n    print(name)",
                schemaJson = """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}""",
                enabled = true,
            ),
        )
        val service = McpServiceImpl(
            toolAdapter = adapter,
            customPyToolsProvider = { customTools },
            configProvider = {
                RuntimeMcpServiceConfig(
                    enabled = true,
                    port = port,
                    host = "127.0.0.1",
                    exposedTools = setOf("py_greet"),
                )
            },
        )
        service.start()
        try {
            block(port)
        } finally {
            service.stop()
        }
    }

    private fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    private fun postMcp(port: Int, body: String) =
        (URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection).run {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 5_000
            readTimeout = 5_000
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            outputStream.use { it.write(body.toByteArray()) }
            val responseText = inputStream.bufferedReader().readText()
            disconnect()
            Json.parseToJsonElement(responseText).jsonObject
        }

    private class FakeBuiltinTool(
        override val name: String,
        override val description: String,
    ) : TextResultBuiltinTool() {
        override val defaultEnabled: Boolean = true
        override val inputSchemaJson: String? = null
        override suspend fun invokeText(request: BuiltinToolRequest): TextToolResult =
            TextToolResult.success("builtin")
    }
}
