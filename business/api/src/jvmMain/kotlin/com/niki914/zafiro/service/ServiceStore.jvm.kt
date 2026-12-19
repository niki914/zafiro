package com.niki914.zafiro.service

import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass

internal actual object ServiceStore {
    private val services = ConcurrentHashMap<KClass<*>, Any>()

    actual fun put(type: KClass<*>, service: Any) {
        services[type] = service
    }

    actual fun find(type: KClass<*>): Any? = services[type]

    actual fun clear() {
        services.clear()
    }
}
