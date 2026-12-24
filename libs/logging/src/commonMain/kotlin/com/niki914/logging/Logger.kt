package com.niki914.logging

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalAtomicApi::class)
object Logger {

    var level: Level = Level.DEBUG

    // WHY: 未注册时按 debug 构建处理，进程入口漏接线时日志不被静默吞掉
    private var isDebugProvider: () -> Boolean = { true }

    private val scopes = AtomicReference<Set<String>>(emptySet())
    private var backend: Backend = defaultBackend

    fun setDebugProvider(provider: () -> Boolean) {
        isDebugProvider = provider
    }

    // WHY: 整体替换语义，未调用 install 时使用平台默认后端
    fun install(backend: Backend) {
        this.backend = backend
    }

    // WHY: scope 规则为精确 TAG 或尾部 * 的前缀匹配，空集合表示全部放行
    fun enableScope(scope: String) {
        // WHY: immutable snapshot replaced via CAS keeps readers lock-free on every platform
        while (true) {
            val current = scopes.load()
            if (scope in current) return
            if (scopes.compareAndSet(current, current + scope)) return
        }
    }

    fun disableScope(scope: String) {
        while (true) {
            val current = scopes.load()
            if (scope !in current) return
            if (scopes.compareAndSet(current, current - scope)) return
        }
    }

    fun clearScopes() {
        scopes.store(emptySet())
    }

    fun v(tag: String, msg: String) {
        if (!isDebugProvider()) return
        log(Level.VERBOSE, tag, msg, null)
    }

    fun d(tag: String, msg: String, logInRelease: Boolean = false) {
        if (!logInRelease && !isDebugProvider()) return
        log(Level.DEBUG, tag, msg, null)
    }

    fun i(tag: String, msg: String) {
        log(Level.INFO, tag, msg, null)
    }

    fun w(tag: String, msg: String) {
        log(Level.WARN, tag, msg, null)
    }

    fun w(tag: String, msg: String, t: Throwable) {
        log(Level.WARN, tag, msg, t)
    }

    fun e(tag: String, msg: String) {
        log(Level.ERROR, tag, msg, null)
    }

    fun e(tag: String, msg: String, t: Throwable) {
        log(Level.ERROR, tag, msg, t)
    }

    private fun log(level: Level, tag: String, msg: String, throwable: Throwable?) {
        if (level.priority < this.level.priority) return
        if (!scopeAllowed(tag)) return
        backend.emit(level, tag, msg, throwable)
    }

    private fun scopeAllowed(tag: String): Boolean {
        val snapshot = scopes.load()
        if (snapshot.isEmpty()) return true
        return snapshot.any { scope ->
            if (scope.endsWith("*")) {
                tag.startsWith(scope.dropLast(1))
            } else {
                tag == scope
            }
        }
    }
}
