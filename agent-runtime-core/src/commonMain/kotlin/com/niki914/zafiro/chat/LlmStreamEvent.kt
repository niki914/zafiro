package com.niki914.zafiro.chat

import com.niki914.okia.message.ContentBlock
import com.niki914.zafiro.api.model.SteeringMessage


sealed interface LlmStreamEvent {
    data object RoundStarted : LlmStreamEvent

    data class TextDelta(
        val delta: String,
        val fullText: String,
        val charsPerSecond: Float? = null,
        // WHY: signals a new text segment where fullText resets from zero so consumers reset per-segment state.
        val isSegmentStart: Boolean = false,
    ) : LlmStreamEvent

    // WHY: id is a per-turn monotonic mapper ID because OKIA block indices are reused across turns.
    data class ThinkingStarted(
        val id: Int,
        val text: String,
    ) : LlmStreamEvent

    // WHY: emitted on completion or interruption with final text so host takeover can transition Thinking to Thought.
    data class ThinkingEnded(
        val id: Int,
        val text: String,
    ) : LlmStreamEvent

    data class ToolRunning(
        val call: ToolCallStatus,
    ) : LlmStreamEvent

    // WHY: emitted while tool arguments are still streaming; ToolRunning later updates the same callId in place.
    data class ToolPending(
        val call: ToolCallStatus,
    ) : LlmStreamEvent

    data class ToolSucceeded(
        val call: ToolCallStatus,
        val outputText: String? = null,
        val images: List<ContentBlock.Image> = emptyList(),
    ) : LlmStreamEvent

    data class ToolFailed(
        val call: ToolCallStatus,
        val message: String,
        val resultText: String? = null,
    ) : LlmStreamEvent

    data class Error(
        // WHY: null means no raw error text is available and consumers must render fallback copy from code.
        val message: String?,
        val throwable: Throwable? = null,
        val code: LlmErrorCode? = null,
        // WHY: populated only for RetryExhausted from RetryScheduled events, not string parsing.
        val attempts: Int? = null,
    ) : LlmStreamEvent

    // WHY: transient transport retry state (not persisted); cleared when the next stream event arrives.
    data class Retrying(
        val attempt: Int,
        val maxAttempts: Int,
        val delayMs: Long,
        val reason: String,
    ) : LlmStreamEvent

    // WHY: emitted at a segment boundary after tool results commit so UI promotes the pending steering bubble into a real turn before the next segment streams.
    data class SteeringCommitted(
        val message: SteeringMessage,
    ) : LlmStreamEvent

    // WHY: terminal marker only; rendered text always comes from accumulated TextDelta events.
    data object Completed : LlmStreamEvent
}

enum class LlmErrorCode {
    ConfigRequired,
    TurnConflict,
    Auth,
    Quota,
    RateLimit,
    Overloaded,
    Transport,
    Parse,
    RetryExhausted,
    HookFailed,
    ToolExecutionFailed,
    IdleTimeout,
    OutputTruncated,
    Repetition,
}

data class ToolCallStatus(
    val callId: String? = null,
    val name: String,
    val label: String = name,
    val kind: ToolCallKind = ToolCallKind.Unknown,
    // WHY: raw JSON passed in-process for UI summary extraction; host takeover path ignores it.
    val argumentsJson: String? = null,
)

enum class ToolCallKind {
    Local,
    Mcp,
    Unknown,
}
