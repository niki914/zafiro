package com.niki914.zafiro.chat.agentic.buildin

import kotlinx.coroutines.CancellationException

abstract class TextResultBuiltinTool : RawBuiltinTool() {

    protected abstract suspend fun invokeText(request: BuiltinToolRequest): TextToolResult

    final override suspend fun invokeRaw(request: BuiltinToolRequest): String =
        try {
            TextToolResultCodec.encode(invokeText(request))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            TextToolResultCodec.encode(
                TextToolResult.failure(
                    code = "UNKNOWN_ERROR",
                    message = t.message ?: "Tool execution failed.",
                )
            )
        }
}
