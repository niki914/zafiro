package com.niki914.okia.loop

import com.niki914.okia.error.LLMError
import com.niki914.okia.error.RetryPolicy
import com.niki914.okia.event.StopCause
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.message.Message
import com.niki914.okia.protocol.ProtocolCompatMapper
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.okia.transport.HttpEngine

interface AgentLoop {

    // WHY: external cancellation propagates as CancellationException; Okia.send synthesizes TurnResult.Aborted from StopCause.
    suspend fun run(
        request: LoopRequest,
        onEvent: suspend (TurnEvent) -> Unit
    ): TurnResult
}

sealed interface TurnResult {

    data class Completed(val reason: CompletionReason) : TurnResult

    data class Failed(val error: LLMError) : TurnResult

    data class Aborted(val cause: StopCause) : TurnResult

    object IdleTimeout : TurnResult
}

enum class CompletionReason {
    Stop,
    Length
}

data class LoopRequest(
    val snapshot: RequestSnapshot,
    val history: List<Message>,
    val input: String,
    val options: LoopOptions,
    val idleTimeoutSeconds: Long?,
    val toolRegistry: ToolRegistry,
    val protocolMapper: ProtocolCompatMapper,
    val hooks: List<Hooks>,
    val httpEngine: HttpEngine,
    val retryPolicy: RetryPolicy,
    val repetitionConfig: RepetitionConfig? = null,
    val requestLogger: RequestLogger? = null,
    val onCommit: suspend (List<Message>) -> Unit
)
