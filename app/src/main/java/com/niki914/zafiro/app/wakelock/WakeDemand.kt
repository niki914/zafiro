package com.niki914.zafiro.app.wakelock

// WHY: CPU wakelock is shared across all demands, whereas screen-on is only needed when foreground Agent is active (MCP clients run headless).
enum class WakeDemand {
    AgentRunning,
    McpServing,
}

val WakeDemand.needsScreenOn: Boolean
    get() = this == WakeDemand.AgentRunning
