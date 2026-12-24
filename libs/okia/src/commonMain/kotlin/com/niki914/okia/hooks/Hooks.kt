package com.niki914.okia.hooks

import com.niki914.okia.message.ContentBlock
import com.niki914.okia.transport.HttpRequest

interface Hooks {

    suspend fun beforeInput(input: InputHolder) {}

    suspend fun afterInput(input: InputHolder) {}

    suspend fun beforeSerialization(request: SerializationHolder) {}

    // WHY: runs after tool results commit and before the next segment serializes; appended messages are committed via onCommit.
    suspend fun beforeNextSegment(boundary: SegmentBoundaryHolder) {}

    suspend fun afterSerialization(request: SerializationHolder, httpRequest: HttpRequest) {}

    // WHY: only fires for streaming LLM requests via HttpEngine.stream; unary requests (e.g., MCP) bypass this hook.
    suspend fun beforeRequest(request: HttpRequestHolder) {}

    // WHY: read-only after dispatch for streaming LLM requests only; response stream is owned exclusively by the loop.
    suspend fun afterRequest(request: HttpRequest) {}

    suspend fun beforeToolCall(call: ToolCallHolder) {}

    suspend fun afterToolCall(call: ToolCallHolder, result: ToolResultHolder) {}

    // WHY: runs at most once per turn as the kill step before stopping.
    suspend fun beforeStop(calls: List<ContentBlock.ToolCall>) {}

    suspend fun afterStop(calls: List<ContentBlock.ToolCall>) {}
}
