package com.niki914.okia.tooling

// WHY: lock-free because register/remove only run outside active turns while find/snapshot run during turns.
class DefaultToolRegistry : ToolRegistry {

    private val tools = LinkedHashMap<String, RegisteredTool>()

    // WHY: keyed by wireName because model tool calls return the wire name, not the raw MCP name.
    override fun register(descriptor: ToolDescriptor, executor: ToolExecutor) {
        tools[descriptor.wireName] = RegisteredTool(descriptor, executor)
    }

    override fun remove(name: String) {
        tools.remove(name)
    }

    override fun find(name: String): RegisteredTool? = tools[name]

    // WHY: sorted by wireName to keep prompt tool definitions deterministic and preserve prompt prefix cache hits.
    override fun snapshot(): List<RegisteredTool> =
        tools.values.sortedBy { it.descriptor.wireName }
}
