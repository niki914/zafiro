package com.niki914.okia.message

import kotlinx.serialization.Serializable

@Serializable
data class Usage(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cacheReadTokens: Long = 0,
    val cacheWriteTokens: Long = 0,
    val reasoningTokens: Long = 0
)

// WHY: all protocols normalize inputTokens to non-cached input, so total prompt size includes cache read/write; 0 means unreported.
val Usage.contextTokens: Long?
    get() = (inputTokens + cacheReadTokens + cacheWriteTokens).takeIf { it > 0 }

@Serializable
enum class StopReason {
    Pending,
    Stop,
    Length,
    ToolUse,
    Error,
    Aborted
}
