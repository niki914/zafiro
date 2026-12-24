package com.niki914.logging

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import platform.Foundation.NSLock
import platform.posix.dlsym
import zafiro.oslog.OS_LOG_TYPE_DEBUG
import zafiro.oslog.OS_LOG_TYPE_ERROR
import zafiro.oslog.OS_LOG_TYPE_INFO
import zafiro.oslog._os_log_create
import zafiro.oslog._os_log_internal
import zafiro.oslog.os_log_t
import zafiro.oslog.os_log_type_t

@OptIn(ExperimentalForeignApi::class)
class OSLogBackend(private val subsystem: String = "com.niki914.zafiro") : Backend {

    // WHY: dso 必须是本镜像内 & __dso_handle 的地址（系统头宏的约定），传 NULL 会在 _os_log_internal 里崩；cinterop 不暴露该全局变量，用 dlsym 在运行时取同一地址
    private val dso: COpaquePointer? = dlsym(null, "__dso_handle")

    private val lock = NSLock()
    private val logs = mutableMapOf<String, os_log_t>()

    override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) {
        val type: os_log_type_t = when (level) {
            Level.VERBOSE, Level.DEBUG -> OS_LOG_TYPE_DEBUG.toUByte()
            Level.INFO -> OS_LOG_TYPE_INFO.toUByte()
            Level.WARN, Level.ERROR -> OS_LOG_TYPE_ERROR.toUByte()
        }
        val full = msg + (throwable?.let { "\n${it.stackTraceToString()}" } ?: "")
        val dso = dso ?: return
        val log = lock.withLog(tag) ?: return
        memScoped {
            _os_log_internal(dso, log, type, "%{public}s", full.cstr)
        }
    }

    private fun NSLock.withLog(tag: String): os_log_t? {
        lock()
        try {
            val dso = dso ?: return null
            return logs[tag] ?: _os_log_create(dso, subsystem, tag)?.also { logs[tag] = it }
        } finally {
            unlock()
        }
    }
}
