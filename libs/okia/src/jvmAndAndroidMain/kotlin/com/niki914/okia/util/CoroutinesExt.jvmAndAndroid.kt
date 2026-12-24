package com.niki914.okia.util

@PublishedApi
internal actual fun rethrowIfInterrupted(e: Throwable) {
    if (e is InterruptedException) {
        Thread.currentThread().interrupt()
        throw e
    }
}
