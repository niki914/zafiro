package com.niki914.zafiro.app.ui.model

import com.niki914.logging.Logger
import com.niki914.uikit.base.ComposeMVIViewModel
import com.niki914.zafiro.app.R
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.api.util.runCatchingCancellable

data class PromptEditUiState(
    val content: String = "",
    val initialContent: String = "",
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val loadError: Boolean = false,
)

val PromptEditUiState.hasUnsavedChanges: Boolean
    get() = !isLoading && content != initialContent

fun PromptEditUiState.unsavedFieldLabelRes(): List<Int> {
    return if (hasUnsavedChanges) listOf(R.string.ui_settings_configure_prompt_label) else emptyList()
}

sealed interface PromptEditIntent {
    data object Load : PromptEditIntent
    data class ContentChanged(val value: String) : PromptEditIntent
    data object Save : PromptEditIntent
}

sealed interface PromptEditEffect {
    data object Exit : PromptEditEffect
}

class PromptEditViewModel : ComposeMVIViewModel<
        PromptEditIntent,
        PromptEditUiState,
        PromptEditEffect,
        >() {

    private companion object {
        private const val LOG_TAG = "niki914_zafiro_PromptEditViewModel"
    }

    override fun initUiState(): PromptEditUiState = PromptEditUiState()

    override suspend fun handleIntent(intent: PromptEditIntent) {
        when (intent) {
            PromptEditIntent.Load -> load()
            is PromptEditIntent.ContentChanged -> updateState {
                copy(content = intent.value, loadError = false)
            }

            PromptEditIntent.Save -> save()
        }
    }

    private suspend fun load() {
        updateState { copy(isLoading = true, loadError = false) }
        runCatchingCancellable {
            val prompt = XRepo.llmConfigs.prompt()
            Logger.d(LOG_TAG, "load succeeded length=${prompt.length}")
            updateState {
                copy(
                    content = prompt,
                    initialContent = prompt,
                    isLoading = false,
                    loadError = false,
                )
            }
        }.onFailure { throwable ->
            Logger.w(LOG_TAG, "load failed reason=${throwable.message}")
            updateState { copy(isLoading = false, loadError = true) }
        }
    }

    private suspend fun save() {
        if (currentState.isSaving) return
        updateState { copy(isSaving = true) }
        runCatchingCancellable {
            XRepo.llmConfigs.savePrompt(currentState.content)
            Logger.i(LOG_TAG, "save succeeded length=${currentState.content.length}")
            updateState {
                copy(
                    initialContent = currentState.content,
                    isSaving = false,
                )
            }
            sendEffect(PromptEditEffect.Exit)
        }.onFailure { throwable ->
            Logger.w(LOG_TAG, "save failed reason=${throwable.message}")
            updateState { copy(isSaving = false) }
        }
    }
}
