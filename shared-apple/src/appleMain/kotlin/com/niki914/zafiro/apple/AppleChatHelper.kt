package com.niki914.zafiro.apple

import com.niki914.zafiro.api.Agent
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationTurn
import com.niki914.zafiro.api.model.DraftImage
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.SteeringMessage
import com.niki914.zafiro.conversation.ConversationBranchTree
import com.niki914.zafiro.conversation.ConversationRepository

data class IndexedTurnBranch(
    val turnIndex: Int,
    val current: Int,
    val total: Int,
    val variantConversationIds: List<String>,
)

class AppleChatHelper internal constructor(
    private val conversations: ConversationRepository,
    private val settings: AppleSettingsFacade,
) {
    fun conversationId(conversation: Conversation): String? = conversation.id?.value

    fun turnId(turn: ConversationTurn): String = turn.id.value

    fun setDraftText(agent: Agent, text: String) {
        agent.updateDraft { draft ->
            draft.copy(text = text)
        }
    }

    fun restoreDraft(
        agent: Agent,
        text: String,
        images: List<Attachment> = emptyList(),
        files: List<FileRef> = emptyList(),
    ) {
        agent.updateDraft { draft ->
            draft.copy(
                text = text,
                images = images.map { DraftImage.Ready(it) },
                files = files,
            )
        }
    }

    fun restoreSteeringToDraft(
        agent: Agent,
        steering: SteeringMessage,
        currentInput: String,
    ): String {
        val mergedText = when {
            steering.text.isBlank() -> currentInput
            currentInput.isBlank() -> steering.text
            else -> "${steering.text}\n\n$currentInput"
        }
        val currentDraft = agent.draft.value
        val currentReadyImages = currentDraft.images
            .filterIsInstance<DraftImage.Ready>()
            .map { it.attachment }
        val mergedImages = (steering.images + currentReadyImages).distinctBy { it.path }
        val mergedFiles = (steering.files + currentDraft.files).distinctBy { it.path }
        agent.updateDraft { current ->
            val pending = current.images.filterIsInstance<DraftImage.Pending>()
            current.copy(
                text = mergedText,
                images = mergedImages.map { DraftImage.Ready(it) } + pending,
                files = mergedFiles,
            )
        }
        return mergedText
    }

    suspend fun resolveLatestBranchId(conversationId: String): String {
        val record = conversations.getConversation(conversationId) ?: return conversationId
        val rootId = record.summary.rootId
        if (rootId.isBlank()) return conversationId
        return conversations.latestBranchId(rootId) ?: conversationId
    }

    suspend fun computeTurnBranches(
        conversationId: String,
        turns: List<ConversationTurn>,
    ): List<IndexedTurnBranch> {
        if (conversationId.isBlank() || turns.isEmpty()) return emptyList()
        val family = conversations.branchGroup(conversationId)
        if (family.size <= 1) return emptyList()
        return ConversationBranchTree.computeTurnBranches(
            currentConversationId = conversationId,
            turns = turns,
            family = family,
        ).entries
            .sortedBy { it.key }
            .map { (turnIndex, state) ->
                IndexedTurnBranch(
                    turnIndex = turnIndex.toInt(),
                    current = state.current,
                    total = state.total,
                    variantConversationIds = state.variantConversationIds,
                )
            }
    }

    suspend fun bindConversationConfigIfUnset(conversationId: String) {
        if (conversationId.isBlank()) return
        val record = conversations.getConversation(conversationId) ?: return
        if (record.configId.isNotBlank()) return
        val activeId = settings.loadLlmConfigs().activeId.orEmpty()
        if (activeId.isNotBlank()) {
            conversations.updateConfigId(conversationId, activeId)
        }
    }
}
