package com.niki914.uikit.base

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.niki914.logging.Logger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

abstract class ComposeMVIViewModel<Intent, State, Effect>(
) : ViewModel() {

    val uiStateFlow: StateFlow<State> by lazy {
        _uiStateFlow.asStateFlow()
    }

    protected val currentState: State
        get() = uiStateFlow.value

    private val _uiEffect = MutableSharedFlow<Effect>(
        // WHY: no replay means emissions without active subscribers are dropped (extraBufferCapacity only buffers for active ones); use State for guaranteed delivery.
        extraBufferCapacity = 1
    )

    val uiEffect: SharedFlow<Effect> = _uiEffect.asSharedFlow()

    private val intentChannel = Channel<Intent>(Channel.UNLIMITED)

    init {
        handleIntents()
    }

    private fun handleIntents() {
        viewModelScope.launch {
            intentChannel.consumeAsFlow().collect { intent ->
                try {
                    handleIntent(intent)
                } catch (e: Exception) {
                    onError(e)
                }
            }
        }
    }

    fun sendIntent(intent: Intent) {
        viewModelScope.launch {
            intentChannel.trySend(intent).getOrThrow()
        }
    }

    protected fun updateState(update: State.() -> State) {
        _uiStateFlow.update(update)
    }

    protected fun sendEffect(effect: Effect) {
        viewModelScope.launch {
            _uiEffect.emit(effect)
        }
    }

    protected open fun onError(error: Throwable) {
        Logger.e(
            "niki914_zafiro_ViewModel",
            "${this::class.simpleName ?: "ComposeMVIViewModel"}: ${error.message ?: "Unhandled intent error"}",
            error
        )
    }

    protected abstract fun initUiState(): State
    protected abstract suspend fun handleIntent(intent: Intent)

    private val _uiStateFlow = MutableStateFlow(initUiState())
}
