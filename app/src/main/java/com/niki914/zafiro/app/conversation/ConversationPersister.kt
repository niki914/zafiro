package com.niki914.zafiro.app.conversation

import com.niki914.logging.Logger
import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.app.notification.TurnNotificationManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

object ConversationPersister {
    private const val LOG_TAG = "niki914_zafiro_ConversationPersister"

    private val persistedCountBySession = ConcurrentHashMap<String, Int>()

    fun start(
        scope: CoroutineScope,
        source: Flow<Conversation?>,
    ) {
        scope.launch {
            source.collect { snapshot ->
                snapshot?.let {
                    try {
                        persistNow(it)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // WHY: isolate per-session failures (e.g., FK violation on deleted conversation) so the collector stays alive.
                        Logger.e(
                            LOG_TAG,
                            "persist failed sessionId=${it.id} " +
                                    "errorType=${e::class.simpleName} message=${e.message}"
                        )
                        persistedCountBySession.remove(it.id)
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

    internal fun resetForTest() {
        persistedCountBySession.clear()
    }

    // WHY: only WaitingApproval or Idle with non-null lastOutcome updates updated_at so opening/renaming an idle session does not bump it to the top.
    fun trackActivity(
        scope: CoroutineScope,
        status: Flow<AgentState>,
        conversationId: () -> String?,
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
                        try {
                            ConversationRepo.touchConversation(id)
                            ConversationRepo.setHasUnread(id, true)
                            TurnNotificationManager.onTurnEvent(id, state)
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            Logger.w(LOG_TAG, "trackActivity failed for id=$id: ${t.message}", t)
                        }
                    }
                }
            }
        }
    }

    internal suspend fun persistNow(conversation: Conversation) {
        val sessionId = conversation.id
        val persisted = persistedCountBySession.getOrPut(sessionId) {
            ConversationRepo.countEntries(sessionId)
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

        ConversationRepo.appendEntriesAtomically(
            conversationId = sessionId,
            entries = newEntries,
            leafId = conversation.leafId ?: newEntries.last().id,
            lastMessagePreview = ConversationFormatter.previewFromMessages(history),
            turnCount = history.size,
        )
        persistedCountBySession[sessionId] = history.size
        Logger.d(
            LOG_TAG,
            "persisted sessionId=$sessionId persisted=$persisted -> ${history.size} " +
                    "new=${newEntries.size}"
        )
    }
}
