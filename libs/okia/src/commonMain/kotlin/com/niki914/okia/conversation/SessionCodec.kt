package com.niki914.okia.conversation

import kotlinx.serialization.Serializable

interface SessionCodec {

    fun encode(snapshot: SessionSnapshot): String

    fun decode(raw: String): SessionSnapshot
}

// WHY: leafId == null restores to the latest entry; version supports schema evolution.
@Serializable
data class SessionSnapshot(
    val id: String,
    val leafId: String?,
    val version: Int,
    val entries: List<ConversationEntry>
)
