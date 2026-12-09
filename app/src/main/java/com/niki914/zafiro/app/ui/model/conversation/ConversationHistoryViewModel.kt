package com.niki914.zafiro.app.ui.model.conversation

import androidx.lifecycle.viewModelScope
import com.niki914.uikit.base.ComposeMVIViewModel
import com.niki914.zafiro.api.AgentManager
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.isRunning
import com.niki914.zafiro.api.screen.Screens
import com.niki914.zafiro.api.util.Debouncer
import com.niki914.zafiro.api.util.debouncer
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.api.util.tryIgnore
import com.niki914.zafiro.api.util.tryOrDefault
import com.niki914.zafiro.app.conversation.ConversationRepo
import com.niki914.zafiro.app.conversation.ConversationSearchRepo
import com.niki914.zafiro.app.conversation.ConversationSearchResult
import com.niki914.zafiro.app.conversation.ConversationSummary
import com.niki914.zafiro.repo.PinnedConversation
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.findService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

data class ConversationHistoryUiState(
    val isLoading: Boolean = false,
    val conversations: List<ConversationSummary> = emptyList(),
    val pinnedConversations: List<PinnedConversation> = emptyList(),
    val runStates: Map<String, ConversationRunState> = emptyMap(),
    val errorMessage: String? = null,
    val deleteErrorMessage: String? = null,
    val activeConversationId: String? = null,
    val selecting: Boolean = false,
    val selectedIds: Set<String> = emptySet(),
    val showBatchDeleteConfirmation: Boolean = false,
    val isSearchActive: Boolean = false,
    val searchQuery: String = "",
    val isSearching: Boolean = false,
    val searchResults: List<ConversationSearchResult> = emptyList(),
)

sealed interface ConversationHistoryIntent {
    data object Load : ConversationHistoryIntent
    data class SetActiveConversation(val id: String?) : ConversationHistoryIntent
    data class ClearUnread(val id: String) : ConversationHistoryIntent
    data object EnterSelection : ConversationHistoryIntent
    data object ExitSelection : ConversationHistoryIntent
    data class ToggleSelection(val id: String) : ConversationHistoryIntent
    data class Delete(val id: String) : ConversationHistoryIntent
    data class Rename(val id: String, val title: String) : ConversationHistoryIntent
    data class Fork(val id: String) : ConversationHistoryIntent
    data class SetPinned(val id: String, val pinned: Boolean) : ConversationHistoryIntent
    data class BatchSetPinned(val pinned: Boolean) : ConversationHistoryIntent
    data object RequestBatchDelete : ConversationHistoryIntent
    data object DismissBatchDeleteConfirmation : ConversationHistoryIntent
    data object ConfirmBatchDelete : ConversationHistoryIntent
    data class ActiveConversationDeleted(val id: String) : ConversationHistoryIntent
    data class DeleteFailed(val message: String) : ConversationHistoryIntent
    data class UpdateSearchQuery(val query: String) : ConversationHistoryIntent
    data object EnterSearch : ConversationHistoryIntent
    data object ExitSearch : ConversationHistoryIntent
    data object ClearSearch : ConversationHistoryIntent
}

sealed interface ConversationHistoryEffect {
    data class OpenConversation(val id: String) : ConversationHistoryEffect
    data class DeleteActiveConversation(val id: String) : ConversationHistoryEffect
}

internal data class ConversationHistoryViewModelDependencies(
    val observeConversations: () -> Flow<List<ConversationSummary>>,
    val loadPinnedConversations: suspend () -> List<PinnedConversation>,
    val deleteConversation: suspend (String) -> Unit,
    val renameConversation: suspend (String, String) -> Unit,
    val forkConversation: suspend (String) -> String?,
    val setConversationPinned: suspend (String, Boolean) -> Unit,
    val searchConversations: suspend (String) -> List<ConversationSearchResult>,
    val destroyAgent: (String) -> Unit = { id ->
        findService<AgentManager>()?.let { tryIgnore { it.destroy(id) } }
    },
    val setHasUnread: suspend (String, Boolean) -> Unit = { id, unread ->
        ConversationRepo.setHasUnread(id, unread)
    },
    val observeActiveStates: () -> Flow<Map<String, AgentState>> = {
        findService<AgentManager>()?.activeStates ?: MutableStateFlow(emptyMap())
    },
) {
    companion object {
        val Default = ConversationHistoryViewModelDependencies(
            observeConversations = { ConversationRepo.observeConversations() },
            loadPinnedConversations = { XRepo.pinnedConversations() },
            deleteConversation = { id -> ConversationRepo.deleteConversation(id) },
            renameConversation = { id, title -> ConversationRepo.renameConversation(id, title) },
            forkConversation = { id -> ConversationRepo.forkConversation(id) },
            setConversationPinned = { id, pinned -> XRepo.setConversationPinned(id, pinned) },
            searchConversations = { query -> ConversationSearchRepo.searchConversations(query) },
            destroyAgent = { id ->
                findService<AgentManager>()?.let { tryIgnore { it.destroy(id) } }
                findService<Screens>()?.onConversationDestroyed(id)
            },
            setHasUnread = { id, unread -> ConversationRepo.setHasUnread(id, unread) },
            observeActiveStates = {
                findService<AgentManager>()?.activeStates ?: MutableStateFlow(emptyMap())
            },
        )
    }
}

