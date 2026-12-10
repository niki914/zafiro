// WHY: 保护：死循环超时/协程取消/close() 毫秒级打断与内存上限不崩溃
package com.niki914.codemode

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CodeModeSafetyTest {
    @Test
    fun interruptsInfiniteLoopOnTimeout() = runBlocking {
        val sandbox = CodeModeSandbox()
        try {
            val result = withTimeout(5_000) {
                sandbox.execute(
                    "while (true) {}",
                    CodeModeExecuteOptions(timeoutMs = 150),
                )
            }
            val failure = assertIs<CodeModeResult.Failure>(result)
            assertEquals(CodeModeErrorKind.TIMEOUT, failure.error.kind)
        } finally {
            sandbox.close()
        }
    }

    @Test
    fun interruptsInfiniteLoopOnExternalCoroutineCancellation() = runBlocking {
        val sandbox = CodeModeSandbox()
        try {
            var caughtCancellation = false
            val job = launch(Dispatchers.Default) {
                try {
                    sandbox.execute("while (true) {}")
                } catch (_: CancellationException) {
                    caughtCancellation = true
                }
            }
            delay(80)
            withTimeout(5_000) {
                job.cancelAndJoin()
            }
            assertTrue(caughtCancellation)
        } finally {
            sandbox.close()
        }
    }

    @Test
    fun abortsInFlightExecutionWhenSandboxClosed() = runBlocking {
        val sandbox = CodeModeSandbox()
        val deferred = async(Dispatchers.Default) {
            sandbox.execute("while (true) {}")
        }
        delay(80)
        withTimeout(5_000) {
            sandbox.close()
            val result = deferred.await()
            val failure = assertIs<CodeModeResult.Failure>(result)
            assertEquals(CodeModeErrorKind.ABORTED, failure.error.kind)
        }
    }

    @Test
    fun failsSafelyWhenMemoryLimitExceeded() = runBlocking {
        val sandbox = CodeModeSandbox(
            config = CodeModeSandboxConfig(memoryLimitBytes = 4L * 1024L * 1024L),
        )
        try {
            val result = withTimeout(5_000) {
                sandbox.execute("const a = []; while (true) { a.push(new Array(10000).fill(1)); }")
            }
            val failure = assertIs<CodeModeResult.Failure>(result)
            assertEquals(CodeModeErrorKind.SCRIPT, failure.error.kind)
            assertTrue(failure.error.message.contains("memory", ignoreCase = true))
        } finally {
            sandbox.close()
        }
    }
}
