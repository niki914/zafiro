package com.niki914.libterm.internal

internal actual class SimpleLock {
    private val lock = Any()

    actual fun <T> withLock(block: () -> T): T = synchronized(lock, block)
}
