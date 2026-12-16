package com.niki914.okia.protocol

import com.niki914.okia.message.StopReason
import com.niki914.okia.message.Usage

sealed interface ProtocolEvent {

    data class TextDelta(val text: String) : ProtocolEvent

    data class ThinkingDelta(val text: String) : ProtocolEvent

    data class ThinkingSignature(val signature: String) : ProtocolEvent

    // WHY: opaque provider-specific payload (e.g., OpenAI reasoning item envelope) attached to Thinking blocks for replay without loop inspection.
    data class ThinkingOpaquePayload(val payload: String) : ProtocolEvent

    data class ToolCallStarted(
        val callId: String,
        val toolName: String
    ) : ProtocolEvent

    data class ToolCallDelta(
        val callId: String,
        val toolName: String,
        val delta: String
    ) : ProtocolEvent

    data class ToolCallReady(
        val callId: String,
        val toolName: String,
        val argumentsJson: String,
        val signature: String? = null
    ) : ProtocolEvent

    // WHY: stopReason is null when the provider omits a finish reason (loop defaults to Stop).
    data class Completed(
        val usage: Usage? = null,
        val responseModel: String? = null,
        val stopReason: StopReason? = null
    ) : ProtocolEvent

    // WHY: retryable marks transient SSE-level errors (e.g., overloaded/rate_limit after HTTP 200) so the loop applies its retry policy.
    data class Error(
        val cause: Throwable,
        val retryable: Boolean = false
    ) : ProtocolEvent
}
