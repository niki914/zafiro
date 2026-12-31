package com.niki914.zafiro.api.util

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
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

@OptIn(ExperimentalAtomicApi::class)
private class RealDebouncer(
    private val scope: CoroutineScope,
    override val defaultDelayMs: Long,
) : Debouncer {
    private val job = AtomicReference<Job?>(null)

    private val pendingAction = AtomicReference<(suspend () -> Unit)?>(null)

    override val isPending: Boolean
        get() = job.load()?.isActive == true

    override fun debounce(delayMs: Long, action: suspend () -> Unit) {
        pendingAction.store(action)
        job.load()?.cancel()
        job.store(
            scope.launch {
                delay(delayMs)
                val toRun = pendingAction.load() ?: return@launch
                pendingAction.store(null)
                toRun()
            }
        )
    }

    override fun cancel() {
        job.load()?.cancel()
        job.store(null)
        pendingAction.store(null)
    }

    override fun flush() {
        val toRun = pendingAction.load() ?: return
        cancel()
        job.store(scope.launch { toRun() })
    }
}
