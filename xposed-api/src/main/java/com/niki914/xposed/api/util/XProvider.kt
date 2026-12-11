package com.niki914.xposed.api.util

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

abstract class XProvider<T> {

    private var contextDeferred = CompletableDeferred<T>()

    fun provide(t: T) = contextDeferred.complete(t)

    suspend fun await(): T = contextDeferred.await()

    suspend fun await(timeout: Duration): T = withTimeout(timeout) {
        contextDeferred.await()
    }

    suspend fun awaitOrNull(timeout: Duration): T? = withTimeoutOrNull(timeout) {
        contextDeferred.await()
    }

    // WHY: non-suspending snapshot read for synchronous call sites such as filters.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun awaitIfAvailable(): T? =
        if (contextDeferred.isCompleted) contextDeferred.getCompleted() else null

    fun clearForTest() {
        contextDeferred = CompletableDeferred()
    }
}
