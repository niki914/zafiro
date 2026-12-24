// WHY: 保护：ConversationPersister 的增量落库与活跃度追踪契约（线性 parent 链、会话隔离与恢复去重、仅在 Turn 边界刷新 updatedAt/回调、删除会话 FK 失败不杀掉收集器）——删掉后消息重复写入、会话乱序置顶或单次异常导致后续持久化瘫痪时无人拦截
package com.niki914.zafiro.conversation

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.MessageEntry
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.TurnOutcome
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
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConversationPersisterTest {
    private lateinit var database: ConversationDatabase
    private lateinit var repository: ConversationRepository
    private lateinit var persister: ConversationPersister
    private var fakeNowMs: Long = 2_000L

    @BeforeTest
    fun setUp() {
        Logger.install(
            object : Backend {
                override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
            },
        )
        fakeNowMs = 2_000L
        database = createTestDatabase()
        repository = ConversationRepository(
            database = database,
            nowMs = { fakeNowMs },
        )
        persister = ConversationPersister(repository)
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun persistNowWritesOnlyNewEntriesWithLinearParentChainAndLeavesUpdatedAtUntouched() = runTest {
        val initialTime = 1000L
        val sessionId = repository.createConversation("session-1", "hi", now = initialTime)

        persister.persistNow(conversationOf(sessionId, "u1"))
        persister.persistNow(conversationOf(sessionId, "u1", "a1"))
        persister.persistNow(conversationOf(sessionId, "u1", "a1"))
        persister.persistNow(conversationOf(sessionId, "u1", "a1", "u2"))

        val record = requireNotNull(repository.getConversation(sessionId))
        val entries = record.snapshot.entries
        assertEquals(3, entries.size)
        assertEquals(listOf(null, entries[0].id, entries[1].id), entries.map { it.parentId })
        assertEquals(initialTime, record.summary.updatedAt)
        assertEquals("u2", record.summary.lastMessagePreview)
        assertNotNull(record.snapshot.leafId)
    }

    @Test
    fun persistNowIsolatesSessionsAndSkipsAlreadyPersistedRowsOnRestore() = runTest {
        val sessionA = repository.createConversation("session-a", "a")
        val sessionB = repository.createConversation("session-b", "b")
        val existing = linearEntries(
            Message.User(listOf(ContentBlock.Text("u1"))),
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("a1")))),
        )
        repository.insertEntries(sessionA, existing)
        repository.updateLeafId(sessionA, existing.last().id)

        persister.persistNow(conversationOf(sessionA, "u1", "a1"))
        persister.persistNow(conversationOf(sessionB, "b1", "b2"))

        assertEquals(2, repository.countEntries(sessionA))
        assertEquals(2, repository.countEntries(sessionB))
    }

    @Test
    fun trackActivityBumpsUpdatedAtAndNotifiesOnlyOnApprovalOrSettledIdle() = runTest {
        val initialTime = 1000L
        val sessionId = repository.createConversation("session-1", "hi", now = initialTime)
        val status = MutableStateFlow<AgentState>(AgentState.Idle())
        val boundaryEvents = Channel<Pair<String, AgentState>>(Channel.UNLIMITED)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        persister.trackActivity(
            scope = scope,
            status = status,
            conversationId = { sessionId },
            onTurnBoundary = { id, state -> boundaryEvents.send(id to state) },
        )

        status.value = AgentState.Generating("a")
        status.value = AgentState.Idle()
        status.value = AgentState.ToolRunning(toolName = "t", label = "t", argumentsJson = null)
        status.value = AgentState.Idle()

        fakeNowMs = 5_000L
        val approval = AgentState.WaitingApproval(approvalRequest())
        status.value = approval
        val first = awaitEvent(boundaryEvents)

        fakeNowMs = 6_000L
        val settled = AgentState.Idle(lastOutcome = TurnOutcome.Completed)
        status.value = settled
        val second = awaitEvent(boundaryEvents)

        val record = requireNotNull(repository.getConversation(sessionId))
        assertEquals(sessionId to approval, first)
        assertEquals(sessionId to settled, second)
        assertEquals(6_000L, record.summary.updatedAt)
        assertTrue(record.summary.hasUnread)

        scope.cancel()
    }

    @Test
    fun deletedSessionSnapshotDoesNotKillCollector() = runTest {
        val deletedId = repository.createConversation("deleted", "x")
        val liveId = repository.createConversation("live", "x")
        repository.deleteConversation(deletedId)

        val source = Channel<Conversation?>(Channel.UNLIMITED)
        val scope = CoroutineScope(SupervisorJob() + conversationIoDispatcher)
        persister.start(scope, source.receiveAsFlow())

        source.send(conversationOf(deletedId, "d1"))
        source.send(conversationOf(liveId, "l1"))

        // WHY: Room I/O runs on real threads, so polling uses Dispatchers.Default instead of runTest virtual time.
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (repository.countEntries(liveId) < 1) delay(10)
            }
        }
        assertEquals(1, repository.countEntries(liveId))

        scope.cancel()
    }

    private suspend fun awaitEvent(channel: Channel<Pair<String, AgentState>>): Pair<String, AgentState> {
        return withContext(Dispatchers.Default) {
            withTimeout(5_000) { channel.receive() }
        }
    }

    private fun approvalRequest(): ApprovalRequest = ApprovalRequest.ToolExecution(
        toolName = "run",
        command = "rm -rf /",
        ruleName = "confirm",
        matchedPattern = "rm -rf",
    )

    private fun conversationOf(sessionId: String, vararg messages: String): Conversation {
        val history = messages.mapIndexed { index, text ->
            val message: Message = if (index % 2 == 0) {
                Message.User(listOf(ContentBlock.Text(text)))
            } else {
                Message.Assistant(AssistantMessage(listOf(ContentBlock.Text(text))))
            }
            MessageEntry(id = "m$index", timestamp = 1000L + index, message = message)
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
}
