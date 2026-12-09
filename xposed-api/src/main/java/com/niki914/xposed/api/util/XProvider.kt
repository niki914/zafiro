package com.niki914.xposed.api.util

import kotlinx.coroutines.CompletableDeferred

abstract class XProvider<T> {

    private var contextDeferred = CompletableDeferred<T>()

    fun provide(t: T) = contextDeferred.complete(t)

    suspend fun await(): T {
        return contextDeferred.await()
    }

    // WHY: non-suspending snapshot read for synchronous call sites such as filters.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun awaitIfAvailable(): T? =
        if (contextDeferred.isCompleted) contextDeferred.getCompleted() else null

    fun clearForTest() {
        contextDeferred = CompletableDeferred()
    }
}