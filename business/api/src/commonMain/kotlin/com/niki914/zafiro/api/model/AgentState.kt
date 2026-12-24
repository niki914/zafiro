package com.niki914.zafiro.api.model

// WHY: text payloads are head-500 raw snapshots (null = nothing emitted yet) so notifications and overlays avoid combining the full conversation tree.
sealed interface AgentState {

    data class Idle(
        val lastOutcome: TurnOutcome? = null,
        val lastText: String? = null,
    ) : AgentState

    data class Generating(val text: String?) : AgentState

    data class Thinking(val text: String?) : AgentState

    data class ToolRunning(
        val toolName: String,
        val label: String,
        val argumentsJson: String?,
    ) : AgentState

    data class WaitingApproval(val request: ApprovalRequest) : AgentState

    data object Stopping : AgentState
}

enum class TurnOutcome {
    Completed,
    Failed,
    // WHY: covers both user cancellation and turns ending without a terminal event.
    Interrupted,
}

val AgentState.isRunning: Boolean
    get() = this !is AgentState.Idle
