// WHY: 保护：AgentSessionEngine 的配置刷新、热更新、工具筛选注册、boundConfig 传递与 warmup 契约。
package com.niki914.zafiro.chat

import com.niki914.okia.Okia
import com.niki914.okia.OkiaDependencies
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.loop.AgentLoop
import com.niki914.okia.loop.CompletionReason
import com.niki914.okia.loop.LoopRequest
import com.niki914.okia.loop.TurnResult
import com.niki914.okia.mcp.McpCallResult
import com.niki914.okia.mcp.McpClient
import com.niki914.okia.mcp.McpDiscoveredTool
import com.niki914.okia.mcp.McpServer
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.protocol.DeepSeekCompat
import com.niki914.okia.protocol.ProtocolCompatMapper
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.ToolKind
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.okia.transport.SseLine
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolsProvider
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.service.installService
import com.niki914.zafiro.settings.model.LlmProtocol
import com.niki914.zafiro.settings.model.RuntimeBuiltinToolSetting
import com.niki914.zafiro.settings.model.RuntimeCustomPyTool
import com.niki914.zafiro.settings.model.RuntimeLlmConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AgentSessionEngineConfigTest {

    private val engine = AgentSessionEngine()

    @BeforeTest
    fun setUp() {
        installSilentLoggerForTest()
        installService<BuiltinToolsProvider>(BuiltinToolsProvider {
            listOf(
                StubBuiltinTool("shell", """{"type":"object"}"""),
                StubBuiltinTool("memory", """{"type":"object"}"""),
            )
        })
        engine.resetForTest()
    }

    @AfterTest
    fun tearDown() {
        engine.resetForTest()
        ServiceRegistry.clearForTest()
    }

    @Test
    fun refresh_passesDeepSeekProtocolToFactory() = runTest {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(
                llmConfig = validLlmConfig(
                    provider = "deepseek",
                    protocol = LlmProtocol.DeepSeek.wireId,
                )
            )
        )
        val capturedProtocols = mutableListOf<LlmProtocol>()
        engine.okiaFactory = AgentSessionEngine.OkiaFactory { protocol, _, _ ->
            capturedProtocols += protocol
            openOkiaWithStubLoop(stubLoop())
        }

        engine.refresh()

        assertEquals(listOf(LlmProtocol.DeepSeek), capturedProtocols)
    }

    @Test
    fun refresh_appliesTimeoutAndRetryToExistingSessionHot() = runTest {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(
                llmConfig = validLlmConfig(idleTimeoutSeconds = 30L, retryMaxAttempts = 1),
            )
        )
        engine.okiaFactory = AgentSessionEngine.OkiaFactory { _, _, _ ->
            openOkiaWithStubLoop(stubLoop())
        }

        engine.refresh()
        assertEquals(30L, engine.okia?.config()?.idleTimeoutSeconds)
        assertEquals(1, engine.okia?.config()?.retryPolicy?.maxAttempts)

        val gateway = installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(
                llmConfig = validLlmConfig(idleTimeoutSeconds = 90L, retryMaxAttempts = 5),
            )
        )
        gateway.llmConfig = validLlmConfig(idleTimeoutSeconds = 90L, retryMaxAttempts = 5)
        engine.refresh()

        assertEquals(90L, engine.okia?.config()?.idleTimeoutSeconds)
        assertEquals(5, engine.okia?.config()?.retryPolicy?.maxAttempts)
    }

    @Test
    fun refresh_registersOnlyEnabledLocalTools() = runTest {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(
                llmConfig = validLlmConfig(),
                builtinTools = listOf(
                    RuntimeBuiltinToolSetting("shell", "t", enabled = true),
                    RuntimeBuiltinToolSetting("memory", "m", enabled = false),
                ),
                customPyTools = listOf(
                    RuntimeCustomPyTool(
                        name = "py_x",
                        code = "print('x')",
                        description = "dx",
                        enabled = true
                    ),
                    RuntimeCustomPyTool(
                        name = "py_y",
                        code = "print('y')",
                        description = "dy",
                        enabled = false
                    ),
                ),
            )
        )
        engine.okiaFactory = AgentSessionEngine.OkiaFactory { _, _, _ ->
            openOkiaWithStubLoop(stubLoop())
        }

        engine.refresh()

        val names = engine.toolRegistry.snapshot()
            .map { it.descriptor.name }
            .toSet()
        assertEquals(setOf("shell", "py_x"), names)
    }

    @Test
    fun refresh_enabledBuiltinToolsAreRegisteredAsLocalWithSchema() = runTest {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(
                llmConfig = validLlmConfig(),
                builtinTools = listOf(
                    RuntimeBuiltinToolSetting("shell", "t", enabled = true),
                ),
            )
        )
        engine.okiaFactory = AgentSessionEngine.OkiaFactory { _, _, _ ->
            openOkiaWithStubLoop(stubLoop())
        }

        engine.refresh()

        val shell = engine.toolRegistry.snapshot()
            .firstOrNull { it.descriptor.name == "shell" }
        assertNotNull(shell)
        assertNotNull(shell.descriptor.inputSchemaJson)
        assertEquals(ToolKind.Local, shell.descriptor.kind)
    }

    @Test
    fun refresh_withBoundConfig_passesConfigIdToGateway() = runTest {
        var requestedConfigId: String? = null
        val gateway = object : FakeRuntimeSettingsGateway() {
            override suspend fun readLlmConfig(
                agentId: String,
                configId: String?
            ): RuntimeLlmConfig {
                requestedConfigId = configId
                return validLlmConfig()
            }
        }
        installRuntimeSettingsGatewayForTest(gateway)

        val localEngine = AgentSessionEngine()
        localEngine.okiaFactory = AgentSessionEngine.OkiaFactory { _, _, _ ->
            openOkiaWithStubLoop(stubLoop())
        }

        localEngine.bindConfig("cfg-my-bound")
        localEngine.refresh()
        assertEquals("cfg-my-bound", requestedConfigId)

        localEngine.bindConfig("")
        localEngine.refresh()
        assertNull(requestedConfigId)
    }

    @Test
    fun refresh_publishesConfiguredContextWindow() = runTest {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(validLlmConfig(contextWindowTokens = 200_000L)),
        )

        val localEngine = AgentSessionEngine()
        localEngine.okiaFactory = AgentSessionEngine.OkiaFactory { _, _, _ ->
            openOkiaWithStubLoop(stubLoop())
        }

        localEngine.refresh()

        assertEquals(200_000L, localEngine.contextWindowTokens.value)
    }

    @Test
    fun warmup_initializesSessionWhenNull() = runTest {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(validLlmConfig()),
        )
        val testEngine = AgentSessionEngine()
        var factoryCalls = 0
        testEngine.okiaFactory = AgentSessionEngine.OkiaFactory { _, _, _ ->
            factoryCalls++
            openOkiaWithStubLoop(stubLoop())
        }

        assertNull(testEngine.okia)
        testEngine.warmup()
        assertEquals(1, factoryCalls)
        assertNotNull(testEngine.okia)

        testEngine.warmup()
        assertEquals(1, factoryCalls)
    }

    @Test
    fun warmup_ignoresMissingLlmConfigWithoutThrowing() = runTest {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(
                validLlmConfig().copy(endpoint = "", model = ""),
            ),
        )
        val testEngine = AgentSessionEngine()
        testEngine.warmup()
        assertNull(testEngine.okia)
    }

    private fun validLlmConfig(
        provider: String = "deepseek",
        protocol: String = LlmProtocol.OpenAiResponses.wireId,
        prompt: String = "Base prompt",
        idleTimeoutSeconds: Long? = 60L,
        retryMaxAttempts: Int = 3,
        maxTokens: Int = 128_000,
        contextWindowTokens: Long = 1_000_000L,
    ): RuntimeLlmConfig = RuntimeLlmConfig(
        provider = provider,
        protocol = protocol,
        endpoint = "https://example.com/v1",
        model = "deepseek-chat",
        prompt = prompt,
        idleTimeoutSeconds = idleTimeoutSeconds,
        retryMaxAttempts = retryMaxAttempts,
        maxTokens = maxTokens,
        contextWindowTokens = contextWindowTokens,
    )

    private fun stubLoop(): AgentLoop = object : AgentLoop {
        override suspend fun run(
            request: LoopRequest,
            onEvent: suspend (TurnEvent) -> Unit
        ): TurnResult = TurnResult.Completed(CompletionReason.Stop)
    }

    private suspend fun openOkiaWithStubLoop(
        loop: AgentLoop,
        restore: SessionSnapshot? = null,
    ): Okia = Okia.open(
        object : OkiaDependencies {
            override val agentLoop = loop
            override val protocolMapper = FakeMapper
            override val mcpClient = NoopMcpClient
        },
        restore = restore,
    ) {
        endpoint = "https://example.com/v1"
        apiKey = "test-key"
    }

    private class StubBuiltinTool(
        override val name: String,
        override val inputSchemaJson: String? = null,
    ) : BuiltinTool() {
        override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult =
            BuiltinToolResult.success("ok")
    }

    private object FakeMapper : ProtocolCompatMapper {
        override val compat = DeepSeekCompat()

        override suspend fun buildRequest(
            snapshot: RequestSnapshot,
            history: List<Message>,
        ): HttpRequest = HttpRequest(
            url = snapshot.endpoint,
            method = "POST",
            headers = emptyMap(),
            body = null,
            timeouts = HttpTimeouts(connectMs = 1000, readMs = 1000, writeMs = 1000),
        )

        override suspend fun encodeToolResult(
            call: ContentBlock.ToolCall,
            outcome: ToolCallOutcome
        ): Message = Message.ToolResult(call.id, call.name, outcome)

        override fun parseStream(rawSseLines: Flow<SseLine>): Flow<ProtocolEvent> = emptyFlow()

        override fun useApiKey(apiKey: String): Map<String, String> = emptyMap()
    }

    private object NoopMcpClient : McpClient {
        override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> = emptyList()
        override suspend fun callTool(
            server: McpServer,
            toolName: String,
            argumentsJson: String,
            inputSchemaJson: String?
        ): McpCallResult = McpCallResult(isError = false, content = emptyList())
    }
}
