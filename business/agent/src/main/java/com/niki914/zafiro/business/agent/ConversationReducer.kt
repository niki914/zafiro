package com.niki914.zafiro.business.agent

import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationTurn
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.ToolInvocation
import com.niki914.zafiro.api.model.ToolOutcome
import com.niki914.zafiro.api.model.TurnBlock
import com.niki914.zafiro.api.model.TurnFailureCode
import com.niki914.zafiro.api.model.TurnId
import com.niki914.zafiro.chat.LlmErrorCode
import com.niki914.zafiro.chat.LlmStreamEvent
import com.niki914.zafiro.chat.ToolCallStatus

internal const val FAILED_REASON_INTERRUPTED = "Interrupted by user"

// WHY: positional turn IDs are shared with ConversationFormatter.toConversation so streaming and restored histories match.
fun turnIdAt(turnIndex: Int): TurnId = TurnId("t$turnIndex")

fun blockIdAt(turnIndex: Int, blockIndex: Int): String = "t$turnIndex:$blockIndex"

internal data class Reduced(
    val conversation: Conversation,
    // WHY: okia reuses contentIndex across tool rounds, so thinkingSlots maps per-round mapperId to block position (reset per turn).
    val thinkingSlots: Map<Int, Int> = emptyMap(),
    // WHY: insertion-ordered block IDs for id-less ToolPending rows; ToolRunning binds FIFO by name.
    val pendingToolIds: List<String> = emptyList(),
)

internal object ConversationReducer {

    fun startTurn(
        conversation: Conversation,
        userText: String,
        images: List<Attachment>,
        files: List<FileRef> = emptyList(),
    ): Reduced {
        val cleared = conversation.copy(
            turns = conversation.turns.map { turn ->
                turn.copy(blocks = turn.blocks.filterNot { it is TurnBlock.Failure || it is TurnBlock.Retrying })
            },
        )
        return Reduced(
            conversation = cleared.copy(
                turns = cleared.turns + ConversationTurn(
                    id = turnIdAt(cleared.turns.size),
                    userText = userText,
                    images = images,
                    files = files,
                ),
            ),
        )
    }

    fun addCompactingDivider(conversation: Conversation): Reduced {
        val cleared = conversation.copy(
            turns = conversation.turns.map { turn ->
                turn.copy(blocks = turn.blocks.filterNot { it is TurnBlock.Failure || it is TurnBlock.Retrying })
            },
        )
        return Reduced(
            conversation = cleared.copy(
                turns = cleared.turns + ConversationTurn(
                    id = turnIdAt(cleared.turns.size),
                    userText = "",
                    isCompactedDivider = true,
                    isCompacting = true,
                ),
            ),
        )
    }

    fun markCompacted(conversation: Conversation): Reduced {
        val turns = conversation.turns.toMutableList()
        val index = turns.indexOfLast { it.isCompactedDivider }
        if (index >= 0) {
            turns[index] = turns[index].copy(isCompacting = false)
        }
        return Reduced(conversation.copy(turns = turns))
    }

    fun addCompactedDivider(conversation: Conversation): Reduced {
        val compacting = addCompactingDivider(conversation)
        return markCompacted(compacting.conversation)
    }

    fun reduce(state: Reduced, event: LlmStreamEvent): Reduced {
        val turnIndex = state.conversation.turns.lastIndex
        if (turnIndex < 0) return state
        val turn = state.conversation.turns[turnIndex]
        return when (event) {
            LlmStreamEvent.RoundStarted -> state

            is LlmStreamEvent.TextDelta ->
                state.withTurn(turnIndex, turn.clearRetrying().appendText(turnIndex, event.delta))

            is LlmStreamEvent.ThinkingStarted ->
                thinking(state, turnIndex, event.id, event.text, isComplete = false)

            is LlmStreamEvent.ThinkingEnded ->
                thinking(state, turnIndex, event.id, event.text, isComplete = true)

            is LlmStreamEvent.ToolPending ->
                state.upsertTool(
                    turnIndex,
                    turn.clearRetrying(),
                    event.call,
                    outcome = null,
                    pending = true
                )

            is LlmStreamEvent.ToolRunning ->
                state.upsertTool(turnIndex, turn.clearRetrying(), event.call, outcome = null)

            is LlmStreamEvent.ToolSucceeded ->
                state.upsertTool(
                    turnIndex,
                    turn,
                    event.call,
                    ToolOutcome.Succeeded(
                        resultText = event.outputText,
                        images = event.images.map { Attachment(it.path, it.mimeType) },
                    ),
                )

            is LlmStreamEvent.ToolFailed ->
                state.upsertTool(
                    turnIndex,
                    turn,
                    event.call,
                    ToolOutcome.Failed(message = event.message, resultText = event.resultText),
                )

            is LlmStreamEvent.Error ->
                state.withTurn(
                    turnIndex,
                    turn.clearRetrying().appendFailure(turnIndex, event),
                )

            is LlmStreamEvent.Retrying ->
                state.withTurn(turnIndex, turn.replaceRetrying(turnIndex, event))

            is LlmStreamEvent.SteeringCommitted ->
                startTurn(
                    conversation = state.conversation,
                    userText = event.message.text,
                    images = event.message.images,
                    files = event.message.files,
                )

            LlmStreamEvent.Completed -> state
        }
    }

