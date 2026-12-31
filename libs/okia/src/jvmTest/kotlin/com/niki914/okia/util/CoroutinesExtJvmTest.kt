// githooks:ignore-file bare-catch 单测：在此断言异常抛出与捕获
// WHY: 保护：JVM/Android 平台下 runCatchingCancellable 遇到 InterruptedException 时不吞异常且恢复线程中断位
package com.niki914.okia.util

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

class CoroutinesExtJvmTest {

    @Test
    fun runCatchingCancellable_rethrowsInterruptedExceptionAndRestoresInterruptStatus() {
        // WHY: clear pre-existing interrupt flag before asserting runCatchingCancellable restores it.
        Thread.interrupted()
        try {
            runCatchingCancellable {
                throw InterruptedException("thread interrupted")
            }
            fail("Expected InterruptedException was not thrown")
        } catch (e: Throwable) {
            assertTrue(e is InterruptedException)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            // WHY: clear thread interrupt flag after test so subsequent tests on this thread are unaffected.
            Thread.interrupted()
        }
    }
}
