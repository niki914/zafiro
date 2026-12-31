package com.niki914.zafiro.app.ui.model.home

import com.niki914.zafiro.conversation.ConversationRecord
import com.niki914.zafiro.conversation.ConversationRepository
import com.niki914.zafiro.conversation.ConversationSummary
import com.niki914.zafiro.conversation.ForkKind
import com.niki914.zafiro.conversation.ForkResult
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.requireService

object DefaultHomeConversationStore : HomeConversationStore {
    private val repository: ConversationRepository get() = requireService()
    override suspend fun lastOpenedConversationId(): String = XRepo.lastOpenedConversationId()
    override suspend fun setLastOpenedConversationId(value: String) =
        XRepo.setLastOpenedConversationId(value)

    override suspend fun loadLastConversationOnStartup(): Boolean =
        XRepo.loadLastConversationOnStartup()

    override suspend fun getConversation(
        id: String,
    ): ConversationRecord? {
        return repository.getConversation(id)
    }

    override suspend fun draftText(): String = XRepo.draftText()

    override suspend fun setDraftText(value: String) = XRepo.setDraftText(value)

    override suspend fun bindConfig(conversationId: String) {
        val record = repository.getConversation(conversationId) ?: return
        if (record.configId.isNotBlank()) return
        val activeId = XRepo.llmConfigs.document().activeId.orEmpty()
        if (activeId.isNotBlank()) {
            repository.updateConfigId(conversationId, activeId)
        }
    }

    override suspend fun updateConfigId(conversationId: String, configId: String) {
        repository.updateConfigId(conversationId, configId)
    }

    override suspend fun deleteConversation(id: String) {
        repository.deleteConversation(id)
    }

    override suspend fun clearUnread(conversationId: String) {
        repository.setHasUnread(conversationId, false)
    }

    override suspend fun forkAtTurn(
        sourceId: String,
        turnIndex: Int,
        kind: ForkKind,
    ): ForkResult? {
        return repository.forkAtTurn(
            sourceId = sourceId,
            turnIndex = turnIndex,
            kind = kind,
        )
    }

    override suspend fun branchGroup(conversationId: String): List<ConversationSummary> {
        return repository.branchGroup(conversationId)
    }

    override suspend fun latestBranchId(rootId: String): String? {
        return repository.latestBranchId(rootId)
    }

    override suspend fun branchGroupIds(conversationId: String): List<String> {
        return repository.branchGroupIds(conversationId)
    }
}
