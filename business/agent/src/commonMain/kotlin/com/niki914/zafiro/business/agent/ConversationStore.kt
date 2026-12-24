package com.niki914.zafiro.business.agent

import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.conversation.ConversationFormatter
import com.niki914.zafiro.conversation.ConversationPersister
import com.niki914.zafiro.conversation.ConversationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import com.niki914.okia.conversation.Conversation as OkiaConversation

interface ConversationStore {

    suspend fun load(id: ConversationId): StoredConversation?

    suspend fun exists(id: ConversationId): Boolean

    suspend fun create(id: ConversationId, firstUserInput: String, configId: String = "")

    suspend fun setLastOpened(id: ConversationId?)

    fun track(
        agentScope: CoroutineScope,
        source: Flow<OkiaConversation?>,
        status: Flow<AgentState>,
        conversationId: () -> String?,
    ) {
    }
}

data class StoredConversation(
    val snapshot: SessionSnapshot,
    val conversation: Conversation,
    val configId: String = "",
)

// WHY: shares ConversationFormatter.toConversation's entry-id rule with stream reduction.
class DefaultConversationStore(
    private val repository: ConversationRepository,
    private val onLastOpenedChanged: suspend (ConversationId?) -> Unit = {},
    private val onTurnBoundary: suspend (String, AgentState) -> Unit = { _, _ -> },
) : ConversationStore {

    private val persister = ConversationPersister(repository)

    override suspend fun load(id: ConversationId): StoredConversation? {
        val record = repository.getConversation(id.value) ?: return null
        return StoredConversation(
            snapshot = record.snapshot,
            conversation = ConversationFormatter.toConversation(record.snapshot),
            configId = record.configId,
        )
    }

    override suspend fun exists(id: ConversationId): Boolean = repository.exists(id.value)

    override suspend fun create(id: ConversationId, firstUserInput: String, configId: String) {
        repository.createConversation(
            id = id.value,
            firstUserInput = firstUserInput,
            configId = configId,
        )
    }

    override suspend fun setLastOpened(id: ConversationId?) {
        onLastOpenedChanged(id)
    }

    override fun track(
        agentScope: CoroutineScope,
        source: Flow<OkiaConversation?>,
        status: Flow<AgentState>,
        conversationId: () -> String?,
    ) {
        persister.trackEngine(agentScope, source)
        persister.trackActivity(
            scope = agentScope,
            status = status,
            conversationId = conversationId,
            onTurnBoundary = onTurnBoundary,
        )
    }
}