    fun interrupt(conversation: Conversation): Conversation {
        val turnIndex = conversation.turns.lastIndex
        if (turnIndex < 0) return conversation
        val turn = conversation.turns[turnIndex]
        if (turn.blocks.none { it is TurnBlock.Tool && it.outcome == null }) return conversation
        return conversation.withTurn(
            turnIndex,
            turn.copy(
                blocks = turn.blocks.map { block ->
                    if (block is TurnBlock.Tool && block.outcome == null) {
                        block.copy(outcome = ToolOutcome.Failed(message = FAILED_REASON_INTERRUPTED))
                    } else {
                        block
                    }
                },
            ),
        )
    }

    private fun thinking(
        state: Reduced,
        turnIndex: Int,
        mapperId: Int,
        text: String,
        isComplete: Boolean,
    ): Reduced {
        if (text.isBlank()) return state
        val turn = state.conversation.turns[turnIndex].clearRetrying()
        val slot = state.thinkingSlots[mapperId]
        val block = slot?.let { index -> turn.blocks.getOrNull(index) as? TurnBlock.Thinking }
        if (slot != null && block != null) {
            return state.withTurn(
                turnIndex,
                turn.copy(
                    blocks = turn.blocks.toMutableList().also { blocks ->
                        blocks[slot] = block.copy(text = text, isComplete = isComplete)
                    },
                ),
            )
        }
        val blockIndex = turn.blocks.size
        return Reduced(
            conversation = state.conversation.withTurn(
                turnIndex,
                turn.copy(
                    blocks = turn.blocks + TurnBlock.Thinking(
                        id = blockIdAt(turnIndex, blockIndex),
                        text = text,
                        isComplete = isComplete,
                    ),
                ),
            ),
            thinkingSlots = state.thinkingSlots + (mapperId to blockIndex),
            pendingToolIds = state.pendingToolIds,
        )
    }

    private fun Reduced.withTurn(turnIndex: Int, turn: ConversationTurn): Reduced =
        copy(conversation = conversation.withTurn(turnIndex, turn))

    private fun Conversation.withTurn(turnIndex: Int, turn: ConversationTurn): Conversation =
        copy(turns = turns.toMutableList().also { it[turnIndex] = turn })

    private fun Reduced.upsertTool(
        turnIndex: Int,
        turn: ConversationTurn,
        call: ToolCallStatus,
        outcome: ToolOutcome?,
        pending: Boolean = false,
    ): Reduced {
        // WHY: id-less pending calls have no identity yet; keep each row and bind ToolRunning FIFO by name.
        val exact = call.callId?.let { callId ->
            turn.blocks.indexOfFirst { it is TurnBlock.Tool && it.invocation.id == callId }
        } ?: -1
        val index = when {
            exact >= 0 -> exact
            pending -> -1
            else -> pendingToolIds.firstNotNullOfOrNull { pendingId ->
                turn.blocks.indexOfFirst { block ->
                    block is TurnBlock.Tool && block.id == pendingId &&
                            block.invocation.argumentsJson == null && block.invocation.name == call.name
                }.takeIf { it >= 0 }
            } ?: turn.blocks.indexOfLast { block ->
                call.callId == null && block is TurnBlock.Tool &&
                        block.invocation.id == block.invocation.name &&
                        block.invocation.argumentsJson == null && block.invocation.name == call.name
            }
        }
        if (index < 0) {
            val block = turn.appendTool(turnIndex, call, outcome)
            val id = block.blocks.last().id
            return copy(
                conversation = conversation.withTurn(turnIndex, block),
                pendingToolIds = if (pending && call.callId == null) pendingToolIds + id else pendingToolIds,
            )
        }
        val existing = turn.blocks[index] as TurnBlock.Tool
        val replacement = existing.copy(
            invocation = call.toInvocation(previousId = existing.invocation.id),
            outcome = outcome,
        )
        return copy(
            conversation = conversation.withTurn(
                turnIndex,
                turn.copy(blocks = turn.blocks.toMutableList().also { it[index] = replacement }),
            ),
            pendingToolIds = pendingToolIds - existing.id,
        )
    }

