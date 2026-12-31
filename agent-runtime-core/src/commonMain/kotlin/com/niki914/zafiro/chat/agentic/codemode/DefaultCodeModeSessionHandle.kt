package com.niki914.zafiro.chat.agentic.codemode

import com.niki914.okia.tooling.ToolRegistry
import com.niki914.zafiro.chat.CodeModeSessionHandle
import kotlin.coroutines.CoroutineContext

class DefaultCodeModeSessionHandle(
    private val runtime: CodeModeRuntime = CodeModeRuntime(),
) : CodeModeSessionHandle {
    override fun coroutineContextElement(
        toolRegistry: ToolRegistry,
        isCustomPyTool: (String) -> Boolean,
    ): CoroutineContext.Element = CodeModeSessionContext(
        runtime = runtime,
        toolRegistry = toolRegistry,
        isCustomPyTool = isCustomPyTool,
    )

    override suspend fun abortActive() {
        runtime.abortActive()
    }

    override suspend fun reset() {
        runtime.reset()
    }
}
