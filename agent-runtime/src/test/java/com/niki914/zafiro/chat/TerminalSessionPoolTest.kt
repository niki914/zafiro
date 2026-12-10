package com.niki914.zafiro.chat

import com.niki914.libterm.OpenResult
import com.niki914.libterm.OutputStream
import com.niki914.libterm.SshAuth
import com.niki914.libterm.SshHostKeyPolicy
import com.niki914.libterm.SshOpenOptions
import com.niki914.libterm.TerminalBytes
import com.niki914.libterm.TerminalIdentity
import com.niki914.libterm.runtime.CommandResult
import com.niki914.libterm.runtime.TermResult
import com.niki914.libterm.runtime.TerminalTextChunk
import com.niki914.zafiro.chat.agentic.AgentTenantContext
import com.niki914.zafiro.chat.agentic.shell.SessionRegistry
import com.niki914.zafiro.chat.agentic.shell.TerminalAsyncStartOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalCloseOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalCommandOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalInteractiveReadOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalOpenOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalReadMode
import com.niki914.zafiro.chat.agentic.shell.TerminalReadOutcome
import com.niki914.zafiro.chat.agentic.shell.TerminalRuntimePort
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPool
import com.niki914.zafiro.chat.agentic.shell.TerminalSessionPort
import com.niki914.zafiro.chat.util.SilentLoggerRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TerminalSessionPoolTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    @After
    fun tearDown() {
        runTest {
            TerminalSessionPool.closeAll()
        }
        SessionRegistry.clear()
    }

    @Test
    fun interactiveReadsPreserveStdoutStderrArrivalOrder() = runTest {
        // WHY: stdout and stderr must share a single arrival-ordered stream; separate buffers corrupt interleaved offsets.
        val chunks = MutableSharedFlow<TerminalTextChunk>(extraBufferCapacity = 64)
        val fakeRuntime = FakeTerminalRuntime().apply { streamForNextOpen = chunks }
        installFakeRuntime(fakeRuntime).use {
            installHandles("a1b2").use {
                val outcome = TerminalSessionPool.open(identity = "user", collectOutput = true)
                assertTrue(outcome is TerminalOpenOutcome.Success)
                val session = (outcome as TerminalOpenOutcome.Success).session

                chunks.tryEmit(TerminalTextChunk(OutputStream.STDOUT, "out1\n", 0L))
                chunks.tryEmit(TerminalTextChunk(OutputStream.STDERR, "err1\n", 1L))
                chunks.tryEmit(TerminalTextChunk(OutputStream.STDOUT, "out2\n", 2L))

                // WHY: collection runs on the pool's IO scope outside runTest virtual time, so poll until caught up.
                val deadline = System.currentTimeMillis() + 2_000L
                var text: String? = null
                while (System.currentTimeMillis() < deadline) {
                    val read = TerminalSessionPool.readInteractive(
                        session = session,
                        mode = TerminalReadMode.SNAPSHOT,
                        maxBytes = Int.MAX_VALUE,
                    )
                    if (read is TerminalInteractiveReadOutcome.Success && read.sequence >= 3L) {
                        text = read.text
                        break
                    }
                    Thread.sleep(5L)
                }
                assertEquals("out1\nerr1\nout2\n", text)
            }
        }
    }

    @Test
    fun openRejectsUnknownIdentityBeforeRuntimeInitialization() = runTest {
        val outcome = TerminalSessionPool.open(identity = "foobar")

        assertTrue(outcome is TerminalOpenOutcome.InvalidRequest)
        assertEquals(
            "Field 'identity' must be one of user, root, shizuku.",
            (outcome as TerminalOpenOutcome.InvalidRequest).message,
        )
    }

    @Test
    fun executeBlockingReturnsSessionNotFoundWithoutOpeningRuntime() = runTest {
        val outcome = TerminalSessionPool.executeBlocking(
            session = "user",
            command = "pwd",
            timeoutMs = 1_000L,
        )

        assertTrue(outcome is TerminalCommandOutcome.SessionNotFound)
    }

    @Test
    fun startAsyncReturnsSessionNotFoundWithoutOpeningRuntime() = runTest {
        val outcome = TerminalSessionPool.startAsync(
            session = "user",
            command = "sleep 10",
            timeoutMs = 1_000L,
        )

        assertEquals(TerminalAsyncStartOutcome.SessionNotFound("user"), outcome)
    }

    @Test
    fun readSessionReturnsSessionNotFoundWithoutOpeningRuntime() = runTest {
        val outcome = TerminalSessionPool.readSession(session = "user")

        assertEquals(TerminalReadOutcome.SessionNotFound("user"), outcome)
    }

    @Test
    fun closeIsIdempotentForMissingSession() = runTest {
        val outcome = TerminalSessionPool.close(session = "user")

        assertEquals(TerminalCloseOutcome.Closed, outcome)
    }

    @Test
    fun closeAllClearsPendingNotifications() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001", "b002").use {
                TerminalSessionPool.open(identity = "user")
                TerminalSessionPool.startAsync(
                    session = "a001", command = "echo done", timeoutMs = 1_000L,
                    notifyOnComplete = true,
                )
                waitForAsyncCompletion("a001")
                Thread.sleep(20)
                assertTrue(TerminalSessionPool.drainPendingNotifications().isNotEmpty())

                TerminalSessionPool.open(identity = "user")
                TerminalSessionPool.startAsync(
                    session = "b002", command = "echo done", timeoutMs = 1_000L,
                    notifyOnComplete = true,
                )
                waitForAsyncCompletion("b002")
                Thread.sleep(20)

                TerminalSessionPool.closeAll()
                assertTrue(
                    "Notifications cleared by closeAll",
                    TerminalSessionPool.drainPendingNotifications().isEmpty()
                )
            }
        }
    }

    @Test
    fun openCreatesDistinctShortHandlesForSameIdentity() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a3f9", "b401").use {
                val first = TerminalSessionPool.open(identity = "user")
                val second = TerminalSessionPool.open(identity = "user")

                assertTrue(first is TerminalOpenOutcome.Success)
                assertTrue(second is TerminalOpenOutcome.Success)
                val firstSuccess = first as TerminalOpenOutcome.Success
                val secondSuccess = second as TerminalOpenOutcome.Success
                assertEquals("a3f9", firstSuccess.session)
                assertEquals("b401", secondSuccess.session)
                assertNotEquals(firstSuccess.session, secondSuccess.session)
                assertTrue(
                    TerminalSessionPool.publicHandleRegexForTest().matches(firstSuccess.session)
                )
                assertTrue(
                    TerminalSessionPool.publicHandleRegexForTest().matches(secondSuccess.session)
                )
                assertEquals("user", firstSuccess.identity)
                assertEquals("user", secondSuccess.identity)
                assertEquals(2, fakeRuntime.openedSessions.size)
            }
        }
    }

    @Test
    fun openRetriesWhenGeneratedHandleCollides() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a3f9", "a3f9", "b401").use {
                val first = TerminalSessionPool.open(identity = "user")
                val second = TerminalSessionPool.open(identity = "root")

                assertEquals("a3f9", (first as TerminalOpenOutcome.Success).session)
                val secondSuccess = second as TerminalOpenOutcome.Success
                assertEquals("b401", secondSuccess.session)
                assertEquals("root", secondSuccess.identity)
                assertEquals(2, fakeRuntime.openedSessions.size)
            }
        }
    }

    @Test
    fun openMapsShizukuIdentityIntoRuntime() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a3f9").use {
                val outcome = TerminalSessionPool.open(identity = "shizuku")

                val success = outcome as TerminalOpenOutcome.Success
                assertEquals("a3f9", success.session)
                assertEquals("shizuku", success.identity)
                assertEquals(listOf(TerminalIdentity.Shizuku), fakeRuntime.openedIdentities)
            }
        }
    }

    @Test
    fun openSshUsesSshIdentityAndOptions() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a3f9").use {
                val outcome = TerminalSessionPool.openSsh(
                    options = SshOpenOptions(
                        host = "example.com",
                        port = 2222,
                        username = "alice",
                        auth = SshAuth.Password("secret"),
                        hostKeyPolicy = SshHostKeyPolicy.KnownHostsFile(
                            path = "/data/local/tmp/known_hosts",
                            strict = false,
                        ),
                        connectTimeoutMillis = 1234,
                        serverAliveIntervalMillis = 5678,
                        serverAliveCountMax = 7,
                    ),
                    cwd = "/tmp",
                )

                val success = outcome as TerminalOpenOutcome.Success
                assertEquals("a3f9", success.session)
                assertEquals("ssh", success.identity)
                assertEquals(listOf(TerminalIdentity.Ssh), fakeRuntime.openedIdentities)
                assertEquals(
                    SshOpenOptions(
                        host = "example.com",
                        port = 2222,
                        username = "alice",
                        auth = SshAuth.Password("secret"),
                        hostKeyPolicy = SshHostKeyPolicy.KnownHostsFile(
                            path = "/data/local/tmp/known_hosts",
                            strict = false,
                        ),
                        connectTimeoutMillis = 1234,
                        serverAliveIntervalMillis = 5678,
                        serverAliveCountMax = 7,
                    ),
                    fakeRuntime.openedSshOptions.single(),
                )
                assertEquals(listOf("/tmp"), fakeRuntime.openedCwds)
            }
        }
    }

    @Test
    fun executeBlockingKeepsSessionsIsolatedByHandle() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a3f9", "b401").use {
                TerminalSessionPool.open(identity = "user")
                TerminalSessionPool.open(identity = "user")
                fakeRuntime.openedSessions[0].nextResult = commandResult(stdout = "first")
                fakeRuntime.openedSessions[1].nextResult = commandResult(stdout = "second")

                val first = TerminalSessionPool.executeBlocking(
                    session = "a3f9",
                    command = "echo first",
                    timeoutMs = 1_000L,
                )
                val second = TerminalSessionPool.executeBlocking(
                    session = "b401",
                    command = "echo second",
                    timeoutMs = 1_000L,
                )

                val firstSuccess = first as TerminalCommandOutcome.Success
                val secondSuccess = second as TerminalCommandOutcome.Success
                assertEquals("a3f9", firstSuccess.session)
                assertEquals("b401", secondSuccess.session)
                assertEquals("first", firstSuccess.result.stdoutText())
                assertEquals("second", secondSuccess.result.stdoutText())
                assertEquals(listOf("echo first"), fakeRuntime.openedSessions[0].commands)
                assertEquals(listOf("echo second"), fakeRuntime.openedSessions[1].commands)
            }
        }
    }

    @Test
    fun closeRemovesOnlyRequestedHandle() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a3f9", "b401").use {
                TerminalSessionPool.open(identity = "user")
                TerminalSessionPool.open(identity = "user")

                val closeOutcome = TerminalSessionPool.close(session = "a3f9")
                val closedExec = TerminalSessionPool.executeBlocking(
                    session = "a3f9",
                    command = "pwd",
                    timeoutMs = 1_000L,
                )
                val remainingExec = TerminalSessionPool.executeBlocking(
                    session = "b401",
                    command = "pwd",
                    timeoutMs = 1_000L,
                )

                assertEquals(TerminalCloseOutcome.Closed, closeOutcome)
                assertEquals(TerminalCommandOutcome.SessionNotFound("a3f9"), closedExec)
                assertTrue(remainingExec is TerminalCommandOutcome.Success)
                assertTrue(fakeRuntime.openedSessions[0].closed)
                assertTrue(!fakeRuntime.openedSessions[1].closed)
            }
        }
    }

    @Test
    fun closeAllClearsAllGeneratedHandles() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a3f9", "b401").use {
                TerminalSessionPool.open(identity = "user")
                TerminalSessionPool.open(identity = "root")

                val outcome = TerminalSessionPool.closeAll()
                val first = TerminalSessionPool.executeBlocking(
                    session = "a3f9",
                    command = "pwd",
                    timeoutMs = 1_000L,
                )
                val second = TerminalSessionPool.executeBlocking(
                    session = "b401",
                    command = "pwd",
                    timeoutMs = 1_000L,
                )

                assertEquals(2, outcome.closedCount)
                assertEquals(TerminalCommandOutcome.SessionNotFound("a3f9"), first)
                assertEquals(TerminalCommandOutcome.SessionNotFound("b401"), second)
                assertEquals(1, fakeRuntime.closeAllCount)
            }
        }
    }

    @Test
    fun startAsync_invokeOnCompletionReleasesMutex_allowsExecuteBlocking() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001").use {
                TerminalSessionPool.open(identity = "user")
                TerminalSessionPool.startAsync(
                    session = "a001", command = "echo done", timeoutMs = 1_000L,
                )
                waitForAsyncCompletion("a001")

                var result: Any? = null
                repeat(100) {
                    result = TerminalSessionPool.executeBlocking(
                        session = "a001", command = "echo next", timeoutMs = 1_000L,
                    )
                    if (result is TerminalCommandOutcome.Success) return@repeat
                }
                assertTrue(
                    "Mutex released for blocking: $result",
                    result is TerminalCommandOutcome.Success
                )
            }
        }
    }

    @Test
    fun startAsync_notifyOnComplete_enqueuesAndDrainsNotification() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001").use {
                TerminalSessionPool.open(identity = "user")
                TerminalSessionPool.startAsync(
                    session = "a001", command = "echo done", timeoutMs = 1_000L,
                    notifyOnComplete = true,
                )
                waitForAsyncCompletion("a001")
                // WHY: invokeOnCompletion runs on Dispatchers.IO, so wait briefly for notification enqueuing.
                Thread.sleep(20)

                val firstDrain = TerminalSessionPool.drainPendingNotifications()
                assertTrue("Notification enqueued", firstDrain.isNotEmpty())
                assertTrue(firstDrain.single().contains("[IMPORTANT: Background process a001"))

                val secondDrain = TerminalSessionPool.drainPendingNotifications()
                assertTrue("Second drain empty", secondDrain.isEmpty())
            }
        }
    }

    @Test
    fun readSession_asyncCompletedWithTimeout_returnsTimedOut() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001").use {
                TerminalSessionPool.open(identity = "user")
                fakeRuntime.openedSessions.single().nextResult = commandResult(
                    stdout = "partial", timedOut = true,
                )
                TerminalSessionPool.startAsync(
                    session = "a001", command = "sleep 999", timeoutMs = 1_000L,
                )
                waitForAsyncCompletion("a001")

                val outcome = TerminalSessionPool.readSession("a001")
                assertTrue(outcome is TerminalReadOutcome.TimedOut)
                assertEquals("partial", (outcome as TerminalReadOutcome.TimedOut).output)
            }
        }
    }

    @Test
    fun readSession_mergesStdoutAndStderr() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001").use {
                TerminalSessionPool.open(identity = "user")
                fakeRuntime.openedSessions.single().nextResult = commandResult(
                    stdout = "hello", stderr = "world",
                )
                TerminalSessionPool.startAsync(
                    session = "a001", command = "echo test", timeoutMs = 1_000L,
                )
                waitForAsyncCompletion("a001")

                val outcome = TerminalSessionPool.readSession("a001")
                assertTrue(outcome is TerminalReadOutcome.Exited)
                assertTrue((outcome as TerminalReadOutcome.Exited).output.contains("hello"))
                assertTrue(outcome.output.contains("world"))
            }
        }
    }

    @Test
    fun readSession_elapsedSecondsStableAfterCompletion() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001").use {
                TerminalSessionPool.open(identity = "user")
                TerminalSessionPool.startAsync(
                    session = "a001", command = "echo done", timeoutMs = 1_000L,
                )
                waitForAsyncCompletion("a001")

                val first = TerminalSessionPool.readSession("a001") as TerminalReadOutcome.Exited
                val second = TerminalSessionPool.readSession("a001") as TerminalReadOutcome.Exited
                assertEquals(first.elapsedSeconds, second.elapsedSeconds)
            }
        }
    }

    @Test
    fun readSession_unexpectedErrorInExec_returnsCrashed() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001").use {
                TerminalSessionPool.open(identity = "user")
                fakeRuntime.openedSessions.single().throwOnExec = RuntimeException("boom")
                TerminalSessionPool.startAsync(
                    session = "a001", command = "echo test", timeoutMs = 1_000L,
                )
                waitForAsyncCompletion("a001")

                val outcome = TerminalSessionPool.readSession("a001")
                assertTrue(outcome is TerminalReadOutcome.Crashed)
                val crashed = outcome as TerminalReadOutcome.Crashed
                assertEquals("a001", crashed.session)
                assertTrue(crashed.errorMessage.contains("boom"))
                assertTrue(crashed.elapsedSeconds >= 0L)
            }
        }
    }

    @Test
    fun startAsync_unexpectedErrorWithNotifyOnComplete_enqueuesErrorNotification() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001").use {
                TerminalSessionPool.open(identity = "user")
                fakeRuntime.openedSessions.single().throwOnExec = RuntimeException("crash-boom")
                TerminalSessionPool.startAsync(
                    session = "a001", command = "echo test", timeoutMs = 1_000L,
                    notifyOnComplete = true,
                )
                waitForAsyncCompletion("a001")
                Thread.sleep(20)

                val notifications = TerminalSessionPool.drainPendingNotifications()
                assertTrue("Notification enqueued", notifications.isNotEmpty())
                assertTrue(notifications.single().contains("crash-boom"))
            }
        }
    }

    @Test
    fun tenantIsolation_preventsCrossTenantAccessAndAllowsTargetedClose() = runTest {
        val fakeRuntime = FakeTerminalRuntime()
        installFakeRuntime(fakeRuntime).use {
            installHandles("a001", "b002").use {
                kotlinx.coroutines.withContext(AgentTenantContext("tenant-1")) {
                    val outcome = TerminalSessionPool.open(identity = "user")
                    assertTrue(outcome is TerminalOpenOutcome.Success)
                    assertEquals("a001", (outcome as TerminalOpenOutcome.Success).session)
                }

                kotlinx.coroutines.withContext(AgentTenantContext("tenant-2")) {
                    val outcome = TerminalSessionPool.open(identity = "user")
                    assertTrue(outcome is TerminalOpenOutcome.Success)
                    assertEquals("b002", (outcome as TerminalOpenOutcome.Success).session)

                    val readCross = TerminalSessionPool.readSession("a001")
                    assertTrue(readCross is TerminalReadOutcome.SessionNotFound)

                    val execCross = TerminalSessionPool.executeBlocking("a001", "echo hi", 1000L)
                    assertTrue(execCross is TerminalCommandOutcome.SessionNotFound)
                }

                TerminalSessionPool.closeTenantSessions("tenant-1")

                kotlinx.coroutines.withContext(AgentTenantContext("tenant-2")) {
                    val execTenant2 = TerminalSessionPool.executeBlocking("b002", "echo ok", 1000L)
                    assertTrue(execTenant2 is TerminalCommandOutcome.Success)
                }
            }
        }
    }

    // WHY: execJob runs on Dispatchers.IO outside runTest, so poll with a wall-clock timeout and yield between checks.
    // WHY: tolerate both Running and NotBackground during job registration/cleanup boundaries.
    private suspend fun waitForAsyncCompletion(session: String) {
        val deadline = System.currentTimeMillis() + ASYNC_WAIT_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            when (TerminalSessionPool.readSession(session)) {
                is TerminalReadOutcome.Exited,
                is TerminalReadOutcome.TimedOut,
                is TerminalReadOutcome.Crashed -> return

                is TerminalReadOutcome.Running,
                is TerminalReadOutcome.NotBackground -> Thread.sleep(ASYNC_POLL_INTERVAL_MS)

                else -> throw AssertionError("Unexpected read outcome for $session")
            }
        }
        throw AssertionError(
            "Async task on $session did not complete within ${ASYNC_WAIT_TIMEOUT_MS}ms"
        )
    }

    private fun installFakeRuntime(fakeRuntime: FakeTerminalRuntime): AutoCloseable {
        return TerminalSessionPool.installRuntimePortFactoryForTest { fakeRuntime }
    }

    private fun installHandles(vararg handles: String): AutoCloseable {
        val iterator = handles.iterator()
        return TerminalSessionPool.installHandleGeneratorForTest {
            check(iterator.hasNext()) { "No fake terminal handles left." }
            iterator.next()
        }
    }

    private class FakeTerminalRuntime : TerminalRuntimePort {
        val openedSessions = mutableListOf<FakeTerminalSession>()
        val openedIdentities = mutableListOf<TerminalIdentity>()
        val openedSshOptions = mutableListOf<SshOpenOptions?>()
        val openedCwds = mutableListOf<String?>()
        var closeAllCount = 0

        var streamForNextOpen: Flow<TerminalTextChunk>? = null

        override suspend fun open(
            identity: TerminalIdentity,
            cwd: String?,
            sshOptions: SshOpenOptions?,
        ): OpenResult<TerminalSessionPort> {
            openedIdentities.add(identity)
            openedSshOptions.add(sshOptions)
            openedCwds.add(cwd)
            val session = FakeTerminalSession(
                id = "runtime-${openedSessions.size + 1}",
                streamOverride = streamForNextOpen,
            )
            streamForNextOpen = null
            openedSessions.add(session)
            return OpenResult.Success(session)
        }

        override suspend fun close(sessionId: String) = Unit

        override suspend fun closeAll(): Int {
            closeAllCount++
            openedSessions.forEach { it.closed = true }
            return openedSessions.size
        }
    }

    private class FakeTerminalSession(
        override val id: String,
        streamOverride: Flow<TerminalTextChunk>? = null,
    ) : TerminalSessionPort {
        override val stream: Flow<TerminalTextChunk> = streamOverride ?: emptyFlow()
        val commands = mutableListOf<String>()
        var nextResult: CommandResult = commandResult()
        var closed = false
        var throwOnExec: Throwable? = null

        override suspend fun exec(command: String, timeoutMillis: Long): TermResult<CommandResult> {
            commands.add(command)
            throwOnExec?.let { throw it }
            return TermResult.Success(nextResult)
        }

        override suspend fun write(text: String) = Unit

        override suspend fun close() {
            closed = true
        }
    }

    private companion object {
        const val ASYNC_WAIT_TIMEOUT_MS = 5_000L
        const val ASYNC_POLL_INTERVAL_MS = 5L

        fun commandResult(
            stdout: String = "",
            stderr: String = "",
            exitCode: Int? = 0,
            timedOut: Boolean = false,
        ): CommandResult {
            return CommandResult(
                command = "cmd",
                stdout = TerminalBytes.of(stdout.encodeToByteArray()),
                stderr = TerminalBytes.of(stderr.encodeToByteArray()),
                exitCode = exitCode,
                timedOut = timedOut,
            )
        }

        fun CommandResult.stdoutText(): String = stdout.toByteArray().decodeToString()
    }
}
