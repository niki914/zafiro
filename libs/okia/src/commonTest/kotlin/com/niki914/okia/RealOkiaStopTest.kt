package com.niki914.okia

import com.niki914.okia.event.StopCause
import com.niki914.okia.fake.FakeAgentLoop
import com.niki914.okia.fake.FakeHttpEngine
import com.niki914.okia.fake.FakeProtocolMapper
import com.niki914.okia.fake.RecordingToolExecutor
import com.niki914.okia.fake.StubMcpClient
import com.niki914.okia.fake.localTool
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.loop.AgentLoop
import com.niki914.okia.loop.CompletionReason
import com.niki914.okia.loop.RealAgentLoop
import com.niki914.okia.loop.TurnResult
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.protocol.ProtocolCompatMapper
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.okia.transport.HttpEngine
import com.niki914.okia.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalAtomicApi::class)
class RealOkiaStopTest {

    private fun completed(stopReason: StopReason? = StopReason.Stop) =
        ProtocolEvent.Completed(stopReason = stopReason)

    private fun deps(
        mapper: ProtocolCompatMapper,
        loop: AgentLoop = RealAgentLoop(),
        engine: HttpEngine = FakeHttpEngine()
    ) = object : OkiaDependencies {
        override val agentLoop = loop
        override val protocolMapper = mapper
        override val mcpClient = StubMcpClient
    }

    private fun openOkia(
        mapper: ProtocolCompatMapper,
        engine: HttpEngine = FakeHttpEngine(),
        loop: AgentLoop = RealAgentLoop(),
        registry: ToolRegistry = DefaultToolRegistry(),
        hooks: List<Hooks> = emptyList(),
        idleTimeoutSeconds: Long? = null,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    ): RealOkia = RealOkia(
        dependencies = deps(mapper, loop, engine),
        restore = null,
        initialConfig = OkiaConfig.Builder().apply {
            endpoint = "https://api.test/v1"
            apiKey = "test-key"
            model = "test-model"
            httpEngine = engine
            toolRegistry = registry
            this.hooks = hooks
            this.idleTimeoutSeconds = idleTimeoutSeconds
        }.build(),
        turnScope = scope
    )