class ConversationHistoryViewModel internal constructor(
    private val dependencies: ConversationHistoryViewModelDependencies,
) : ComposeMVIViewModel<
        ConversationHistoryIntent,
        ConversationHistoryUiState,
        ConversationHistoryEffect,
        >() {

    constructor() : this(ConversationHistoryViewModelDependencies.Default)

    private val searchDebouncer: Debouncer = viewModelScope.debouncer(250L)

    override fun initUiState(): ConversationHistoryUiState =
        ConversationHistoryUiState(isLoading = true)

    override suspend fun handleIntent(intent: ConversationHistoryIntent) {
        when (intent) {
            ConversationHistoryIntent.Load -> load()
            is ConversationHistoryIntent.SetActiveConversation -> updateState {
                copy(activeConversationId = intent.id)
            }

            is ConversationHistoryIntent.ClearUnread -> clearUnread(intent.id)
            ConversationHistoryIntent.EnterSelection -> updateState { copy(selecting = true) }
            ConversationHistoryIntent.ExitSelection -> updateState {
                copy(
                    selecting = false,
                    selectedIds = emptySet(),
                    showBatchDeleteConfirmation = false,
                )
            }

            is ConversationHistoryIntent.ToggleSelection -> toggleSelection(intent.id)
            is ConversationHistoryIntent.Delete -> delete(intent.id)
            is ConversationHistoryIntent.Rename -> rename(intent.id, intent.title)
            is ConversationHistoryIntent.Fork -> fork(intent.id)
            is ConversationHistoryIntent.SetPinned -> setPinned(intent.id, intent.pinned)
            is ConversationHistoryIntent.BatchSetPinned -> batchSetPinned(intent.pinned)
            ConversationHistoryIntent.RequestBatchDelete -> requestBatchDelete()
            ConversationHistoryIntent.DismissBatchDeleteConfirmation -> dismissBatchDeleteConfirmation()
            ConversationHistoryIntent.ConfirmBatchDelete -> confirmBatchDelete()
            is ConversationHistoryIntent.ActiveConversationDeleted -> afterDelete(intent.id)
            is ConversationHistoryIntent.DeleteFailed -> updateState {
                copy(deleteErrorMessage = intent.message)
            }

            is ConversationHistoryIntent.UpdateSearchQuery -> updateSearchQuery(intent.query)
            ConversationHistoryIntent.EnterSearch -> enterSearch()
            ConversationHistoryIntent.ExitSearch -> exitSearch()
            ConversationHistoryIntent.ClearSearch -> exitSearch()
        }
    }

    private fun enterSearch() {
        updateState { copy(isSearchActive = true) }
    }

    private fun exitSearch() {
        searchDebouncer.cancel()
        updateState {
            copy(
                isSearchActive = false,
                searchQuery = "",
                isSearching = false,
                searchResults = emptyList(),
            )
        }
    }

    private fun toggleSelection(id: String) {
        updateState {
            copy(selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id)
        }
    }

    private fun updateSearchQuery(query: String) {
        updateState { copy(searchQuery = query) }
        if (query.isBlank()) {
            searchDebouncer.cancel()
            updateState { copy(isSearching = false, searchResults = emptyList()) }
            return
        }
        updateState { copy(isSearching = true) }
        searchDebouncer.debounce {
            val results = dependencies.searchConversations(query)
            // WHY: discard stale debounced search results if searchQuery changed before completion.
            if (currentState.searchQuery == query) {
                updateState { copy(isSearching = false, searchResults = results) }
            }
        }
    }


    private var observeJob: Job? = null

    private fun load() {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            combine(
                dependencies.observeConversations().distinctUntilChanged(),
                dependencies.observeActiveStates(),
            ) { conversations, activeStates ->
                conversations to activeStates
            }
                .catch { throwable ->
                    updateState {
                        copy(
                            isLoading = false,
                            errorMessage = throwable.message ?: throwable::class.java.simpleName,
                        )
                    }
                }
                .collect { (conversations, activeStates) ->
                    val runStates = calculateRunStates(
                        conversations = conversations,
                        activeStates = activeStates,
                    )
                    val pinnedConversations = loadPinnedSafely()
                    updateState {
                        copy(
                            isLoading = false,
                            conversations = conversations,
                            pinnedConversations = pinnedConversations,
                            runStates = runStates,
                            errorMessage = null,
                            deleteErrorMessage = null,
                        )
                    }
                }
        }
    }

    private fun calculateRunStates(
        conversations: List<ConversationSummary>,
        activeStates: Map<String, AgentState>,
    ): Map<String, ConversationRunState> {
        val result = mutableMapOf<String, ConversationRunState>()
        for (summary in conversations) {
            val state = activeStates[summary.id]
            val runState = when {
                state is AgentState.WaitingApproval -> ConversationRunState.WaitingApproval
                state?.isRunning == true -> ConversationRunState.Running
                summary.hasUnread -> ConversationRunState.UnreadCompleted
                else -> ConversationRunState.Idle
            }
            if (runState != ConversationRunState.Idle) {
                result[summary.id] = runState
            }
        }
        return result
    }

    private suspend fun clearUnread(id: String) {
        tryIgnore { dependencies.setHasUnread(id, false) }
    }

    private suspend fun loadPinnedSafely(): List<PinnedConversation> =
        tryOrDefault(emptyList()) { dependencies.loadPinnedConversations() }

    private suspend fun refreshPinned() {
        val pinned = loadPinnedSafely()
        updateState { copy(pinnedConversations = pinned) }
    }

    private suspend fun delete(id: String) {
        updateState { copy(deleteErrorMessage = null) }
        tryIgnore { dependencies.destroyAgent(id) }
        if (id == currentState.activeConversationId) {
            sendEffect(ConversationHistoryEffect.DeleteActiveConversation(id))
            return
        }
        val rootId = resolveConversation(id)?.rootId ?: id
        runCatchingCancellable { dependencies.deleteConversation(id) }.fold(
            onSuccess = { afterDelete(id, rootId) },
            onFailure = { throwable ->
                updateState {
                    copy(
                        deleteErrorMessage = throwable.message ?: throwable::class.java.simpleName,
                    )
                }
            },
        )
    }

    private fun resolveConversation(id: String): ConversationSummary? =
        currentState.conversations.firstOrNull { it.id == id || it.rootId == id }

    private suspend fun afterDelete(id: String, rootId: String = resolveConversation(id)?.rootId ?: id) {
        val branchId = id.takeIf { it != rootId }
        tryIgnore { dependencies.setConversationPinned(rootId, false) }
        if (branchId != null) {
            tryIgnore { dependencies.setConversationPinned(branchId, false) }
        }
        refreshPinned()
    }

    private suspend fun rename(id: String, title: String) {
        tryIgnore { dependencies.renameConversation(id, title) }
    }

    private suspend fun fork(id: String) {
        runCatchingCancellable { dependencies.forkConversation(id) }.onSuccess { newId ->
            if (newId != null) {
                sendEffect(ConversationHistoryEffect.OpenConversation(newId))
            }
        }
    }

    private suspend fun setPinned(id: String, pinned: Boolean) {
        val summary = resolveConversation(id)
        val rootId = summary?.rootId ?: id
        val branchId = summary?.id?.takeIf { it != rootId }
        runCatchingCancellable {
            dependencies.setConversationPinned(rootId, pinned)
            if (branchId != null) {
                dependencies.setConversationPinned(branchId, false)
            }
        }.onSuccess {
            refreshPinned()
        }
    }

    private suspend fun batchSetPinned(pinned: Boolean) {
        val ids = currentState.selectedIds
        if (ids.isEmpty()) return
        ids.forEach { id ->
            val summary = resolveConversation(id)
            val rootId = summary?.rootId ?: id
            val branchId = summary?.id?.takeIf { it != rootId }
            tryIgnore {
                dependencies.setConversationPinned(rootId, pinned)
                if (branchId != null) {
                    dependencies.setConversationPinned(branchId, false)
                }
            }
        }
        refreshPinned()
    }

    private fun requestBatchDelete() {
        if (currentState.selectedIds.isEmpty()) return
        updateState { copy(showBatchDeleteConfirmation = true) }
    }

    private fun dismissBatchDeleteConfirmation() {
        updateState { copy(showBatchDeleteConfirmation = false) }
    }

    private suspend fun confirmBatchDelete() {
        val targetIds = currentState.selectedIds
        if (targetIds.isEmpty()) {
            updateState { copy(showBatchDeleteConfirmation = false) }
            return
        }
        val activeId = currentState.activeConversationId
        val deleteActive = activeId != null && activeId in targetIds
        val normalIds = if (deleteActive) targetIds - activeId else targetIds

        updateState {
            copy(
                selecting = false,
                selectedIds = emptySet(),
                showBatchDeleteConfirmation = false,
                deleteErrorMessage = null,
            )
        }

        var failureMessage: String? = null
        normalIds.forEach { id ->
            val summary = resolveConversation(id)
            val rootId = summary?.rootId ?: id
            val branchId = summary?.id?.takeIf { it != rootId }
            runCatchingCancellable {
                dependencies.destroyAgent(id)
                dependencies.deleteConversation(id)
                dependencies.setConversationPinned(rootId, false)
                if (branchId != null) {
                    dependencies.setConversationPinned(branchId, false)
                }
            }.onFailure { throwable ->
                if (failureMessage == null) {
                    failureMessage = throwable.message ?: throwable::class.java.simpleName
                }
            }
        }

        if (failureMessage != null) {
            updateState { copy(deleteErrorMessage = failureMessage) }
        }

        if (deleteActive) {
            tryIgnore { dependencies.destroyAgent(activeId) }
            sendEffect(ConversationHistoryEffect.DeleteActiveConversation(activeId))
        } else {
            refreshPinned()
        }
    }
}
