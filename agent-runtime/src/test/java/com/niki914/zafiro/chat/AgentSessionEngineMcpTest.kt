package com.niki914.zafiro.chat

import com.niki914.okia.Okia
import com.niki914.okia.OkiaDependencies
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.loop.AgentLoop
import com.niki914.okia.loop.CompletionReason
import com.niki914.okia.loop.LoopRequest
import com.niki914.okia.loop.TurnResult
import com.niki914.okia.mcp.McpCallResult
import com.niki914.okia.mcp.McpClient
import com.niki914.okia.mcp.McpDiscoveredTool
import com.niki914.okia.mcp.McpServer
import com.niki914.okia.mcp.McpTransport
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.protocol.DeepSeekCompat
import com.niki914.okia.protocol.ProtocolCompatMapper
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.okia.transport.SseLine
import com.niki914.zafiro.chat.util.SilentLoggerRule
import com.niki914.zafiro.settings.model.RuntimeBuiltinToolSetting
import com.niki914.zafiro.settings.model.RuntimeLlmConfig
import com.niki914.zafiro.settings.model.RuntimeMcpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class AgentSessionEngineMcpTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    private val engine = AgentSessionEngine()

    @Before
    fun setUp() {
        engine.resetForTest()
    }

    @After
    fun tearDown() {
        engine.resetForTest()
    }

    @Test
    fun refresh_triggersDiscoveryOnceOnFirstRefresh() = runTest {
        val recording = RecordingMcpClient(
            results = mapOf("server1" to listOf(McpDiscoveredTool("echo", "Echo", null))),
        )
        installGateway(server("server1", "http://127.0.0.1:3001/mcp"))
        engine.okiaFactory = okiaFactoryWith(recording)

        engine.refresh()

        recording.awaitDiscoveryCalls(1)
        assertEquals(listOf("server1"), recording.discoveredServers.map { it.name })
        val wireNames = engine.toolRegistry.snapshot().map { it.descriptor.wireName }
        assertTrue(wireNames.any { it.startsWith("mcp__server1__") })
    }

    @Test
    fun refresh_skipsDiscoveryWhenSignatureUnchanged() = runTest {
        val recording = RecordingMcpClient(
            results = mapOf("server1" to listOf(McpDiscoveredTool("echo", "Echo", null))),
        )
        installGateway(server("server1", "http://127.0.0.1:3001/mcp"))
        engine.okiaFactory = okiaFactoryWith(recording)

        engine.refresh()
        recording.awaitDiscoveryCalls(1)
        engine.refresh()
        recording.awaitDiscoveryCalls(1)
    }

    @Test
    fun refresh_rediscoverWhenServerConfigChanged() = runTest {
        val recording = RecordingMcpClient(
            results = mapOf(
                "server1" to listOf(McpDiscoveredTool("echo", "Echo", null)),
                "server2" to listOf(McpDiscoveredTool("getWeather", "Weather", null)),
            ),
        )
        installGateway(server("server1", "http://127.0.0.1:3001/mcp"))
        engine.okiaFactory = okiaFactoryWith(recording)

        engine.refresh()
        recording.awaitDiscoveryCalls(1)

        installGateway(
            server("server1", "http://127.0.0.1:3001/mcp"),
            server("server2", "http://127.0.0.1:3002/mcp")
        )
        engine.refresh()
        recording.awaitDiscoveryCalls(2)
        assertEquals(
            setOf("server1", "server2"),
            recording.discoveredServers.map { it.name }.toSet()
        )
    }

    @Test
    fun refresh_retriesDiscoveryAfterFailure() = runTest {
        val recording = RecordingMcpClient(
            results = mapOf("server1" to listOf(McpDiscoveredTool("echo", "Echo", null))),
            failWith = IllegalStateException("connection refused"),
            failTimes = 1,
        )
        installGateway(server("server1", "http://127.0.0.1:3001/mcp"))
        engine.okiaFactory = okiaFactoryWith(recording)

        engine.refresh()
        recording.awaitDiscoveryCalls(1)
        assertTrue(recording.failures > 0)
        recording.awaitDiscoveryCalls(2)
        val wireNames = engine.toolRegistry.snapshot().map { it.descriptor.wireName }
        assertTrue(wireNames.any { it.startsWith("mcp__server1__") })
    }

    @Test
    fun refresh_partialServerFailureDoesNotMarkSignatureSuccess() = runTest {
        val recording = RecordingMcpClient(
            results = mapOf(
                "server1" to listOf(McpDiscoveredTool("echo", "Echo", null)),
                "server2" to listOf(McpDiscoveredTool("getWeather", "Weather", null)),
            ),
            failServerNames = setOf("server2"),
        )
        installGateway(
            server("server1", "http://127.0.0.1:3001/mcp"),
            server("server2", "http://127.0.0.1:3002/mcp"),
        )
        engine.okiaFactory = okiaFactoryWith(recording)

        engine.refresh()
        recording.awaitDiscoveryCalls(2)
        assertTrue(recording.failures > 0)
        recording.awaitDiscoveryCalls(4)

        val wireNames = engine.toolRegistry.snapshot().map { it.descriptor.wireName }
        assertTrue(wireNames.any { it.startsWith("mcp__server1__") })
    }

    @Test
    fun refresh_convertsServerConfigIntoOkiaMcpServer() = runTest {
        val recording = RecordingMcpClient(results = emptyMap())
        installGateway(
            server(
                "secure",
                "http://127.0.0.1:3001/mcp",
                enabled = true,
                headers = mapOf("Authorization" to "Bearer x"),
            ),
        )
        engine.okiaFactory = okiaFactoryWith(recording)

        engine.refresh()
        recording.awaitDiscoveryCalls(1)

        val seen = recording.discoveredServers.single()
        assertEquals("secure", seen.name)
        assertEquals(McpTransport.Http("http://127.0.0.1:3001/mcp"), seen.transport)
        assertEquals(true, seen.enabled)
        assertEquals(mapOf("Authorization" to "Bearer x"), seen.headers)
    }

    private fun installGateway(vararg servers: RuntimeMcpServer) {
        installRuntimeSettingsGatewayForTest(
            FakeRuntimeSettingsGateway(
                llmConfig = validLlmConfig(),
                builtinTools = listOf(RuntimeBuiltinToolSetting("memory", "m", enabled = true)),
                mcpServers = servers.toList(),
            )
        )
    }

    private fun server(
        name: String,
        url: String,
        enabled: Boolean = true,
        headers: Map<String, String> = emptyMap(),
    ): RuntimeMcpServer = RuntimeMcpServer(name, url, enabled, headers)

    private fun validLlmConfig(): RuntimeLlmConfig = RuntimeLlmConfig(
        provider = "deepseek",
        endpoint = "https://example.com/v1",
        model = "deepseek-chat",
        prompt = "Base",
    )

    private fun okiaFactoryWith(client: McpClient) = AgentSessionEngine.OkiaFactory { _, _, _ ->
        Okia.open(
            object : OkiaDependencies {
                override val agentLoop = stubLoop()
                override val protocolMapper = FakeMapper
                override val mcpClient = client
            },
        ) {
            endpoint = "https://example.com/v1"
            apiKey = "test-key"
            toolRegistry = engine.toolRegistry
        }
    }

    private fun stubLoop(): AgentLoop = object : AgentLoop {
        override suspend fun run(
            request: LoopRequest,
            onEvent: suspend (TurnEvent) -> Unit
        ): TurnResult {
            return TurnResult.Completed(CompletionReason.Stop)
        }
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
        ): Message =
            Message.ToolResult(call.id, call.name, outcome)

        override fun parseStream(rawSseLines: Flow<SseLine>): Flow<ProtocolEvent> = emptyFlow()

        override fun useApiKey(apiKey: String): Map<String, String> = emptyMap()
    }

    private class RecordingMcpClient(
        private val results: Map<String, List<McpDiscoveredTool>>,
        private val failWith: Throwable? = null,
        private val failTimes: Int = Int.MAX_VALUE,
        private val failServerNames: Set<String> = emptySet(),
    ) : McpClient {
        val discoveredServers = mutableListOf<McpServer>()
        var failures: Int = 0
            private set
        private var failuresRemaining = failTimes

        override suspend fun discoverTools(server: McpServer): List<McpDiscoveredTool> {
            synchronized(discoveredServers) {
                discoveredServers.add(server)
            }
            val shouldFail = synchronized(this) {
                val byServer = server.name in failServerNames
                val byCount = failWith != null && failuresRemaining > 0
                if (byCount) failuresRemaining--
                byServer || byCount
            }
            if (shouldFail) {
                synchronized(this) { failures++ }
                throw failWith ?: IllegalStateException("connection refused")
            }
            return results[server.name].orEmpty()
        }

        override suspend fun callTool(
            server: McpServer,
            toolName: String,
            argumentsJson: String,
            inputSchemaJson: String?
        ): McpCallResult = McpCallResult(isError = false, content = emptyList())

        suspend fun awaitDiscoveryCalls(expected: Int) {
            // WHY: background refresh runs on Dispatchers.IO outside runTest virtual time, so poll on Dispatchers.Default.
            withContext(Dispatchers.Default.limitedParallelism(1)) {
                withTimeout(5_000) {
                    while (true) {
                        val count = synchronized(discoveredServers) { discoveredServers.size }
                        if (count >= expected) break
                        delay(10)
                    }
                    // WHY: wait for background refresh finally block to clear inFlight before the next refresh CAS.
                    delay(300)
                }
            }
        }
    }
}
