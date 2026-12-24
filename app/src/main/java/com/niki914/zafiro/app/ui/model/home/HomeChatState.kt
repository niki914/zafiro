package com.niki914.zafiro.app.ui.model.home

import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.app.conversation.ConversationRecord
import com.niki914.zafiro.app.conversation.ConversationSummary
import com.niki914.zafiro.app.conversation.ForkKind
import com.niki914.zafiro.app.conversation.ForkResult
import com.niki914.zafiro.app.conversation.TurnBranchState
import com.niki914.zafiro.app.ui.home.composer.suggestion.SlashSuggestion
import com.niki914.zafiro.app.ui.model.SavedConfigSummary
import com.niki914.zafiro.chat.LlmErrorCode

internal interface HomeConversationStore {
    suspend fun lastOpenedConversationId(): String
    suspend fun setLastOpenedConversationId(value: String)
    suspend fun loadLastConversationOnStartup(): Boolean
    suspend fun getConversation(id: String): ConversationRecord?
    suspend fun draftText(): String
    suspend fun setDraftText(value: String)
    suspend fun bindConfig(conversationId: String)
    suspend fun updateConfigId(conversationId: String, configId: String)
    suspend fun deleteConversation(id: String)
    suspend fun clearUnread(conversationId: String)

    suspend fun forkAtTurn(sourceId: String, turnIndex: Int, kind: ForkKind): ForkResult?
    suspend fun branchGroup(conversationId: String): List<ConversationSummary>
    suspend fun latestBranchId(rootId: String): String?
    suspend fun branchGroupIds(conversationId: String): List<String>
}


enum class ActionSource { User, Agent }

enum class MessageActionsDisplay { OnTap, Always }

enum class HomeToolState {
    Running,
    Succeeded,
    Failed,
}

data class HomeToolStatus(
    val callId: String? = null,
    val name: String,
    val state: HomeToolState,
    val resultText: String? = null,
    val failedReason: String? = null,
    val displayNameRes: Int? = null,
    val inputText: String? = null,
    val subtitle: String? = null,
    val images: List<HomeChatImage> = emptyList(),
)

sealed interface HomeChatBlock {
    data class Text(val text: String) : HomeChatBlock
    data class Thinking(val id: Int, val text: String, val isComplete: Boolean = false) :
        HomeChatBlock

    data class Tool(val status: HomeToolStatus) : HomeChatBlock
    data class Error(
        val message: String?,
        val code: LlmErrorCode? = null,
        val attempts: Int? = null,
    ) : HomeChatBlock

    // WHY: transient retry indicator; never persisted and cleared by ConversationReducer on the next stream event.
    data class Retrying(
        val attempt: Int,
        val maxAttempts: Int,
        val delayMs: Long,
        val reason: String,
    ) : HomeChatBlock
}

data class HomeChatTurn(
    val id: Long,
    val userText: String,
    val images: List<HomeChatImage> = emptyList(),
    val files: List<HomeChatFile> = emptyList(),
    val blocks: List<HomeChatBlock> = emptyList(),
    val isCompactedDivider: Boolean = false,
    val isCompacting: Boolean = false,
)

data class HomeChatImage(
    val id: String,
    val path: String,
)

// WHY: path points to the real external file (not copied into sandbox); trailing '/' identifies directories.
data class HomeChatFile(
    val id: String,
    val path: String,
) {
    val name: String get() = path.trimEnd('/').substringAfterLast('/')
    val category: HomeChatFileCategory get() = HomeChatFileCategory.fromPath(path)
}

sealed interface HomeVirtualDisplayStage {
    data object AppPicker : HomeVirtualDisplayStage
    data class Launching(val packageName: String, val appName: String) : HomeVirtualDisplayStage
    data class Running(val packageName: String, val appName: String) : HomeVirtualDisplayStage
}

data class HomeVirtualDisplayUiState(
    val stage: HomeVirtualDisplayStage = HomeVirtualDisplayStage.AppPicker,
    val isOverlayExpanded: Boolean = false,
)

data class HomePendingSteering(
    val text: String = "",
    val images: List<HomeChatImage> = emptyList(),
    val files: List<HomeChatFile> = emptyList(),
)

