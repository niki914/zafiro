package com.niki914.okia.error

// WHY: Only an explicitly user-facing authentication failure may surface its message.
class RequestAuthException(val userMessage: String) : Exception(userMessage)

data class LLMError(
    val code: LLMErrorCode,
    val message: String,
    val cause: Throwable? = null,
    val statusCode: Int? = null,
    val retryDelayMs: Long? = null
) {

    val isRetryable: Boolean get() = code.isRetryable
}

enum class LLMErrorCode(val isRetryable: Boolean) {
    Auth(false),
    Quota(false),
    RateLimit(true),
    Overloaded(true),
    ContextOverflow(false),
    Transport(true),
    Parse(false),
    HookFailed(false),
    ToolExecutionFailed(false),
    RetryExhausted(false),

    // WHY: repetition circuit-breaker aborts without retry because resending repeats the degenerate output.
    Repetition(false)
}
