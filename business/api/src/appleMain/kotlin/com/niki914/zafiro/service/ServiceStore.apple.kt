package com.niki914.zafiro.service

import kotlin.reflect.KClass
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import platform.posix.malloc
import platform.posix.pthread_mutex_init
import platform.posix.pthread_mutex_lock
import platform.posix.pthread_mutex_t
import platform.posix.pthread_mutex_unlock

@OptIn(ExperimentalForeignApi::class)
internal actual object ServiceStore {
    // WHY: pthread mutex instead of a CAS snapshot: concurrent CAS map-copy churn segfaults intermittently under Kotlin/Native (seen in ServiceRegistryTest); critical sections are tiny map operations.
    private val lock = malloc(sizeOf<pthread_mutex_t>().toULong())?.reinterpret<pthread_mutex_t>()
        ?: error("failed to allocate pthread_mutex_t")
    private val services = mutableMapOf<KClass<*>, Any>()

    init {
        pthread_mutex_init(lock, null)
    }

    actual fun put(type: KClass<*>, service: Any) {
        pthread_mutex_lock(lock)
        try {
            services[type] = service
        } finally {
            pthread_mutex_unlock(lock)
        }
    }

    actual fun find(type: KClass<*>): Any? {
        pthread_mutex_lock(lock)
        try {
            return services[type]
        } finally {
            pthread_mutex_unlock(lock)
        }
    }

    actual fun clear() {
        pthread_mutex_lock(lock)
        try {
            services.clear()
        } finally {
            pthread_mutex_unlock(lock)
        }
    }
}
