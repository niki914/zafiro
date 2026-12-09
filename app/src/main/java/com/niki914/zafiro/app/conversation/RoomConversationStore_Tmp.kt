package com.niki914.zafiro.app.conversation

import com.niki914.okia.conversation.Conversation
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.business.agent.ConversationStore_Tmp
import com.niki914.zafiro.business.agent.StoredConversation_Tmp
import com.niki914.zafiro.repo.XRepo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

// WHY: shares ConversationFormatter.toConversation's entry-id rule with stream reduction.
class RoomConversationStore_Tmp : ConversationStore_Tmp {

    override suspend fun load(id: ConversationId): StoredConversation_Tmp? {
        val record = ConversationRepo.getConversation(id.value) ?: return null
        return StoredConversation_Tmp(
            snapshot = record.snapshot,
            conversation = ConversationFormatter.toConversation(record.snapshot),
            draftText = "",
            configId = record.configId,
        )
    }

    override suspend fun exists(id: ConversationId): Boolean = ConversationRepo.exists(id.value)

    override suspend fun create(id: ConversationId, firstUserInput: String, configId: String) {
        ConversationRepo.createConversation(
            id = id.value,
            firstUserInput = firstUserInput,
            configId = configId,
        )
    }

    @Deprecated("Dead method: draft has migrated to XRepo global storage.")
    override suspend fun saveDraft(id: ConversationId, draftText: String) = Unit

    override suspend fun setLastOpened(id: ConversationId?) {
        XRepo.setLastOpenedConversationId(id?.value.orEmpty())
    }

    override fun track(
        agentScope: CoroutineScope,
        source: Flow<Conversation?>,
        status: Flow<AgentState>,
        conversationId: () -> String?,
    ) {
        ConversationPersister.trackEngine(agentScope, source)
        ConversationPersister.trackActivity(agentScope, status, conversationId)
    }
}