data class HomeChatUiState(
    val input: String = "",
    val pendingImages: List<HomeChatImage> = emptyList(),
    val pendingFiles: List<HomeChatFile> = emptyList(),
    val turns: List<HomeChatTurn> = emptyList(),
    val isGenerating: Boolean = false,
    val isLoadingConversation: Boolean = false,
    val conversationVersion: Int = 0,
    val currentConversationId: String? = null,
    val currentConversationTitle: String? = null,
    val unreadTurnId: Long? = null,
    val turnBranches: Map<Long, TurnBranchState> = emptyMap(),
    val userToggledKeys: Map<String, Boolean> = emptyMap(),
    val expandedActionTurnId: Long? = null,
    val expandedActionSource: ActionSource? = null,
    val activeThinkingKey: String? = null,
    val pendingApproval: ApprovalRequest? = null,
    val savedConfigs: List<SavedConfigSummary> = emptyList(),
    val globalActiveConfigId: String = "",
    val boundConfigId: String? = null,
    val isConfigMenuVisible: Boolean = false,
    // WHY: 0f..1f context usage for the composer ring; null means no usage data yet (ring hidden).
    val contextProgress: Float? = null,
    val slashSuggestions: List<SlashSuggestion> = emptyList(),
    val virtualDisplay: HomeVirtualDisplayUiState? = null,
    val showTerminateVirtualDisplayDialog: Boolean = false,
    val pendingSteering: HomePendingSteering? = null,
    val lastPromotedSteeringTurnId: Long? = null,
) {
    val displayConfig: SavedConfigSummary?
        get() {
            val bound = boundConfigId?.takeIf { it.isNotBlank() }
                ?.let { id -> savedConfigs.firstOrNull { it.id == id } }
            if (bound != null) return bound
            return savedConfigs.firstOrNull { it.id == globalActiveConfigId }
                ?: savedConfigs.firstOrNull()
        }

    val activeConfigId: String?
        get() = displayConfig?.id
}

// WHY: all conversation-switch paths call this so transient expansion/menu state never leaks across conversations.
fun HomeChatUiState.withClearedTransient(pendingSteering: HomePendingSteering? = null) = copy(
    pendingImages = emptyList(),
    pendingFiles = emptyList(),
    userToggledKeys = emptyMap(),
    expandedActionTurnId = null,
    expandedActionSource = null,
    activeThinkingKey = null,
    isConfigMenuVisible = false,
    showTerminateVirtualDisplayDialog = false,
    pendingSteering = pendingSteering,
    lastPromotedSteeringTurnId = null,
)

sealed interface HomeChatIntent {
    data class InputChanged(val value: String) : HomeChatIntent
    data object Send : HomeChatIntent
    data object Warmup : HomeChatIntent
    data class ImageAttached(val uri: String) : HomeChatIntent
    data class ImageRemoved(val id: String) : HomeChatIntent
    data class FileAttached(val uri: String) : HomeChatIntent
    data class FileRemoved(val id: String) : HomeChatIntent
    // WHY: unlike ImageAttached, CameraCaptured's source file lives in our own cache and must be deleted after ingest.
    data class CameraCaptured(val uri: String, val path: String) : HomeChatIntent
    data object StopGenerating : HomeChatIntent
    data object UndoSteering : HomeChatIntent
    data object DismissSteering : HomeChatIntent
    data object NewConversation : HomeChatIntent
    data class LoadConversation(val id: String) : HomeChatIntent
    data class ClearUnread(val conversationId: String) : HomeChatIntent
    data class DeleteConversation(val id: String) : HomeChatIntent
    data class ToggleActionKey(val key: String, val isExpanded: Boolean) : HomeChatIntent
    data class ToggleActionRow(val turnId: Long, val source: ActionSource) : HomeChatIntent
    data class ReGenerateAt(val turnId: Long) : HomeChatIntent
    data class SwitchTurnBranch(val turnId: Long, val delta: Int) : HomeChatIntent
    data class ForkAt(val turnId: Long) : HomeChatIntent
    data class RewindAt(val turnId: Long) : HomeChatIntent
    data class ResolveApproval(val decision: ApprovalDecision) : HomeChatIntent

    data object OpenConfigMenu : HomeChatIntent
    data object DismissConfigMenu : HomeChatIntent
    data class SelectConfig(val id: String) : HomeChatIntent
    data class SelectModel(val configId: String, val modelId: String) : HomeChatIntent
    data class UpdateThinkingLevel(val configId: String, val wireValue: String) : HomeChatIntent
    data object RefreshConfigs : HomeChatIntent
    data object OpenVirtualDisplay : HomeChatIntent
    data object RequestTerminateVirtualDisplay : HomeChatIntent
    data object DismissTerminateVirtualDisplay : HomeChatIntent
    data object ConfirmTerminateVirtualDisplay : HomeChatIntent
}

sealed interface HomeChatEffect {
    data class FileAttachFailed(val reason: FileAttachReason) : HomeChatEffect
    data object EmptyInputAttempted : HomeChatEffect
    data object AgentBusy : HomeChatEffect
    data object NoCompactableHistory : HomeChatEffect
    data object VirtualDisplayRequiresConversation : HomeChatEffect
    data class OpenVirtualDisplayPage(val conversationId: String) : HomeChatEffect
}

// WHY: mirrors business:files FileAttachResult so content UI stays decoupled from business:api/files.
enum class FileAttachReason {
    Unresolvable,
    NoPermission,
    Unreadable,
}
