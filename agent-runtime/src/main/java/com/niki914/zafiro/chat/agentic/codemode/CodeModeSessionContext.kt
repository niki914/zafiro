package com.niki914.zafiro.chat.agentic.codemode

import com.niki914.okia.tooling.ToolRegistry
import kotlin.coroutines.CoroutineContext

class CodeModeSessionContext(
    val runtime: CodeModeRuntime,
    val toolRegistry: ToolRegistry,
    val isCustomPyTool: (String) -> Boolean,
) : CoroutineContext.Element {
    override val key: CoroutineContext.Key<CodeModeSessionContext> get() = Key

    companion object Key : CoroutineContext.Key<CodeModeSessionContext>
}
