package com.niki914.zafiro.api.model

data class ToolInvocation(
    val id: String,
    val name: String,
    val label: String,
    // WHY: null means arguments are still streaming (corresponding to ToolPending).
    val argumentsJson: String? = null,
)

sealed interface ToolOutcome {
    data class Succeeded(
        val resultText: String? = null,
        val images: List<Attachment> = emptyList(),
    ) : ToolOutcome

    data class Failed(
        val message: String,
        val resultText: String? = null,
    ) : ToolOutcome
}
