package com.niki914.zafiro.api.model

import kotlin.jvm.JvmInline

// WHY: aligned 1:1 with the okia session tree ID and Room conversation ID.
@JvmInline
value class ConversationId(val value: String)

data class Conversation(
    // WHY: null means the conversation has not been persisted yet (created on first stream()).
    val id: ConversationId? = null,
    val turns: List<ConversationTurn> = emptyList(),
    // WHY: derived value (not persisted); streaming reads it from the engine tree and history restore from ConversationFormatter.
    val contextTokens: Long? = null,
)

// WHY: not persisted in Room, so implementations must derive stable IDs across history restores for UI action targeting.
@JvmInline
value class TurnId(val value: String)

// WHY: positional IDs are shared between stream reduction and history restore so streaming and restored histories match.
fun turnIdAt(turnIndex: Int): TurnId = TurnId("t$turnIndex")

fun blockIdAt(turnIndex: Int, blockIndex: Int): String = "t$turnIndex:$blockIndex"

data class ConversationTurn(
    val id: TurnId,
    val userText: String,
    val images: List<Attachment> = emptyList(),
    // WHY: derived from <zfr-files> blocks in user messages via TurnTextComposer; not persisted separately.
    val files: List<FileRef> = emptyList(),
    val blocks: List<TurnBlock> = emptyList(),
    val isCompactedDivider: Boolean = false,
    val isCompacting: Boolean = false,
)
