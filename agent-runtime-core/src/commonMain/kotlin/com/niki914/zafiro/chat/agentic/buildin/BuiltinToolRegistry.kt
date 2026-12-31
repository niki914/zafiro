package com.niki914.zafiro.chat.agentic.buildin

import com.niki914.zafiro.service.findService

fun interface BuiltinToolsProvider {
    fun tools(): List<BuiltinTool>
}

class BuiltinToolRegistry(
    private val tools: List<BuiltinTool>,
) {
    fun all(): List<BuiltinTool> = tools

    fun find(name: String): BuiltinTool? {
        return tools.firstOrNull { it.name == name }
    }

    companion object {
        val defaultNames: Set<String>
            get() = default().all().mapTo(HashSet()) { it.name }

        fun default(): BuiltinToolRegistry = BuiltinToolRegistry(
            findService<BuiltinToolsProvider>()?.tools().orEmpty()
        )
    }
}
