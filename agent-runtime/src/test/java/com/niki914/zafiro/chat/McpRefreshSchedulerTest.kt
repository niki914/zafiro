package com.niki914.zafiro.chat

import com.niki914.okia.Okia
import com.niki914.okia.OkiaConfig
import com.niki914.okia.TurnOptions
import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.loop.TurnResult
import com.niki914.okia.mcp.McpDiscoverySnapshot
import com.niki914.okia.mcp.McpRefreshResult
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.zafiro.chat.util.SilentLoggerRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.IOException

// WHY: uses FakeOkia under virtual time because RealOkia holds its mutex across the network roundtrip, deadlocking in-flight window setups.
@OptIn(ExperimentalCoroutinesApi::class)
class McpRefreshSchedulerTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    private class FakeOkia(
        var refreshResult: suspend () -> McpRefreshResult,
    ) : Okia {
        var refreshCalls = 0
            private set

        override val conversation: StateFlow<Conversation> =
            MutableStateFlow(Conversation(id = "s", leafId = null, history = emptyList()))
        override val events: SharedFlow<TurnEvent> = MutableSharedFlow()

        override suspend fun refreshMcpTools(): McpRefreshResult {
            refreshCalls++
            return refreshResult()
        }

        override suspend fun send(
            text: String,
            images: List<ContentBlock.Image>,
            options: TurnOptions?,
            onEvent: suspend (TurnEvent) -> Unit,
        ): TurnResult = error("not used")

        override suspend fun append(message: Message): ConversationEntry = error("not used")

        override suspend fun stop() = error("not used")
        override suspend fun rewind(entryId: String) = error("not used")
        override suspend fun export(): SessionSnapshot = error("not used")
        override suspend fun update(block: OkiaConfig.Builder.() -> Unit) = error("not used")
        override suspend fun config(): OkiaConfig = error("not used")
        override suspend fun getMcpDiscoverySnapshot(): McpDiscoverySnapshot = error("not used")
        override suspend fun close() = error("not used")
    }

    private fun ok(result: McpRefreshResult) =
        McpRefreshResult(result.refreshedServers, result.failedServers)

    @Test
    fun failureThenSuccess_retriesWithBackoff() = runTest {
        var call = 0
        val okia = FakeOkia(
            refreshResult = {
                call++
                if (call == 1) throw IOException("connection refused")
                McpRefreshResult(listOf("s1"), emptyList())
            }
        )
        val scheduler = McpRefreshScheduler(backgroundScope)

        scheduler.schedule(okia, "sig-A")
        runCurrent()
        assertEquals(1, okia.refreshCalls)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, okia.refreshCalls)

        scheduler.schedule(okia, "sig-A")
        runCurrent()
        assertEquals(2, okia.refreshCalls)
    }

    @Test
    fun partialFailure_doesNotMarkSignatureSuccess() = runTest {
        val okia = FakeOkia(
            refreshResult = { McpRefreshResult(listOf("s1"), listOf("s2")) }
        )
        val scheduler = McpRefreshScheduler(backgroundScope)

        scheduler.schedule(okia, "sig-A")
        runCurrent()
        assertEquals(1, okia.refreshCalls)

        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2, okia.refreshCalls)
    }

    @Test
    fun configChangeDuringInflight_continuesWithLatest() = runTest {
        val gate = CompletableDeferred<Unit>()
        val okia = FakeOkia(
            refreshResult = {
                gate.await()
                McpRefreshResult(listOf("s1"), emptyList())
            }
        )
        val scheduler = McpRefreshScheduler(backgroundScope)

        scheduler.schedule(okia, "sig-A")
        runCurrent()
        assertEquals(1, okia.refreshCalls)

        scheduler.schedule(okia, "sig-B")
        runCurrent()
        assertEquals(1, okia.refreshCalls)

        gate.complete(Unit)
        runCurrent()
        assertEquals(2, okia.refreshCalls)

        scheduler.schedule(okia, "sig-B")
        runCurrent()
        assertEquals(2, okia.refreshCalls)
    }

    @Test
    fun activeTurnConflict_usesShortBackoff() = runTest {
        var call = 0
        val okia = FakeOkia(
            refreshResult = {
                call++
                if (call == 1) throw IllegalStateException("cannot refreshMcpTools during active turn")
                McpRefreshResult(listOf("s1"), emptyList())
            }
        )
        val scheduler = McpRefreshScheduler(backgroundScope)

        scheduler.schedule(okia, "sig-A")
        runCurrent()
        assertEquals(1, okia.refreshCalls)

        advanceTimeBy(500)
        runCurrent()
        assertEquals(2, okia.refreshCalls)
    }

    @Test
    fun forceSchedule_bypassesSignatureDedup() = runTest {
        var gate: CompletableDeferred<Unit>? = null
        val okia = FakeOkia(
            refreshResult = {
                gate?.await()
                McpRefreshResult(listOf("s1"), emptyList())
            }
        )
        val scheduler = McpRefreshScheduler(backgroundScope)

        scheduler.schedule(okia, "sig-A")
        runCurrent()
        assertEquals(1, okia.refreshCalls)

        scheduler.schedule(okia, "sig-A")
        runCurrent()
        assertEquals(1, okia.refreshCalls)

        gate = CompletableDeferred()
        scheduler.schedule(okia, "sig-A", force = true)
        runCurrent()
        assertEquals(2, okia.refreshCalls)

        scheduler.schedule(okia, "sig-A", force = true)
        runCurrent()
        assertEquals(2, okia.refreshCalls)

        gate?.complete(Unit)
        runCurrent()
    }
}
