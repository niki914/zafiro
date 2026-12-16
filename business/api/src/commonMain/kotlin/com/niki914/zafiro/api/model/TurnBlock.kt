package com.niki914.zafiro.api.model

sealed interface TurnBlock {
    // WHY: unique per turn and stable across history restores for Compose keys and expansion state.
    val id: String

    data class Text(
        override val id: String,
        val text: String,
    ) : TurnBlock

    data class Thinking(
        override val id: String,
        val text: String,
        val isComplete: Boolean,
    ) : TurnBlock

    data class Tool(
        override val id: String,
        val invocation: ToolInvocation,
        // WHY: null means pending settlement; invocation.argumentsJson == null means arguments are still incomplete.
        val outcome: ToolOutcome? = null,
    ) : TurnBlock

    data class Failure(
        override val id: String,
        val message: String?,
        val code: TurnFailureCode? = null,
        val attempts: Int? = null,
    ) : TurnBlock

    // WHY: transient UI hint only (not persisted; cleared on the next stream event).
    data class Retrying(
        override val id: String,
        val attempt: Int,
        val maxAttempts: Int,
        val delayMs: Long,
        val reason: String,
    ) : TurnBlock
}

// WHY: consumers switch on this enum instead of parsing TurnBlock.Failure.message.
enum class TurnFailureCode {
    ConfigRequired,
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
    // WHY: aborted by framework repetition guard; non-retryable.
    Repetition,
}
