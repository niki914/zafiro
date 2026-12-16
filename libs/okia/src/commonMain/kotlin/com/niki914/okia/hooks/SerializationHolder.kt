package com.niki914.okia.hooks

import com.niki914.okia.message.Message
import com.niki914.okia.protocol.RequestSnapshot

class SerializationHolder(
    initialSnapshot: RequestSnapshot,
    initialHistory: List<Message>
) {

    var snapshot: RequestSnapshot = initialSnapshot
        private set

    var history: List<Message> = initialHistory
        private set

    var lastWriter: String? = null
        private set

    fun write(
        snapshot: RequestSnapshot,
        history: List<Message>,
        signature: String
    ) {
        this.snapshot = snapshot
        this.history = history
        lastWriter = signature
    }
}
