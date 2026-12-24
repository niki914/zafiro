// githooks:ignore-file bare-catch 基础设施层：在此实现取消安全异常分发
package com.niki914.okia.util

import kotlinx.coroutines.CancellationException

@PublishedApi
internal expect fun rethrowIfInterrupted(e: Throwable)

public inline fun <R> runCatchingCancellable(block: () -> R): Result<R> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        rethrowIfInterrupted(e)
        Result.failure(e)
    }
}

public inline fun <T, R> T.runCatchingCancellable(block: T.() -> R): Result<R> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        rethrowIfInterrupted(e)
        Result.failure(e)
    }
}

public inline fun <T, R> Result<T>.mapCatchingCancellable(transform: (value: T) -> R): Result<R> {
    return when {
        isSuccess -> runCatchingCancellable { transform(getOrThrow()) }
        else -> Result.failure(exceptionOrNull()!!)
    }
}

public inline fun <R> tryOrNull(block: () -> R): R? {
    return try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        rethrowIfInterrupted(e)
        null
    }
}

public inline fun <R> tryOrDefault(default: R, block: () -> R): R {
    return try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        rethrowIfInterrupted(e)
        default
    }
}

public inline fun tryIgnore(block: () -> Unit) {
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        rethrowIfInterrupted(e)
    }
}
