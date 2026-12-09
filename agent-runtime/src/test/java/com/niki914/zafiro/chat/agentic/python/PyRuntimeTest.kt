package com.niki914.zafiro.chat.agentic.python

import android.os.IBinder
import com.niki914.zafiro.chat.util.SilentLoggerRule
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

// WHY: uses runBlocking instead of runTest because timeout paths rely on withTimeout cancelling real blocking threads.
class PyRuntimeTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    private class FakeWorker : IPythonWorkerService {
        override fun asBinder(): IBinder = error("not used in tests")

        var execResult: PyExecResult = PyExecResult(PyExecResult.Status.OK, null, "ok")
        var execBlockMs: Long = 0L
        var pingBlockMs: Long = 0L
        var pingCalls = 0
        var killed = false
        var killCount = 0
        var execCalls = 0

        override fun exec(code: String?, timeoutMs: Long): PyExecResult {
            execCalls++
            if (execBlockMs > 0) Thread.sleep(execBlockMs)
            return execResult
        }

        override fun ping(): String? {
            // WHY: only the first ping blocks so the post-reconnect retry succeeds as a fresh worker.
            val block = if (pingCalls++ == 0) pingBlockMs else 0L
            if (block > 0) Thread.sleep(block)
            return "0"
        }

        override fun kill() {
            killed = true
            killCount++
        }
    }

    @After
    fun tearDown() {
        PyRuntime.resetForTest()
    }

    @Test
    fun `exec normal path returns worker result`() = runBlocking {
        val fake = FakeWorker().also { PyRuntime.testService = it }

        val result = PyRuntime.exec("print('hi')", 30_000L)

        assertEquals("ok", result.output)
        assertEquals(1, fake.execCalls)
        assertFalse(fake.killed)
    }

    @Test
    fun `exec normal timeout returns TimeoutError text without killing`() = runBlocking {
        val fake = FakeWorker().also { PyRuntime.testService = it }
        fake.execResult = PyExecResult(
            PyExecResult.Status.TIMEOUT, null,
            "Execution timed out after 30s\n\nPartial output:\n"
        )

        val result = PyRuntime.exec("import time; time.sleep(999)", 30_000L)

        assertTrue(result.output.contains("timed out after"))
        assertTrue(result.timedOut)
        assertFalse(fake.killed)
    }

    @Test
    fun `exec hard-stuck interpreter kills worker and rethrows timeout`() = runBlocking {
        val fake = FakeWorker().also {
            PyRuntime.testService = it
            PyRuntime.pingTimeoutMsOverride = 200
        }
        // WHY: 10s exceeds the withTimeout wrapper (30ms + 2s grace).
        fake.execBlockMs = 10_000L

        var caught: Throwable? = null
        try {
            PyRuntime.exec("while True: pass", 30L)
        } catch (t: Throwable) {
            caught = t
        }

        assertTrue(fake.killed)
        assertTrue(caught is TimeoutCancellationException)
    }

    @Test
    fun `stuck ping kills worker then retries exec`() = runBlocking {
        val fake = FakeWorker().also {
            PyRuntime.testService = it
            PyRuntime.pingTimeoutMsOverride = 200
        }
        fake.pingBlockMs = 10_000L

        val result = PyRuntime.exec("print('hi')", 30L)

        // WHY: test mode reuses the same fake instance after kill instead of binding a new worker process.
        assertTrue(fake.killed)
        assertEquals(1, fake.execCalls)
        assertEquals("ok", result.output)
    }

    @Test
    fun `kill after reconnect still hard-stops the in-flight exec`() = runBlocking {
        // WHY: killAndReconnect must keep pythonUsed armed so a subsequent kill() still terminates the retried exec.
        val fake = FakeWorker().also {
            PyRuntime.testService = it
            PyRuntime.pingTimeoutMsOverride = 200
        }
        fake.pingBlockMs = 10_000L

        PyRuntime.exec("print('hi')", 30L)

        PyRuntime.kill()

        assertEquals(2, fake.killCount)
    }

    @Test
    fun `kill is no-op when python was never used this warm cycle`() = runBlocking {
        val fake = FakeWorker().also { PyRuntime.testService = it }

        PyRuntime.kill()

        assertFalse(fake.killed)
    }

    @Test
    fun `kill after exec hard-stops the worker`() = runBlocking {
        val fake = FakeWorker().also { PyRuntime.testService = it }
        PyRuntime.exec("print('hi')", 30_000L)
        assertFalse(fake.killed)

        PyRuntime.kill()

        assertTrue(fake.killed)
    }
}
