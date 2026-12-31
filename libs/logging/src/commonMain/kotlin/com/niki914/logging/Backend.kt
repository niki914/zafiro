package com.niki914.logging

interface Backend {
    fun emit(level: Level, tag: String, msg: String, throwable: Throwable?)
}
