// WHY: 保护 executeOnce 在命令抛错或调用方取消时仍关闭会话，否则每次打开应用都会残留一个终端进程
package com.niki914.zafiro.chat

import com.niki914.libterm.OpenResult
import com.niki914.libterm.SshOpenOptions
import com.niki914.libterm.TerminalIdentity
import com.niki914.libterm.runtime.CommandResult
import com.niki914.libterm.runtime.TermResult
import com.niki914.libterm.runtime.TerminalTextChunk
import com.niki914.zafiro.chat.agentic.shell.TerminalCommandOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalRuntimePort
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPort
import com.niki914.zafiro.chat.util.SilentLoggerRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test

class TerminalSessionPoolExecuteOnceTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    @After
    fun tearDown() = runTest {
        TerminalSessionPool.closeAll()
    }

    @Test
    fun closesSessionWhenCommandThrows() = runTest {
        val session = ThrowingSession(IllegalStateException("boom"))
        install(session).use {
            val outcome = TerminalSessionPool.executeOnce("shizuku", "am start", 1_000L)

            assertTrue(outcome is TerminalCommandOutcome.UnexpectedError)
            assertTrue(session.closed)
        }
    }

    @Test
    fun closesSessionWhenCallerIsCancelled() = runTest {
        val session = ThrowingSession(CancellationException("stopped"))
        install(session).use {
            try {
                TerminalSessionPool.executeOnce("shizuku", "am start", 1_000L)
                fail("Expected cancellation to propagate")
            } catch (_: CancellationException) {
                assertTrue(session.closed)
            }
        }
    }

    private fun install(session: ThrowingSession): AutoCloseable =
        TerminalSessionPool.installRuntimePortFactoryForTest { SingleSessionRuntime(session) }

    private class SingleSessionRuntime(private val session: ThrowingSession) : TerminalRuntimePort {
        override suspend fun open(
            identity: TerminalIdentity,
            cwd: String?,
            sshOptions: SshOpenOptions?,
        ): OpenResult<TerminalSessionPort> = OpenResult.Success(session)

        override suspend fun close(sessionId: String) = Unit

        override suspend fun closeAll(): Int = 0
    }

    private class ThrowingSession(private val error: Throwable) : TerminalSessionPort {
        override val id: String = "runtime-1"
        override val stream: Flow<TerminalTextChunk> = emptyFlow()
        var closed = false

        override suspend fun exec(command: String, timeoutMillis: Long): TermResult<CommandResult> = throw error

        override suspend fun write(text: String) = Unit

        override suspend fun close() {
            closed = true
        }
    }
}
