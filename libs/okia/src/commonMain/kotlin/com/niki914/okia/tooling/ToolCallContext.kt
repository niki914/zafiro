package com.niki914.okia.tooling

// WHY: deliberately omits conversation history and retry counts; tools rely on stable call id for idempotency.
data class ToolCallContext(
    val id: String,
    val name: String,
    val descriptor: ToolDescriptor,
    val argumentsJson: String
)
