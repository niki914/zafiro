package com.niki914.okia.error

import kotlin.random.Random

data class RetryPolicy(
    val maxAttempts: Int = 3,
    val baseDelayMs: Long = 500,
    val maxDelayMs: Long = 60_000,
    val jitterRatio: Float = 0.1f
) {

    // WHY: attempt is 1-based; exponent is clamped to 30 to prevent Long shift overflow.
    fun delayMs(attempt: Int): Long {
        val exp = 1L shl (attempt - 1).coerceAtMost(30)
        val raw = (baseDelayMs * exp).coerceAtMost(maxDelayMs)
        val factor = 1.0 + (Random.nextDouble() * 2.0 - 1.0) * jitterRatio
        return (raw * factor).toLong()
    }
}
