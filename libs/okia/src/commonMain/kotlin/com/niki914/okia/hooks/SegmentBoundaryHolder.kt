package com.niki914.okia.hooks

import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.Message

// WHY: fired after tool results commit and before the next segment serializes, so hooks can inject persisted messages into live history.
class SegmentBoundaryHolder(
    val history: List<Message>,
    val lastAssistant: AssistantMessage?,
) {
    var appendedMessages: List<Message> = emptyList()
        private set

    fun append(messages: List<Message>) {
        if (messages.isNotEmpty()) {
            appendedMessages = appendedMessages + messages
        }
    }
}
