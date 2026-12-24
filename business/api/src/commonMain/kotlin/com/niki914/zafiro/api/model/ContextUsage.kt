package com.niki914.zafiro.api.model

data class ContextUsage(
    val usedTokens: Long,
    // WHY: comes from the active config rather than model self-reporting.
    val windowTokens: Long,
) {
    // WHY: guard windowTokens > 0L before division because 0f / 0 produces NaN, which bypasses coerceIn.
    val progress: Float
        get() = if (windowTokens > 0L) {
            (usedTokens.toFloat() / windowTokens).coerceIn(0f, 1f)
        } else {
            0f
        }
}
