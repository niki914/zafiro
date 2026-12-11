package com.niki914.zafiro.app.conversation

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.MessageEntry
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.app.util.SilentLoggerRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ConversationPersisterTest {
    @get:Rule
    val silentLogger = SilentLoggerRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.deleteDatabase(DB_NAME)
        ConversationRepo.init(context)
    }

    @After
    fun tearDown() = runTest {
        ConversationPersister.resetForTest()
        ConversationRepo.closeForTest()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun incrementalInsert_writesOnlyNewMessages() = runTest {
        val sessionId = ConversationRepo.createConversation("session-1", "hi")

        ConversationPersister.persistNow(conversationOf(sessionId, "u1"))
        assertEquals(1, ConversationRepo.countEntries(sessionId))

        ConversationPersister.persistNow(conversationOf(sessionId, "u1", "a1"))
        assertEquals(2, ConversationRepo.countEntries(sessionId))

        ConversationPersister.persistNow(conversationOf(sessionId, "u1", "a1"))
        assertEquals(2, ConversationRepo.countEntries(sessionId))
    }

    @Test
    fun writesLinearParentChain() = runTest {
        val sessionId = ConversationRepo.createConversation("session-1", "hi")

        ConversationPersister.persistNow(conversationOf(sessionId, "u1"))
        ConversationPersister.persistNow(conversationOf(sessionId, "u1", "a1"))
        ConversationPersister.persistNow(conversationOf(sessionId, "u1", "a1", "u2"))

        val entries = ConversationRepo.getConversation(sessionId)!!.snapshot.entries
        assertEquals(3, entries.size)
        assertEquals(null, entries[0].parentId)
        assertEquals(entries[0].id, entries[1].parentId)
        assertEquals(entries[1].id, entries[2].parentId)
    }

    @Test
    fun sessionSwitch_isIsolatedPerSession() = runTest {
        val sessionA = ConversationRepo.createConversation("session-a", "a")
        val sessionB = ConversationRepo.createConversation("session-b", "b")

        ConversationPersister.persistNow(conversationOf(sessionA, "a1"))
        ConversationPersister.persistNow(conversationOf(sessionB, "b1"))
        ConversationPersister.persistNow(conversationOf(sessionB, "b1", "b2"))

        assertEquals(1, ConversationRepo.countEntries(sessionA))
        assertEquals(2, ConversationRepo.countEntries(sessionB))
    }

    @Test
    fun restoreSession_alreadyPersistedEntriesAreNotReinserted() = runTest {
        val sessionId = ConversationRepo.createConversation("session-1", "hi")
        val entries = linearEntries(
            Message.User(listOf(ContentBlock.Text("u1"))),
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("a1")))),
        )
        ConversationRepo.insertEntries(sessionId, entries)
        ConversationRepo.updateLeafId(sessionId, entries.last().id)

        ConversationPersister.persistNow(conversationOf(sessionId, "u1", "a1"))

        assertEquals(2, ConversationRepo.countEntries(sessionId))
    }

    @Test
    fun errorTurn_partialAssistantIsPersisted() = runTest {
        val sessionId = ConversationRepo.createConversation("session-1", "hi")

        ConversationPersister.persistNow(conversationOf(sessionId, "u1", "partial"))

        val snapshot = ConversationRepo.getConversation(sessionId)!!.snapshot
        assertEquals(2, snapshot.entries.size)
        val last = snapshot.entries.last().message
        assertEquals(
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("partial")))),
            last
        )
    }

    @Test
    fun updatesLeafIdAndMetadata() = runTest {
        val sessionId = ConversationRepo.createConversation("session-1", "hi")

        ConversationPersister.persistNow(conversationOf(sessionId, "u1", "a1"))

        val record = ConversationRepo.getConversation(sessionId)!!
        assertEquals(2, record.summary.turnCount)
        assertEquals("a1", record.summary.lastMessagePreview)
        assertNotNull(record.snapshot.leafId)
    }

    @Test
    fun persistNow_leavesUpdatedAtUntouched() = runTest {
        val initialTime = 1000L
        val sessionId = ConversationRepo.createConversation("session-1", "hi", now = initialTime)

        ConversationPersister.persistNow(conversationOf(sessionId, "u1", "a1"))

        val record = ConversationRepo.getConversation(sessionId)!!
        assertEquals(initialTime, record.summary.updatedAt)
    }

    @Test
    fun trackActivity_bumpsUpdatedAtOnApprovalAndTurnEnd() = runTest {
        val initialTime = 1000L
        val sessionId = ConversationRepo.createConversation("session-1", "hi", now = initialTime)
        val status = MutableStateFlow<AgentState>(AgentState.Idle())
        val touched = AtomicInteger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        ConversationPersister.trackActivity(scope, status) {
            touched.incrementAndGet()
            sessionId
        }

        status.value = AgentState.Generating("a")
        status.value = AgentState.WaitingApproval(approvalRequest())
        awaitTouched(touched, 1)

        status.value = AgentState.Idle(lastOutcome = TurnOutcome.Completed)
        awaitTouched(touched, 2)

        awaitUpdatedAtAbove(sessionId, initialTime)
        assertEquals(2, touched.get())
        scope.cancel()
    }

    @Test
    fun trackActivity_ignoresIdleWithoutTurnOutcome() = runTest {
        // WHY: Idle without TurnOutcome represents startup/load/discard and must not bump updatedAt.
        val sessionId = ConversationRepo.createConversation("session-1", "hi")
        val status = MutableStateFlow<AgentState>(AgentState.Idle())
        val touched = AtomicInteger()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        ConversationPersister.trackActivity(scope, status) {
            touched.incrementAndGet()
            sessionId
        }

        status.value = AgentState.Generating("a")
        status.value = AgentState.Idle()
        status.value = AgentState.ToolRunning(toolName = "t", label = "t", argumentsJson = null)
        status.value = AgentState.Idle()
        status.value = AgentState.WaitingApproval(approvalRequest())

        assertEquals(1, touched.get())
        scope.cancel()
    }

    @Test
    fun deletedSessionSnapshotDoesNotKillCollector() = runTest {
        val deletedId = ConversationRepo.createConversation("deleted", "x")
        val liveId = ConversationRepo.createConversation("live", "x")
        ConversationRepo.deleteConversation(deletedId)

        val source = Channel<Conversation?>(Channel.UNLIMITED)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        ConversationPersister.start(scope, source.receiveAsFlow())

        source.send(conversationOf(deletedId, "d1"))
        source.send(conversationOf(liveId, "l1"))

        // WHY: Room I/O runs on real threads, so polling must use Dispatchers.Default rather than runTest virtual time.
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (ConversationRepo.countEntries(liveId) < 1) delay(10)
            }
        }
        assertEquals(1, ConversationRepo.countEntries(liveId))

        scope.cancel()
    }

    private fun approvalRequest(): ApprovalRequest = ApprovalRequest.ToolExecution(
        toolName = "run",
        command = "rm -rf /",
        ruleName = "confirm",
        matchedPattern = "rm -rf",
    )

    // WHY: Room I/O runs on real threads, so polling must use Dispatchers.Default rather than runTest virtual time.
    private suspend fun awaitTouched(touched: AtomicInteger, expected: Int) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (touched.get() < expected) delay(10)
            }
        }
    }

    // WHY: Room I/O runs on real threads, so polling must use Dispatchers.Default rather than runTest virtual time.
    private suspend fun awaitUpdatedAtAbove(sessionId: String, timestamp: Long) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while ((ConversationRepo.getConversation(sessionId)?.summary?.updatedAt
                        ?: 0L) <= timestamp
                ) {
                    delay(10)
                }
            }
        }
    }

    private fun conversationOf(sessionId: String, vararg messages: String): Conversation {
        var parent: String? = null
        val history = messages.mapIndexed { index, text ->
            val message: Message = if (index % 2 == 0) {
                Message.User(listOf(ContentBlock.Text(text)))
            } else {
                Message.Assistant(AssistantMessage(listOf(ContentBlock.Text(text))))
            }
            val entry = MessageEntry(id = "m$index", timestamp = 1000L + index, message = message)
            parent = entry.id
            entry
        }
        return Conversation(
            id = sessionId,
            leafId = history.lastOrNull()?.id,
            history = history,
            live = null,
        )
    }

    private fun linearEntries(vararg messages: Message): List<ConversationEntry> {
        var parent: String? = null
        return messages.mapIndexed { index, message ->
            val entry = ConversationEntry(
                id = "m$index",
                parentId = parent,
                timestamp = 1000L + index,
                message = message,
            )
            parent = entry.id
            entry
        }
    }

    private companion object {
        const val DB_NAME = "test-conversation.db"
    }
}
