package com.niki914.zafiro.api

import com.niki914.zafiro.api.model.ContextUsage
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.api.model.Draft
import com.niki914.zafiro.api.model.SteeringMessage
import kotlinx.coroutines.flow.StateFlow

interface Agent : AgentControl {

    val conversation: StateFlow<Conversation>

    // WHY: null means no valid token accounting yet (distinct from 0%), so consumers hide the ring.
    val contextUsage: StateFlow<ContextUsage?>

    val draft: StateFlow<Draft>

    // WHY: pure synchronous transform (no I/O) so concurrent clients compose edits via reducer.
    fun updateDraft(transform: (Draft) -> Draft)

    fun clearDraft()

    // WHY: consumes draft atomically on start; Busy returns without writing an error card to state.
    fun stream(): TurnStart

    fun stream(source: String): TurnStart = stream()

    val steering: StateFlow<SteeringMessage?>

    // WHY: appends current draft into the single pending steering slot when a round is active; returns false if draft is empty or no round is active.
    fun enqueueSteering(): Boolean

    // WHY: atomically removes and returns the pending steering message so Undo cannot duplicate a message already drained by the loop.
    fun clearSteering(): SteeringMessage?

    // WHY: stops and closes the active engine before restoring the snapshot; callers do not pre-stop.
    suspend fun load(id: ConversationId)

    // WHY: kills tool resources and clears state without touching persisted records or eagerly recreating the engine.
    fun discard()

    // WHY: releases only this instance's session and coroutines without killing process-wide PyRuntime or TerminalSessionPool.
    fun release()

    // WHY: empty configId clears the session override and falls back to the global active config.
    fun bindConfig(configId: String)

    fun warmup() {}
}

// WHY: only synchronous pre-checks (empty draft, active turn) are returned; config/auth errors report asynchronously via status.
enum class TurnStart {
    Started,
    DraftEmpty,
    Busy,
}
