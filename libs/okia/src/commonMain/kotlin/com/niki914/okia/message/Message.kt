package com.niki914.okia.message

import kotlinx.serialization.Serializable

@Serializable
sealed interface Message {

    @Serializable
    data class User(
        val content: List<ContentBlock>
    ) : Message

    @Serializable
    data class Assistant(val message: AssistantMessage) : Message

    @Serializable
    data class ToolResult(
        val callId: String,
        val toolName: String,
        val outcome: ToolCallOutcome
    ) : Message
}

@Serializable
data class AssistantMessage(
    val content: List<ContentBlock>,
    val stopReason: StopReason = StopReason.Pending,
    val usage: Usage? = null,
    val responseModel: String? = null,
    val reasoningSignature: String? = null
)
