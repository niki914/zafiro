package com.niki914.zafiro.service

import kotlin.reflect.KClass

// WHY: keyed by interface KClass per process; host process registers its own Binder proxy implementation.
object ServiceRegistry {
    fun install(type: KClass<*>, service: Any) {
        ServiceStore.put(type, service)
    }

    fun find(type: KClass<*>): Any? = ServiceStore.find(type)

    fun clearForTest() {
        ServiceStore.clear()
    }
}

inline fun <reified T : Any> installService(service: T) {
    ServiceRegistry.install(T::class, service)
}

inline fun <reified T : Any> requireService(): T =
    ServiceRegistry.find(T::class) as? T
        ?: error("Service ${T::class} is not installed")

inline fun <reified T : Any> findService(): T? =
    ServiceRegistry.find(T::class) as? T
