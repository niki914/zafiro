package com.niki914.xposed.runtime.dynamic

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal class CallbackBreaker(
    private val maxConsecutiveErrors: Int = MAX_CONSECUTIVE_ERRORS
) {
    private val consecutiveErrors = AtomicInteger(0)
    private val disabledFlag = AtomicBoolean(false)

    val isDisabled: Boolean
        get() = disabledFlag.get()

    fun onSuccess() {
        if (consecutiveErrors.get() != 0) {
            consecutiveErrors.set(0)
        }
    }

    fun onError(): Boolean {
        if (disabledFlag.get()) {
            return false
        }
        val count = consecutiveErrors.incrementAndGet()
        return count >= maxConsecutiveErrors && disabledFlag.compareAndSet(false, true)
    }

    companion object {
        const val MAX_CONSECUTIVE_ERRORS = 100
    }
}
