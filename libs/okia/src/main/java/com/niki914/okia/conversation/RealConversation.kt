package com.niki914.okia.conversation

import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
internal class RealConversation(
    val id: String,
    initialEntries: List<ConversationEntry>,
    initialLeafId: String?
) {

    // WHY: writes swap an immutable State under mutex so lock-free readers observe a consistent snapshot.
    private class State(
        val entries: List<ConversationEntry>,
        val byId: Map<String, ConversationEntry>,
        val leafId: String?
    )

    private val initialState: State = run {
        val byId = initialEntries.associateBy { it.id }
        require(byId.size == initialEntries.size) { "duplicate entry id" }
        require(initialLeafId == null || byId.containsKey(initialLeafId)) {
            "initialLeafId does not exist: $initialLeafId"
        }
        State(initialEntries.toList(), byId, initialLeafId)
    }

    @Volatile
    private var state: State = initialState

    private val mutex = Mutex()

    val entries: List<ConversationEntry>
        get() = state.entries.toList()

    val leafId: String?
        get() = state.leafId

    val history: List<Message>
        get() = project(state.leafId).map { it.message }

    suspend fun append(message: Message): ConversationEntry = mutex.withLock {
        appendLocked(listOf(message)).single()
    }

    suspend fun appendAll(messages: List<Message>): List<ConversationEntry> = mutex.withLock {
        appendLocked(messages)
    }

    private fun appendLocked(messages: List<Message>): List<ConversationEntry> {
        if (messages.isEmpty()) return emptyList()
        var entries = state.entries
        var byId = state.byId
        var leaf = state.leafId
        val appended = ArrayList<ConversationEntry>(messages.size)
        for (message in messages) {
            val entry = ConversationEntry(
                id = Uuid.random().toString(),
                parentId = leaf,
                timestamp = Clock.System.now().toEpochMilliseconds(),
                message = message
            )
            appended += entry
            entries = entries + entry
            byId = byId + (entry.id to entry)
            leaf = entry.id
        }
        state = State(entries, byId, leaf)
        return appended
    }

    fun toSnapshot(live: AssistantMessage? = null): Conversation {
        val current = state
        val history = project(current.leafId).map { MessageEntry(it.id, it.timestamp, it.message) }
        return Conversation(id = id, leafId = current.leafId, history = history, live = live)
    }

    // WHY: rewind only moves leafId and preserves skipped tail entries in the append-only tree.
    suspend fun rewind(entryId: String): Unit = mutex.withLock {
        require(state.byId.containsKey(entryId)) { "entry not found: $entryId" }
        state = State(state.entries, state.byId, entryId)
    }

    // WHY: leafId == null resolves to the last entry; parentId links are guaranteed valid by construction and append.
    private fun project(leafId: String?): List<ConversationEntry> {
        val byId = state.byId
        val reversed = ArrayList<ConversationEntry>()
        var cursor: String? = leafId ?: state.entries.lastOrNull()?.id
        while (cursor != null) {
            val entry = byId.getValue(cursor)
            reversed += entry
            cursor = entry.parentId
        }
        reversed.reverse()
        return reversed
    }

    // WHY: returns empty if entryId is off the current leaf path (e.g., skipped by rewind).
    fun assistantToolCallsSince(entryId: String): List<ContentBlock.ToolCall> {
        val current = state
        val ordered = project(current.leafId)
        val startIndex = ordered.indexOfFirst { it.id == entryId }
        if (startIndex < 0) return emptyList()
        return ordered.asSequence().drop(startIndex + 1)
            .mapNotNull { it.message as? Message.Assistant }
            .flatMap { it.message.content.asSequence() }
            .filterIsInstance<ContentBlock.ToolCall>()
            .toList()
    }
}
