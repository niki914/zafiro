package com.niki914.zafiro.chat

import com.niki914.okia.error.LLMError
import com.niki914.okia.error.LLMErrorCode

// WHY: refines OKIA's coarse Transport bucket via error text regexes for UI display only; retry decisions remain in OKIA's RetryPolicy.
object RetryableErrorClassifier {

    // WHY: pattern order is priority (specific before generic) against lowercased error text.
    private val patterns: List<Pair<Regex, LlmErrorCode>> = listOf(
        Regex("overloaded|server is (?:over)?busy|temporarily unavailable|please try again later") to LlmErrorCode.Overloaded,
        Regex("\\brate limit\\b|\\b429\\b|too many requests") to LlmErrorCode.RateLimit,
        Regex("insufficient_quota|billing|\\bquota\\b") to LlmErrorCode.Quota,
        Regex("invalid[\\s_-]*api[\\s_-]*key|unauthorized|\\b401\\b|\\b403\\b|authentication") to LlmErrorCode.Auth,
        Regex("stream ended without|stream (?:was )?(?:terminated|closed)|incomplete chunked encoding") to LlmErrorCode.Transport,
        // WHY: OKIA framework IdleTimeout uses its own event; this pattern catches transport-level timeouts.
        Regex("\\btimeout\\b|timed?\\s*-?\\s*out|\\betimedout\\b|\\b408\\b") to LlmErrorCode.IdleTimeout,
        Regex("socket hang up|econnreset|econnrefused|enotfound|eai_again|connection (?:error|refused|reset|closed)|network") to LlmErrorCode.Transport,
        Regex("\\b5\\d{2}\\b") to LlmErrorCode.Overloaded,
    )

    fun classify(error: LLMError): LlmErrorCode = when (error.code) {
        LLMErrorCode.Auth -> LlmErrorCode.Auth
        LLMErrorCode.Quota -> LlmErrorCode.Quota
        LLMErrorCode.RateLimit -> LlmErrorCode.RateLimit
        LLMErrorCode.Overloaded -> LlmErrorCode.Overloaded
        LLMErrorCode.ContextOverflow -> LlmErrorCode.Parse
        LLMErrorCode.Parse -> LlmErrorCode.Parse
        LLMErrorCode.HookFailed -> LlmErrorCode.HookFailed
        LLMErrorCode.ToolExecutionFailed -> LlmErrorCode.ToolExecutionFailed
        LLMErrorCode.RetryExhausted -> LlmErrorCode.RetryExhausted
        LLMErrorCode.Repetition -> LlmErrorCode.Repetition
        LLMErrorCode.Transport -> classifyByPattern(error)
    }

    private fun classifyByPattern(error: LLMError): LlmErrorCode {
        val haystack = buildString {
            append(error.message)
            error.statusCode?.let { append(" ").append(it) }
            error.cause?.message?.let { append(" ").append(it) }
        }.lowercase()
        patterns.forEach { (regex, code) ->
            if (regex.containsMatchIn(haystack)) return code
        }
        return LlmErrorCode.Transport
    }
}
