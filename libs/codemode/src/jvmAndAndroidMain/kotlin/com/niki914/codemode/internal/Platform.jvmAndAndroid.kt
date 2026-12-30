package com.niki914.codemode.internal

internal actual fun rethrowIfInterrupted(throwable: Throwable) {
    if (throwable is InterruptedException) {
        Thread.currentThread().interrupt()
        throw throwable
    }
}
