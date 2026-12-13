package com.niki914.zafiro.chat.agentic.codemode

import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolExecutor
import com.niki914.okia.tooling.ToolKind
import org.junit.Assert.assertEquals
import org.junit.Test

class CodeModeToolCatalogAdapterTest {

    @Test
    fun build_excludesCodemodeWriteAndEdit() {
        val executor = object : ToolExecutor {
            override suspend fun execute(call: ToolCallContext): ToolCallOutcome =
                ToolCallOutcome.Success("ok")

            override fun onInterrupt(call: ToolCallContext): ToolCallOutcome =
                ToolCallOutcome.Interrupted()
        }
        val registry = DefaultToolRegistry()
        listOf("shell", "write", "edit", "codemode").forEach { name ->
            registry.register(ToolDescriptor(name, "desc", null, ToolKind.Local), executor)
        }

        val bundle = CodeModeToolCatalogAdapter.build(registry, { false }, null)

        assertEquals(listOf("shell"), bundle.tools.map { it.name })
    }
}
