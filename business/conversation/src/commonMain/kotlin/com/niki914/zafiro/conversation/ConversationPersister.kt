package com.niki914.zafiro.conversation

import com.niki914.logging.Logger
import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.util.runCatchingCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class ConversationPersister(
    private val repository: ConversationRepository,
) {
    private val mutex = Mutex()
    private val persistedCountBySession = mutableMapOf<String, Int>()

    fun start(
        scope: CoroutineScope,
        source: Flow<Conversation?>,
    ) {
        scope.launch {
            source.collect { snapshot ->
                snapshot?.let { current ->
                    runCatchingCancellable {
                        persistNow(current)
                    }.onFailure { error ->
                        // WHY: isolate per-session failures (e.g., FK violation on deleted conversation) so the collector stays alive.
                        Logger.e(
                            LOG_TAG,
                            "persist failed sessionId=${current.id} " +
                                "errorType=${error::class.simpleName} message=${error.message}",
                        )
                        mutex.withLock {
                            persistedCountBySession.remove(current.id)
                        }
                    }
                }
            }
        }
        Logger.i(LOG_TAG, "persister started")
    }

    fun trackEngine(
        scope: CoroutineScope,
        source: Flow<Conversation?>,
    ) {
        start(scope, source)
    }

    // WHY: only WaitingApproval or Idle with non-null lastOutcome updates updated_at so opening/renaming an idle session does not bump it to the top.
    fun trackActivity(
        scope: CoroutineScope,
        status: Flow<AgentState>,
        conversationId: () -> String?,
        onTurnBoundary: suspend (String, AgentState) -> Unit = { _, _ -> },
    ) {
        scope.launch {
            status.distinctUntilChanged().collect { state ->
                val boundary = when (state) {
                    is AgentState.WaitingApproval -> true
                    is AgentState.Idle -> state.lastOutcome != null
                    else -> false
                }
                if (boundary) {
                    conversationId()?.let { id ->
                        runCatchingCancellable {
                            repository.touchConversation(id)
                            repository.setHasUnread(id, true)
                            onTurnBoundary(id, state)
                        }.onFailure { throwable ->
                            Logger.w(LOG_TAG, "trackActivity failed for id=$id: ${throwable.message}", throwable)
                        }
                    }
                }
            }
        }
    }

    internal suspend fun persistNow(conversation: Conversation) {
        val sessionId = conversation.id
        val persisted = mutex.withLock { persistedCountBySession[sessionId] }
            ?: repository.countEntries(sessionId).also { count ->
                mutex.withLock { persistedCountBySession.getOrPut(sessionId) { count } }
            }
        val history = conversation.history
        if (history.size <= persisted) return

        val newEntries = history.drop(persisted).mapIndexed { index, entry ->
            val absoluteIndex = persisted + index
            ConversationEntry(
                id = entry.id,
                parentId = if (absoluteIndex == 0) null else history[absoluteIndex - 1].id,
                timestamp = entry.timestamp,
                message = entry.message,
            )
        }

        repository.appendEntriesAtomically(
            conversationId = sessionId,
            entries = newEntries,
            leafId = conversation.leafId ?: newEntries.last().id,
            lastMessagePreview = ConversationFormatter.previewFromMessages(history),
            turnCount = history.size,
        )
        mutex.withLock {
            persistedCountBySession[sessionId] = history.size
        }
        Logger.d(
            LOG_TAG,
            "persisted sessionId=$sessionId persisted=$persisted -> ${history.size} " +
                "new=${newEntries.size}",
        )
    }

    private companion object {
        const val LOG_TAG = "niki914_zafiro_ConversationPersister"
    }
}
