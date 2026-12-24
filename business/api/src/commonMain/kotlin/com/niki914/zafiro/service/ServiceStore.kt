package com.niki914.zafiro.service

import kotlin.reflect.KClass

internal expect object ServiceStore {
    fun put(type: KClass<*>, service: Any)
    fun find(type: KClass<*>): Any?
    fun clear()
}
