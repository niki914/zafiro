// WHY: 保护：手写 cinterop 变参调用（_os_log_internal + %{public}s）改坏时编译能过、运行时崩进程或 UB，只有真调用一次能拦住
// githooks:ignore-file log-tag smoke 用例需任意 TAG 字面量
package com.niki914.logging

import kotlin.test.Test

class OSLogBackendTest {

    @Test
    fun emitsAllLevelsWithoutThrowing() {
        val backend = OSLogBackend()
        backend.emit(Level.VERBOSE, "Smoke", "v", null)
        backend.emit(Level.DEBUG, "Smoke", "d", null)
        backend.emit(Level.INFO, "Smoke", "i", null)
        backend.emit(Level.WARN, "Smoke", "w", null)
        backend.emit(Level.ERROR, "Smoke", "e", IllegalStateException("boom"))
    }

}
