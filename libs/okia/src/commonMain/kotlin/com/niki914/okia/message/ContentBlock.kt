package com.niki914.okia.message

import kotlinx.serialization.Serializable

@Serializable
sealed interface ContentBlock {

    @Serializable
    data class Text(val text: String, val signature: String? = null) : ContentBlock

    // WHY: opaquePayload holds provider-private reasoning data (e.g., OpenAI envelope) that must persist but only be read by its originating protocol.
    @Serializable
    data class Thinking(
        val text: String,
        val signature: String? = null,
        val opaquePayload: String? = null
    ) : ContentBlock

    // WHY: stores a file path rather than base64; ImageLoader reads and encodes it when building provider requests.
    @Serializable
    data class Image(val path: String, val mimeType: String) : ContentBlock

    @Serializable
    data class ToolCall(
        val id: String,
        val name: String,
        val argumentsJson: String,
        val signature: String? = null
    ) : ContentBlock
}
