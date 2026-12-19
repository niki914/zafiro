package com.niki914.okia.hooks

import com.niki914.okia.message.ToolCallOutcome

class ToolResultHolder(
    initialOutcome: ToolCallOutcome
) {

    var outcome: ToolCallOutcome = initialOutcome
        private set

    var lastWriter: String? = null
        private set

    fun write(outcome: ToolCallOutcome, signature: String) {
        this.outcome = outcome
        lastWriter = signature
    }
}
