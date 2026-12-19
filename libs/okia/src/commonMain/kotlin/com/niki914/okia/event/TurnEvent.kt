package com.niki914.okia.event

import com.niki914.okia.error.LLMError
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.ToolCallOutcome

sealed interface TurnEvent {

    data class TurnStarted(val input: String) : TurnEvent

    data class TextStarted(val index: Int, val partial: AssistantMessage) : TurnEvent

    data class TextDelta(val index: Int, val delta: String, val partial: AssistantMessage) :
        TurnEvent

    data class TextEnded(val index: Int, val content: String, val partial: AssistantMessage) :
        TurnEvent

    data class ThinkingStarted(val index: Int, val partial: AssistantMessage) : TurnEvent

    data class ThinkingDelta(val index: Int, val delta: String, val partial: AssistantMessage) :
        TurnEvent

    data class ThinkingEnded(val index: Int, val content: String, val partial: AssistantMessage) :
        TurnEvent

    // WHY: in-flight tool call is not yet in partial.content, so callers must read callId/toolName from this event.
    data class ToolCallStarted(
        val index: Int,
        val partial: AssistantMessage,
        val callId: String = "",
        val toolName: String = "",
    ) : TurnEvent

    data class ToolCallDelta(val index: Int, val delta: String, val partial: AssistantMessage) :
        TurnEvent

    data class ToolCallReady(
        val index: Int,
        val toolCall: ContentBlock.ToolCall,
        val partial: AssistantMessage
    ) : TurnEvent

    data class ToolRunning(
        val index: Int,
        val toolCall: ContentBlock.ToolCall,
        val partial: AssistantMessage
    ) : TurnEvent

    data class ToolSucceeded(
        val index: Int,
        val toolCall: ContentBlock.ToolCall,
        val outcome: ToolCallOutcome,
        val partial: AssistantMessage
    ) : TurnEvent

    data class ToolFailed(
        val index: Int,
        val toolCall: ContentBlock.ToolCall,
        val outcome: ToolCallOutcome,
        val partial: AssistantMessage
    ) : TurnEvent

    data class RetryScheduled(
        val attempt: Int,
        val maxAttempts: Int,
        val delayMs: Long,
        val reason: String
    ) : TurnEvent

    data class TurnCompleted(val message: AssistantMessage) : TurnEvent

    data class TurnFailed(
        val message: AssistantMessage,
        val error: LLMError
    ) : TurnEvent

    data class TurnAborted(
        val message: AssistantMessage,
        val cause: StopCause
    ) : TurnEvent

    data class TurnIdleTimeout(val message: AssistantMessage) : TurnEvent
}

enum class StopCause {
    UserStop,
    External
}
