package com.niki914.okia.conversation

import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.Message
import kotlinx.serialization.Serializable

// WHY: leafId == null means the active path ends at the latest entry.
data class Conversation(
    val id: String,
    val leafId: String?,
    val history: List<MessageEntry>,
    val live: AssistantMessage? = null
)

data class MessageEntry(
    val id: String,
    val timestamp: Long,
    val message: Message
)

@Serializable
data class ConversationEntry(
    val id: String,
    val parentId: String?,
    val timestamp: Long,
    val message: Message
)
