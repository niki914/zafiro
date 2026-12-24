package com.niki914.okia

import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.message.Message
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.loop.AgentLoop
import com.niki914.okia.loop.RealAgentLoop
import com.niki914.okia.loop.TurnResult
import com.niki914.okia.mcp.AutoDetectMcpClient
import com.niki914.okia.mcp.DiscoveryStreamableHttpMcpClient
import com.niki914.okia.mcp.LegacyStreamableHttpMcpClient
import com.niki914.okia.mcp.McpClient
import com.niki914.okia.mcp.McpDiscoverySnapshot
import com.niki914.okia.mcp.McpRefreshResult
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.protocol.ChatProtocol
import com.niki914.okia.protocol.OpenAIChatCompletionProtocol
import com.niki914.okia.protocol.ProtocolCompatMapper
import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.transport.createDefaultHttpEngine
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface Okia {

    val conversation: StateFlow<Conversation>

    val events: SharedFlow<TurnEvent>

    suspend fun send(
        text: String,
        images: List<ContentBlock.Image> = emptyList(),
        options: TurnOptions? = null,
        onEvent: suspend (TurnEvent) -> Unit
    ): TurnResult

    suspend fun append(message: Message): ConversationEntry

    suspend fun stop(): Unit

    suspend fun rewind(entryId: String): Unit

    suspend fun export(): SessionSnapshot

    suspend fun update(block: OkiaConfig.Builder.() -> Unit): Unit

    suspend fun config(): OkiaConfig

    suspend fun refreshMcpTools(): McpRefreshResult

    suspend fun getMcpDiscoverySnapshot(): McpDiscoverySnapshot

    suspend fun close(): Unit

    companion object {

        suspend fun <P : ChatProtocol> open(
            protocol: P,
            restore: SessionSnapshot? = null,
            builder: OkiaConfig.Builder.() -> Unit
        ): Okia = assemble(protocol, restore, builder, fillDefaults = false)

        suspend fun open(
            restore: SessionSnapshot? = null,
            builder: OkiaConfig.Builder.() -> Unit
        ): Okia = assemble(OpenAIChatCompletionProtocol(), restore, builder, fillDefaults = true)

        suspend fun open(
            dependencies: OkiaDependencies,
            restore: SessionSnapshot? = null,
            builder: OkiaConfig.Builder.() -> Unit
        ): Okia {
            val config = OkiaConfig.Builder().apply(builder).build()
            return RealOkia(dependencies, restore, config)
        }

        private fun <P : ChatProtocol> assemble(
            protocol: P,
            restore: SessionSnapshot?,
            builder: OkiaConfig.Builder.() -> Unit,
            fillDefaults: Boolean
        ): Okia {
            val config = OkiaConfig.Builder().apply(builder).let { b ->
                if (fillDefaults && b.model.isBlank()) b.model = DEFAULT_MODEL
                if (b.endpoint.isBlank()) {
                    b.endpoint = protocol.defaultEndpoint ?: throw IllegalArgumentException(
                        "endpoint is required: protocol '${protocol.id}' declares no defaultEndpoint " +
                                "and builder.endpoint is empty"
                    )
                }
                b.build()
            }
            val dependencies = DefaultDependencies(
                agentLoop = RealAgentLoop(),
                protocolMapper = ProtocolCompatMapper.from(protocol),
                mcpClient = buildDefaultMcpClient(config.httpEngine ?: createDefaultHttpEngine())
            )
            return RealOkia(dependencies, restore, config)
        }

        private const val DEFAULT_MODEL = "deepseek-v4-flash"
    }
}

internal class DefaultDependencies(
    override val agentLoop: AgentLoop,
    override val protocolMapper: ProtocolCompatMapper,
    override val mcpClient: McpClient
) : OkiaDependencies

private fun buildDefaultMcpClient(engine: HttpEngine): McpClient {
    val legacy = LegacyStreamableHttpMcpClient(engine)
    val discovery = DiscoveryStreamableHttpMcpClient(engine)
    return AutoDetectMcpClient(legacy, discovery)
}