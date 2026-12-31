// WHY: 保护：AgentImpl 插话在工具边界搭便车转正、无工具自然完成自动续发、以及失败/取消不自动续发的状态机契约。
package com.niki914.zafiro.business.agent

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import com.niki914.okia.message.ContentBlock
import com.niki914.zafiro.api.TurnStart
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.TurnBlock
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.chat.AgentSessionEngine
import com.niki914.zafiro.chat.LlmErrorCode
import com.niki914.zafiro.chat.LlmStreamEvent
import com.niki914.zafiro.chat.ToolCallStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentSteeringTest {

    private var agent: AgentImpl? = null

    @BeforeTest
    fun silenceLogger() {
        Logger.install(object : Backend {
            override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
        })
    }

    @AfterTest
    fun tearDown() {
        agent?.clearForTest()
        agent = null
    }

    @Test
    fun inLoopToolBoundaryDrainsSteeringAndPromotesTurnWithoutExtraRound() = runTest {
        val toolStarted = CompletableDeferred<Unit>()
        val toolGate = CompletableDeferred<Unit>()
        val sentQueries = mutableListOf<String>()

        lateinit var engine: FakeSteeringEngine
        engine = FakeSteeringEngine { query, _, _ ->
            sentQueries += query
            flow {
                emit(LlmStreamEvent.RoundStarted)
                val call = ToolCallStatus(callId = "c1", name = "shell")
                emit(LlmStreamEvent.ToolRunning(call))
                toolStarted.complete(Unit)
                toolGate.await()
                emit(LlmStreamEvent.ToolSucceeded(call, outputText = "ok"))
                val drained = engine.steeringDrainProvider?.invoke()
                if (drained != null) {
                    emit(LlmStreamEvent.SteeringCommitted(drained))
                }
                emit(LlmStreamEvent.TextDelta(delta = "adjusted", fullText = "adjusted", isSegmentStart = true))
                emit(LlmStreamEvent.Completed)
            }
        }
        val local = AgentImpl(engine = engine, isPersistent = false).also { agent = it }

        local.updateDraft { it.copy(text = "initial") }
        assertEquals(TurnStart.Started, local.stream())
        awaitSignal(toolStarted)

        local.updateDraft {
            it.copy(
                text = "only today",
                files = listOf(FileRef("/tmp/a.txt")),
            )
        }
        assertTrue(local.enqueueSteering())
        assertEquals("only today", local.steering.value?.text)

        toolGate.complete(Unit)
        waitUntilIdle(local)

        assertEquals(listOf("initial"), sentQueries)
        assertNull(local.steering.value)
        val turns = local.conversation.value.turns
        assertEquals(2, turns.size)
        assertEquals("initial", turns[0].userText)
        assertEquals("only today", turns[1].userText)
        assertEquals(listOf(FileRef("/tmp/a.txt")), turns[1].files)
        assertTrue(turns[1].blocks.any { it is TurnBlock.Text && it.text == "adjusted" })
    }

    @Test
    fun noToolCompletionAutoDrainsPendingSteeringIntoNextRound() = runTest {
        val firstRoundStarted = CompletableDeferred<Unit>()
        val firstRoundGate = CompletableDeferred<Unit>()
        val sentQueries = mutableListOf<String>()

        val engine = FakeSteeringEngine { query, _, _ ->
            sentQueries += query
            flow {
                emit(LlmStreamEvent.RoundStarted)
                if (sentQueries.size == 1) {
                    firstRoundStarted.complete(Unit)
                    firstRoundGate.await()
                }
                val text = "reply-${sentQueries.size}"
                emit(LlmStreamEvent.TextDelta(delta = text, fullText = text, isSegmentStart = true))
                emit(LlmStreamEvent.Completed)
            }
        }
        val local = AgentImpl(engine = engine, isPersistent = false).also { agent = it }

        local.updateDraft { it.copy(text = "first") }
        assertEquals(TurnStart.Started, local.stream())
        awaitSignal(firstRoundStarted)

        local.updateDraft { it.copy(text = "second") }
        assertTrue(local.enqueueSteering())

        firstRoundGate.complete(Unit)
        waitUntilIdle(local)

        assertEquals(listOf("first", "second"), sentQueries)
        assertNull(local.steering.value)
        assertEquals(listOf("first", "second"), local.conversation.value.turns.map { it.userText })
    }

    @Test
    fun failedRoundDoesNotAutoDrainSteering() = runTest {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val sentQueries = mutableListOf<String>()

        val engine = FakeSteeringEngine { query, _, _ ->
            sentQueries += query
            flow {
                emit(LlmStreamEvent.RoundStarted)
                started.complete(Unit)
                gate.await()
                emit(LlmStreamEvent.Error(message = "network down", code = LlmErrorCode.Transport))
            }
        }
        val local = AgentImpl(engine = engine, isPersistent = false).also { agent = it }

        local.updateDraft { it.copy(text = "first") }
        assertEquals(TurnStart.Started, local.stream())
        awaitSignal(started)

        local.updateDraft { it.copy(text = "follow up") }
        assertTrue(local.enqueueSteering())

        gate.complete(Unit)
        waitUntilIdle(local)

        assertEquals(listOf("first"), sentQueries)
        assertEquals(TurnOutcome.Failed, (local.status.value as? AgentState.Idle)?.lastOutcome)
        assertEquals("follow up", local.steering.value?.text)
        assertFalse(local.isRoundActive)
    }

    private suspend fun awaitSignal(signal: CompletableDeferred<Unit>) {
        // WHY: AgentImpl runs streams on Dispatchers.Default outside runTest virtual time.
        withContext(Dispatchers.Default) {
            withTimeout(3_000) {
                signal.await()
            }
        }
    }

    private suspend fun waitUntilIdle(target: AgentImpl) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (target.isRoundActive) {
                    delay(15)
                }
            }
        }
    }
}

private class FakeSteeringEngine(
    private val onStream: (
        query: String,
        images: List<ContentBlock.Image>,
        files: List<FileRef>,
    ) -> Flow<LlmStreamEvent>,
) : AgentSessionEngine() {
    override suspend fun ensureSession(): String = "conv-steer"

    override fun stream(
        query: String,
        images: List<ContentBlock.Image>,
        files: List<FileRef>,
    ): Flow<LlmStreamEvent> = onStream(query, images, files)
}
