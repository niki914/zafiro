package com.niki914.libterm.internal

internal expect class SimpleLock() {
    fun <T> withLock(block: () -> T): T
}
