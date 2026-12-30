package com.niki914.zafiro.apple

import com.niki914.okia.transport.HttpEngine
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.codemode.CodeModeOutputExporter

internal actual fun platformAdditionalBuiltinTools(
    paths: ZafiroApplePaths,
    outputExporter: CodeModeOutputExporter,
    httpEngineProvider: () -> HttpEngine,
): List<BuiltinTool> = emptyList()
