package com.niki914.zafiro.api.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

interface Debouncer {
    val defaultDelayMs: Long

    val isPending: Boolean

    fun debounce(delayMs: Long = defaultDelayMs, action: suspend () -> Unit)

    fun cancel()

    fun flush()
}

fun Debouncer(
    scope: CoroutineScope,
    defaultDelayMs: Long = 300L,
): Debouncer = RealDebouncer(scope, defaultDelayMs)

fun CoroutineScope.debouncer(defaultDelayMs: Long = 300L): Debouncer =
    Debouncer(this, defaultDelayMs)

private class RealDebouncer(
    private val scope: CoroutineScope,
    override val defaultDelayMs: Long,
) : Debouncer {
    @Volatile
    private var job: Job? = null

    @Volatile
    private var pendingAction: (suspend () -> Unit)? = null

    override val isPending: Boolean
        get() = job?.isActive == true

    override fun debounce(delayMs: Long, action: suspend () -> Unit) {
        pendingAction = action
        job?.cancel()
        job = scope.launch {
            delay(delayMs)
            val toRun = pendingAction ?: return@launch
            pendingAction = null
            toRun()
        }
    }

    override fun cancel() {
        job?.cancel()
        job = null
        pendingAction = null
    }

    override fun flush() {
        val toRun = pendingAction ?: return
        cancel()
        job = scope.launch { toRun() }
    }
}
