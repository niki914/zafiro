package com.niki914.okia.mcp

data class McpDiscoverySnapshot(
    val servers: Map<String, McpServerDiscoverySnapshot>,
    val conflicts: List<ToolConflict>
)

data class McpServerDiscoverySnapshot(
    val serverName: String,
    val enabled: Boolean,
    val fingerprint: String?,
    val state: McpDiscoveryState,
    val errorMessage: String?,
    val lastSuccessAtMillis: Long?,
    val discoveredToolCount: Int,
    val tools: List<McpDiscoveredTool> = emptyList()
)

// WHY: UsingStaleCache is the sole authority for stale-cache status; no separate stale boolean exists.
enum class McpDiscoveryState {
    Idle,
    Discovering,
    Available,
    Failed,
    UsingStaleCache
}

data class ToolConflict(
    val name: String,
    val reason: ToolConflictReason,
    val candidates: List<String>
)

enum class ToolConflictReason {
    HiddenByLocal,
    ExplicitOverridesDiscovered,
    DuplicateInServer,
    CrossServerConflict
}

data class McpRefreshResult(
    val refreshedServers: List<String>,
    val failedServers: List<String>
)
