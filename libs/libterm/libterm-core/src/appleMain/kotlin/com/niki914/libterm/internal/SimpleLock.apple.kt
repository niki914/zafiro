// WHY: CAS spinlock instead of pthread mutex; critical sections are short field updates, re-evaluate only if contention shows in profiles.
package com.niki914.libterm.internal

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix.pthread_self
import platform.posix.pthread_t

@OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class)
internal actual class SimpleLock {
    private class Holder(val owner: pthread_t, val depth: Int)

    private val state = AtomicReference<Holder?>(null)

    actual fun <T> withLock(block: () -> T): T {
        val self = pthread_self()!!
        while (true) {
            val current = state.load()
            when {
                current == null -> {
                    if (state.compareAndSet(null, Holder(self, 1))) {
                        try {
                            return block()
                        } finally {
                            state.store(null)
                        }
                    }
                }
                current.owner == self -> {
                    if (state.compareAndSet(current, Holder(self, current.depth + 1))) {
                        try {
                            return block()
                        } finally {
                            while (true) {
                                val now = state.load()
                                val next = if (now != null && now.depth > 1) Holder(self, now.depth - 1) else null
                                if (state.compareAndSet(now, next)) break
                            }
                        }
                    }
                }
                else -> {
                    // WHY: busy spin; section holders are short field updates, no sleep syscall on the hot path
                }
            }
        }
    }
}
