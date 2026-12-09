package com.niki914.okia.protocol

import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.SseLine
import kotlinx.coroutines.flow.Flow

interface ProtocolCompatMapper {

    suspend fun buildRequest(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): HttpRequest

    suspend fun encodeToolResult(call: ContentBlock.ToolCall, outcome: ToolCallOutcome): Message

    fun parseStream(rawSseLines: Flow<SseLine>): Flow<ProtocolEvent>

    fun useApiKey(apiKey: String): Map<String, String>

    val compat: Compat

    companion object {

        fun from(protocol: ChatProtocol): ProtocolCompatMapper = object : ProtocolCompatMapper {
            override suspend fun buildRequest(
                snapshot: RequestSnapshot,
                history: List<Message>
            ): HttpRequest = protocol.buildRequest(snapshot, history)

            override suspend fun encodeToolResult(
                call: ContentBlock.ToolCall,
                outcome: ToolCallOutcome
            ): Message = protocol.encodeToolResult(call, outcome)

            override fun parseStream(rawSseLines: Flow<SseLine>): Flow<ProtocolEvent> =
                protocol.parseStream(rawSseLines)

            override fun useApiKey(apiKey: String): Map<String, String> =
                protocol.useApiKey(apiKey)

            override val compat: Compat get() = protocol.compat
        }
    }
}