    private fun ConversationTurn.clearRetrying(): ConversationTurn {
        if (blocks.none { it is TurnBlock.Retrying }) return this
        return copy(blocks = blocks.filterNot { it is TurnBlock.Retrying })
    }

    private fun ConversationTurn.appendText(turnIndex: Int, delta: String): ConversationTurn {
        if (delta.isEmpty()) return this
        val last = blocks.lastOrNull()
        return if (last is TurnBlock.Text) {
            copy(blocks = blocks.dropLast(1) + last.copy(text = last.text + delta))
        } else {
            copy(
                blocks = blocks + TurnBlock.Text(
                    id = blockIdAt(turnIndex, blocks.size),
                    text = delta,
                ),
            )
        }
    }

    private fun ConversationTurn.appendTool(
        turnIndex: Int,
        call: ToolCallStatus,
        outcome: ToolOutcome?,
    ): ConversationTurn = copy(
        blocks = blocks + TurnBlock.Tool(
            id = blockIdAt(turnIndex, blocks.size),
            invocation = call.toInvocation(),
            outcome = outcome,
        ),
    )

    private fun ConversationTurn.replaceRetrying(
        turnIndex: Int,
        event: LlmStreamEvent.Retrying,
    ): ConversationTurn {
        val base = blocks.filterNot { it is TurnBlock.Retrying }
        return copy(
            blocks = base + TurnBlock.Retrying(
                id = blockIdAt(turnIndex, base.size),
                attempt = event.attempt,
                maxAttempts = event.maxAttempts,
                delayMs = event.delayMs,
                reason = event.reason,
            ),
        )
    }

    private fun ConversationTurn.appendFailure(
        turnIndex: Int,
        event: LlmStreamEvent.Error,
    ): ConversationTurn = copy(
        blocks = blocks + TurnBlock.Failure(
            id = blockIdAt(turnIndex, blocks.size),
            message = event.message,
            code = event.code.toFailureCode(),
            attempts = event.attempts,
        ),
    )

    private fun ToolCallStatus.toInvocation(previousId: String? = null): ToolInvocation =
        ToolInvocation(
            id = callId ?: previousId ?: name,
            name = name,
            label = label,
            argumentsJson = argumentsJson,
        )

    private fun LlmErrorCode?.toFailureCode(): TurnFailureCode? = when (this) {
        null -> null
        LlmErrorCode.ConfigRequired -> TurnFailureCode.ConfigRequired
        LlmErrorCode.Auth -> TurnFailureCode.Auth
        LlmErrorCode.Quota -> TurnFailureCode.Quota
        LlmErrorCode.RateLimit -> TurnFailureCode.RateLimit
        LlmErrorCode.Overloaded -> TurnFailureCode.Overloaded
        LlmErrorCode.Transport -> TurnFailureCode.Transport
        LlmErrorCode.Parse -> TurnFailureCode.Parse
        LlmErrorCode.RetryExhausted -> TurnFailureCode.RetryExhausted
        LlmErrorCode.HookFailed -> TurnFailureCode.HookFailed
        LlmErrorCode.ToolExecutionFailed -> TurnFailureCode.ToolExecutionFailed
        LlmErrorCode.IdleTimeout -> TurnFailureCode.IdleTimeout
        LlmErrorCode.OutputTruncated -> TurnFailureCode.OutputTruncated
        LlmErrorCode.Repetition -> TurnFailureCode.Repetition
        // WHY: active-turn conflicts are reported synchronously by stream(), so TurnConflict has no Failure block code.
        LlmErrorCode.TurnConflict -> null
    }
}
