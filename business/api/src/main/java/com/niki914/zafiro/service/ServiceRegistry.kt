package com.niki914.zafiro.service

import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass

// WHY: keyed by interface KClass per process; host process registers its own Binder proxy implementation.
object ServiceRegistry {
    private val services = ConcurrentHashMap<KClass<*>, Any>()

    fun install(type: KClass<*>, service: Any) {
        services[type] = service
    }

    fun find(type: KClass<*>): Any? = services[type]

    fun clearForTest() {
        services.clear()
    }
}

inline fun <reified T : Any> installService(service: T) {
    ServiceRegistry.install(T::class, service)
}

inline fun <reified T : Any> requireService(): T =
    ServiceRegistry.find(T::class) as? T
        ?: error("Service ${T::class.qualifiedName} is not installed")

inline fun <reified T : Any> findService(): T? =
    ServiceRegistry.find(T::class) as? T