    private fun testScope(scheduler: kotlinx.coroutines.test.TestCoroutineScheduler): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))

    private class StopRecordingHooks(
        private val stopCalls: MutableList<List<ContentBlock.ToolCall>>,
        private val throwOnStop: Boolean = false
    ) : Hooks {
        override suspend fun beforeStop(calls: List<ContentBlock.ToolCall>) {
            stopCalls += calls
            if (throwOnStop) throw RuntimeException("kill hook boom")
        }
    }

    @Test
    fun stopDeliversDispatchedToolCallsToBeforeStop() = runTest {
        val registry = DefaultToolRegistry()
        val executor = RecordingToolExecutor()
        val gate = CompletableDeferred<Unit>()
        executor.onExecute = { gate.await() }
        registry.register(localTool("t1"), executor)
        val stopCalls = mutableListOf<List<ContentBlock.ToolCall>>()
        val okia = openOkia(
            FakeProtocolMapper(
                listOf(
                    listOf(
                        ProtocolEvent.ToolCallReady("c1", "t1", "{}"),
                        completed(StopReason.ToolUse)
                    )
                )
            ),
            registry = registry,
            hooks = listOf(StopRecordingHooks(stopCalls)),
            scope = testScope(testScheduler)
        )
        val sendJob = async { okia.send("hi") { } }
        runCurrent()

        okia.stop()

        assertEquals(TurnResult.Aborted(StopCause.UserStop), sendJob.await())
        assertEquals(1, stopCalls.size)
        assertEquals("t1", stopCalls.single().single().name)
        assertEquals("c1", stopCalls.single().single().id)
        okia.close()
    }

    @Test
    fun beforeStopDeliversAllDispatchedCallsAcrossToolRounds() = runTest {
        val registry = DefaultToolRegistry()
        val executor = RecordingToolExecutor()
        val gate = CompletableDeferred<Unit>()
        var executeCount = 0
        executor.onExecute = {
            executeCount++
            if (executeCount >= 2) gate.await()
        }
        registry.register(localTool("t1"), executor)
        val stopCalls = mutableListOf<List<ContentBlock.ToolCall>>()
        val okia = openOkia(
            FakeProtocolMapper(
                listOf(
                    listOf(
                        ProtocolEvent.ToolCallReady("c1", "t1", "{}"),
                        completed(StopReason.ToolUse)
                    ),
                    listOf(
                        ProtocolEvent.ToolCallReady("c2", "t1", "{}"),
                        completed(StopReason.ToolUse)
                    ),
                    listOf(completed())
                )
            ),
            registry = registry,
            hooks = listOf(StopRecordingHooks(stopCalls)),
            scope = testScope(testScheduler)
        )
        val sendJob = async { okia.send("hi") { } }
        runCurrent()
        runCurrent()

        okia.stop()

        assertEquals(TurnResult.Aborted(StopCause.UserStop), sendJob.await())
        assertEquals(listOf("c1", "c2"), stopCalls.single().map { it.id })
        okia.close()
    }

    @Test
    fun stopWithoutDispatchedToolsPassesEmptyCalls() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val stopCalls = mutableListOf<List<ContentBlock.ToolCall>>()
        val okia = openOkia(
            FakeProtocolMapper(events),
            hooks = listOf(StopRecordingHooks(stopCalls)),
            scope = testScope(testScheduler)
        )
        val sendJob = async { okia.send("hi") { } }
        runCurrent()

        okia.stop()

        assertEquals(TurnResult.Aborted(StopCause.UserStop), sendJob.await())
        assertEquals(1, stopCalls.size)
        assertTrue(stopCalls.single().isEmpty())
        okia.close()
    }

    @Test
    fun beforeStopHookExceptionDoesNotAbortStop() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val okia = openOkia(
            FakeProtocolMapper(events),
            hooks = listOf(StopRecordingHooks(mutableListOf(), throwOnStop = true)),
            scope = testScope(testScheduler)
        )
        val sendJob = async { okia.send("hi") { } }
        runCurrent()

        okia.stop()

        assertEquals(TurnResult.Aborted(StopCause.UserStop), sendJob.await())
        okia.close()
    }

    @Test
    fun concurrentStopsInvokeBeforeStopOnce() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val stopCalls = mutableListOf<List<ContentBlock.ToolCall>>()
        val okia = openOkia(
            FakeProtocolMapper(events),
            hooks = listOf(StopRecordingHooks(stopCalls)),
            scope = testScope(testScheduler)
        )
        val sendJob = async { okia.send("hi") { } }
        runCurrent()

        val s1 = launch { okia.stop() }
        val s2 = launch { okia.stop() }
        s1.join()
        s2.join()
        runCurrent()

        assertEquals(1, stopCalls.size)
        assertEquals(TurnResult.Aborted(StopCause.UserStop), sendJob.await())
        okia.close()
    }

    @Test
    fun externalCancellationTriggersBeforeStopAndRethrows() = runTest {
        val registry = DefaultToolRegistry()
        val executor = RecordingToolExecutor()
        val gate = CompletableDeferred<Unit>()
        executor.onExecute = { gate.await() }
        registry.register(localTool("t1"), executor)
        val stopCalls = mutableListOf<List<ContentBlock.ToolCall>>()
        val okia = openOkia(
            FakeProtocolMapper(
                listOf(
                    listOf(
                        ProtocolEvent.ToolCallReady("c1", "t1", "{}"),
                        completed(StopReason.ToolUse)
                    )
                )
            ),
            registry = registry,
            hooks = listOf(StopRecordingHooks(stopCalls)),
            scope = testScope(testScheduler)
        )
        var caught: CancellationException? = null
        val sendJob = launch {
            try {
                okia.send("hi") { }
            } catch (e: CancellationException) {
                caught = e
            }
        }
        runCurrent()

        sendJob.cancel()
        sendJob.join()

        assertEquals(1, stopCalls.size)
        assertTrue(caught != null)
        okia.close()
    }

    @Test
    fun streamingUncommittedToolCallNotInBeforeStopCalls() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val stopCalls = mutableListOf<List<ContentBlock.ToolCall>>()
        val okia = openOkia(
            FakeProtocolMapper(events),
            hooks = listOf(StopRecordingHooks(stopCalls)),
            scope = testScope(testScheduler)
        )
        val sendJob = async { okia.send("hi") { } }
        runCurrent()
        events.emit(ProtocolEvent.ToolCallStarted("c1", "t1"))
        runCurrent()

        okia.stop()

        assertEquals(TurnResult.Aborted(StopCause.UserStop), sendJob.await())
        assertTrue(stopCalls.single().isEmpty())
        okia.close()
    }

    @Test
    fun stopWithNoActiveTurnIsNoOp() = runTest {
        val okia =
            openOkia(FakeProtocolMapper(listOf(completed())), scope = testScope(testScheduler))
        okia.stop()
        okia.close()
    }

    @Test
    fun stopThenSendStartsFreshTurn() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val okia = openOkia(FakeProtocolMapper(events), scope = testScope(testScheduler))
        val send1 = async { okia.send("first") { } }
        runCurrent()

        okia.stop()
        assertEquals(TurnResult.Aborted(StopCause.UserStop), send1.await())

        val send2 = async { okia.send("second") { } }
        runCurrent()
        events.emit(completed())
        runCurrent()
        assertEquals(TurnResult.Completed(CompletionReason.Stop), send2.await())
        okia.close()
    }

    @Test
    fun stopDuringToolExecutionCommitsInterruptedToolResult() = runTest {
        val registry = DefaultToolRegistry()
        val executor = RecordingToolExecutor()
        val gate = CompletableDeferred<Unit>()
        executor.onExecute = { gate.await() }
        registry.register(localTool("t1"), executor)
        val mapper = FakeProtocolMapper(
            listOf(
                listOf(
                    ProtocolEvent.ToolCallReady("c1", "t1", "{}"),
                    completed(StopReason.ToolUse)
                ),
                listOf(completed())
            )
        )
        val okia = openOkia(mapper, registry = registry, scope = testScope(testScheduler))
        val sendJob = async { okia.send("hi") { } }
        runCurrent()

        okia.stop()
        assertEquals(TurnResult.Aborted(StopCause.UserStop), sendJob.await())

        val snapshot = okia.export()
        val messages = snapshot.entries.map { it.message }
        val assistant = messages.filterIsInstance<Message.Assistant>().single()
        assertEquals(StopReason.ToolUse, assistant.message.stopReason)
        val toolResults = messages.filterIsInstance<Message.ToolResult>()
        assertEquals(listOf("c1"), toolResults.map { it.callId })
        assertTrue(toolResults.single().outcome is ToolCallOutcome.Interrupted)

        val send2 = async { okia.send("second") { } }
        runCurrent()
        assertEquals(TurnResult.Completed(CompletionReason.Stop), send2.await())
        okia.close()
    }

    @Test
    fun idleTimeoutLeavesPartialInHistoryAndClearsLive() = runTest {
        val events = MutableSharedFlow<ProtocolEvent>(extraBufferCapacity = 16)
        val okia = openOkia(
            FakeProtocolMapper(events),
            idleTimeoutSeconds = 1,
            scope = testScope(testScheduler)
        )
        val sendJob = async {
            okia.send(
                "hi",
                onEvent = {}
            )
        }
        runCurrent()
        events.emit(ProtocolEvent.TextDelta("half"))
        runCurrent()

        advanceTimeBy(1_000)
        runCurrent()

        assertEquals(TurnResult.IdleTimeout, sendJob.await())
        val history = okia.conversation.value.history
        assertEquals(2, history.size)
        val assistant = history[1].message as Message.Assistant
        assertEquals("half", (assistant.message.content.single() as ContentBlock.Text).text)
        assertTrue(okia.conversation.value.live == null)
        okia.close()
    }

    @Test
    fun externalCancellationHoldsGuardUntilOldTurnExits() = runTest {
        // WHY: activeTurn guard must stay held via cancelAndJoin until the cancelled turn finishes NonCancellable cleanup.
        val gateA = CompletableDeferred<Unit>()
        val loop = FakeAgentLoop { _, _ ->
            // WHY: NonCancellable blocks cancellation until gateA opens, simulating async cleanup.
            withContext(NonCancellable) { gateA.await() }
            TurnResult.Completed(CompletionReason.Stop)
        }
        val okia = openOkia(
            FakeProtocolMapper(listOf(completed())),
            loop = loop,
            scope = testScope(testScheduler)
        )
        val sendJob = launch { runCatchingCancellable { okia.send("first") {} } }
        runCurrent()

        sendJob.cancel()
        runCurrent()

        val resend = async { runCatchingCancellable { okia.send("second") {} } }
        runCurrent()
        assertEquals("another turn is already active", resend.await().exceptionOrNull()?.message)

        gateA.complete(Unit)
        sendJob.join()
        okia.close()
    }

    @Test
    fun completedTurnDoesNotLeakStopCauseToNextTurn() = runTest {
        // WHY: stopCause is scoped to the ActiveTurn handle so a completed turn cannot leak a stale stop cause to the next turn.
        val gate = AtomicReference(CompletableDeferred<Unit>().also { it.complete(Unit) })
        val loop = FakeAgentLoop { _, _ ->
            gate.load().await()
            TurnResult.Completed(CompletionReason.Stop)
        }
        val okia = openOkia(
            FakeProtocolMapper(listOf(completed())),
            loop = loop,
            scope = testScope(testScheduler)
        )

        val a = async { okia.send("first") {} }
        runCurrent()
        assertEquals(TurnResult.Completed(CompletionReason.Stop), a.await())

        gate.store(CompletableDeferred())
        val b = async { okia.send("second") {} }
        runCurrent()

        okia.stop()
        assertEquals(TurnResult.Aborted(StopCause.UserStop), b.await())
        okia.close()
    }
}
