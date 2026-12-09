package com.niki914.zafiro.remoteview.floatingball

import com.niki914.uikit.base.ComposeMVIViewModel
import com.niki914.xsettings.XSettings
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.service.requireService

data class FloatingBallUiState(
    val ballState: FloatingBallState = FloatingBallState.Collapsed,
    val isDetailOpen: Boolean = false,
    val dockSide: DockSide = DockSide.Right,
    val isSubmerged: Boolean = true,
    val preview: String? = null,
    val approvalRequest: ApprovalRequest? = null,
    val isStopEnabled: Boolean = false,
    val yRatio: Float = 0.68f,
    val lastOutcome: TurnOutcome? = null,
) {
    val isApprovalPending: Boolean
        get() = approvalRequest != null
}

sealed interface FloatingBallIntent {
    data object RequestExpand : FloatingBallIntent
    data object CommitExpand : FloatingBallIntent
    data class RequestCollapse(val snapDock: DockSide? = null) : FloatingBallIntent
    data object OpenDetail : FloatingBallIntent
    data object CloseDetail : FloatingBallIntent
    data object AllowApproval : FloatingBallIntent
    data object DenyApproval : FloatingBallIntent
    data object StopAgent : FloatingBallIntent
    data object JumpToApp : FloatingBallIntent
    data class UpdateDockSide(val dockSide: DockSide) : FloatingBallIntent
    data class UpdateSubmerged(val submerged: Boolean) : FloatingBallIntent
    data class UpdatePosition(val yRatio: Float) : FloatingBallIntent
    data class UpdateAgentStatus(
        val preview: String?,
        val isRunning: Boolean,
        val lastOutcome: TurnOutcome? = null,
    ) : FloatingBallIntent

    data class UpdateApprovalRequest(val request: ApprovalRequest?) : FloatingBallIntent
}

sealed interface FloatingBallEffect {
    data object LaunchApp : FloatingBallEffect
    data object RequestStopAgent : FloatingBallEffect
    data class SettleApproval(val decision: ApprovalDecision) : FloatingBallEffect
    data object ExpandCard : FloatingBallEffect
    data class CollapseCard(val snapDock: DockSide?) : FloatingBallEffect
    data object ShowDetail : FloatingBallEffect
    data object DismissDetail : FloatingBallEffect
}

class FloatingBallViewModel :
    ComposeMVIViewModel<FloatingBallIntent, FloatingBallUiState, FloatingBallEffect>() {

    private val settings: XSettings get() = requireService()

    override fun initUiState(): FloatingBallUiState = FloatingBallUiState()

    private fun requestExpand() {
        if (currentState.ballState.isExpanded) return
        sendEffect(FloatingBallEffect.ExpandCard)
    }

    override suspend fun handleIntent(intent: FloatingBallIntent) {
        when (intent) {
            FloatingBallIntent.RequestExpand -> requestExpand()

            FloatingBallIntent.CommitExpand -> {
                updateState { copy(ballState = FloatingBallState.Expanded, isSubmerged = false) }
            }

            is FloatingBallIntent.RequestCollapse -> {
                updateState { copy(ballState = FloatingBallState.Collapsed, isDetailOpen = false) }
                sendEffect(FloatingBallEffect.CollapseCard(intent.snapDock))
            }

            FloatingBallIntent.OpenDetail -> {
                if (currentState.approvalRequest != null) {
                    updateState { copy(isDetailOpen = true) }
                    sendEffect(FloatingBallEffect.ShowDetail)
                }
            }

            FloatingBallIntent.CloseDetail -> {
                updateState { copy(isDetailOpen = false) }
                sendEffect(FloatingBallEffect.DismissDetail)
            }

            FloatingBallIntent.AllowApproval -> {
                val wasDetailOpen = currentState.isDetailOpen
                updateState { copy(isDetailOpen = false, approvalRequest = null) }
                sendEffect(FloatingBallEffect.SettleApproval(ApprovalDecision.Allow))
                if (wasDetailOpen) {
                    sendEffect(FloatingBallEffect.DismissDetail)
                }
            }

            FloatingBallIntent.DenyApproval -> {
                val wasDetailOpen = currentState.isDetailOpen
                updateState { copy(isDetailOpen = false, approvalRequest = null) }
                sendEffect(FloatingBallEffect.SettleApproval(ApprovalDecision.Deny))
                if (wasDetailOpen) {
                    sendEffect(FloatingBallEffect.DismissDetail)
                }
            }

            FloatingBallIntent.StopAgent -> {
                sendEffect(FloatingBallEffect.RequestStopAgent)
            }

            FloatingBallIntent.JumpToApp -> {
                sendEffect(FloatingBallEffect.LaunchApp)
            }

            is FloatingBallIntent.UpdateDockSide -> {
                updateState { copy(dockSide = intent.dockSide) }
            }

            is FloatingBallIntent.UpdateSubmerged -> {
                updateState { copy(isSubmerged = intent.submerged) }
            }

            is FloatingBallIntent.UpdatePosition -> {
                updateState { copy(yRatio = intent.yRatio) }
            }

            is FloatingBallIntent.UpdateAgentStatus -> {
                val wasRunning = currentState.isStopEnabled
                val wasCollapsed = currentState.ballState.isCollapsed
                val outcomeArrived = intent.lastOutcome != null &&
                        intent.lastOutcome != currentState.lastOutcome &&
                        wasRunning

                // WHY: upstream re-emits the same truncated prefix every 250ms; skip state updates to avoid redundant recomposition.
                val clampedPreview = intent.preview?.clampPreview()
                if (clampedPreview == currentState.preview &&
                    intent.isRunning == currentState.isStopEnabled &&
                    !outcomeArrived
                ) {
                    return
                }

                updateState {
                    copy(
                        preview = clampedPreview,
                        isStopEnabled = intent.isRunning,
                        lastOutcome = intent.lastOutcome,
                    )
                }
                if (outcomeArrived && wasCollapsed && settings.floatingBallAutoExpand.value) {
                    requestExpand()
                }
            }

            is FloatingBallIntent.UpdateApprovalRequest -> {
                val newRequest = intent.request
                val wasDetailOpen = currentState.isDetailOpen
                updateState {
                    copy(
                        approvalRequest = newRequest,
                        isDetailOpen = if (newRequest == null) false else isDetailOpen,
                    )
                }
                if (newRequest == null && wasDetailOpen) {
                    sendEffect(FloatingBallEffect.DismissDetail)
                }
                if (newRequest != null && settings.floatingBallAutoExpand.value) {
                    requestExpand()
                }
            }
        }
    }
}
