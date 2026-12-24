package com.niki914.logging

class TeeBackend(private vararg val backends: Backend) : Backend {
    override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) {
        backends.forEach { it.emit(level, tag, msg, throwable) }
    }
}
