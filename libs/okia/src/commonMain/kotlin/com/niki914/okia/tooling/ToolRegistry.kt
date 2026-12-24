package com.niki914.okia.tooling

// WHY: loop calls snapshot() before each request, so register/remove takes effect on the next model round-trip.
interface ToolRegistry {

    fun register(descriptor: ToolDescriptor, executor: ToolExecutor): Unit

    fun remove(name: String): Unit

    fun find(name: String): RegisteredTool?

    fun snapshot(): List<RegisteredTool>
}

data class RegisteredTool(
    val descriptor: ToolDescriptor,
    val executor: ToolExecutor
)

enum class ToolExposure {
    Direct,
    Collapsed,
    ModelOnly,
}

// WHY: name is the raw local/MCP name for display and MCP dispatch; wireName is the provider-safe identifier.
data class ToolDescriptor(
    val name: String,
    val description: String,
    val inputSchemaJson: String? = null,
    val kind: ToolKind,
    val wireName: String = ToolWireName.forLocal(name),
    val exposure: ToolExposure = ToolExposure.Direct
)

sealed interface ToolKind {

    data object Local : ToolKind

    data class Mcp(val serverName: String) : ToolKind
}
