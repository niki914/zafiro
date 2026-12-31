package com.niki914.zafiro.apple

import com.niki914.zafiro.api.Agent
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationTurn
import com.niki914.zafiro.api.model.Draft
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

data class AppleDraftImageItem(
    val id: String,
    val uri: String?,
    val path: String?,
    val mimeType: String?,
    val isPending: Boolean,
)

data class AppleDraftSnapshot(
    val text: String,
    val images: List<AppleDraftImageItem>,
    val files: List<FileRef>,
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

    fun draftSnapshot(draft: Draft): AppleDraftSnapshot {
        val images = draft.images.map { image ->
            when (image) {
                is DraftImage.Pending -> AppleDraftImageItem(
                    id = "pending:${image.uri}",
                    uri = image.uri,
                    path = null,
                    mimeType = null,
                    isPending = true,
                )
                is DraftImage.Ready -> AppleDraftImageItem(
                    id = "ready:${image.attachment.path}",
                    uri = null,
                    path = image.attachment.path,
                    mimeType = image.attachment.mimeType,
                    isPending = false,
                )
            }
        }
        return AppleDraftSnapshot(
            text = draft.text,
            images = images,
            files = draft.files,
        )
    }

    fun attachPendingImage(agent: Agent, uri: String) {
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) return
        agent.updateDraft { draft ->
            val alreadyPending = draft.images.any { it is DraftImage.Pending && it.uri == trimmed }
            if (alreadyPending) {
                draft
            } else {
                draft.copy(images = draft.images + DraftImage.Pending(trimmed))
            }
        }
    }

    fun removeDraftImage(agent: Agent, key: String) {
        if (key.isEmpty()) return
        agent.updateDraft { draft ->
            val next = draft.images.filterNot { image ->
                when (image) {
                    is DraftImage.Pending -> image.uri == key
                    is DraftImage.Ready -> image.attachment.path == key
                }
            }
            if (next.size == draft.images.size) draft else draft.copy(images = next)
        }
    }

    fun clearDraftAttachments(agent: Agent) {
        agent.updateDraft { draft ->
            if (draft.images.isEmpty() && draft.files.isEmpty()) {
                draft
            } else {
                draft.copy(images = emptyList(), files = emptyList())
            }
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
