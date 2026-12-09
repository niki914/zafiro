package com.niki914.zafiro.chat.agentic.shell

import java.util.concurrent.ConcurrentHashMap

// WHY: aliases and handles are scoped per namespace (local vs ssh) so SSH handles never resolve to local sessions.
object SessionRegistry {
    const val SCOPE_LOCAL = "local"

    const val SCOPE_SSH = "ssh"

    const val META_IDENTITY = "identity"

    private val byId = ConcurrentHashMap<String, SessionMeta>()
    private val byAlias = ConcurrentHashMap<String, String>()

    private fun aliasKey(scope: String, alias: String): String = "$scope\u0000$alias"

    fun register(
        sessionId: String,
        alias: String?,
        scope: String = SCOPE_LOCAL,
        metadata: Map<String, String> = emptyMap(),
    ): SessionMeta {
        if (alias != null) {
            val existingSession = byAlias.putIfAbsent(aliasKey(scope, alias), sessionId)
            if (existingSession != null && existingSession != sessionId) {
                throw IllegalArgumentException(
                    "Session alias '$alias' is already in use by session '$existingSession'."
                )
            }
        }
        val meta = SessionMeta(
            sessionId = sessionId,
            alias = alias,
            scope = scope,
            metadata = metadata,
        )
        byId[sessionId] = meta
        return meta
    }

    fun resolveSessionId(target: String?, scope: String = SCOPE_LOCAL): String? {
        if (target.isNullOrBlank()) return null
        byAlias[aliasKey(scope, target)]?.let { return it }
        // WHY: handles are globally unique but must match the caller's scope to prevent cross-tool execution.
        val meta = byId[target] ?: return null
        return meta.sessionId.takeIf { meta.scope == scope }
    }

    fun findById(sessionId: String): SessionMeta? = byId[sessionId]

    fun findByAlias(alias: String, scope: String = SCOPE_LOCAL): SessionMeta? {
        val id = byAlias[aliasKey(scope, alias)] ?: return null
        return byId[id]
    }

    fun updateCommandState(sessionId: String, state: SessionCommandState?) {
        byId[sessionId]?.activeCommand = state
    }

    fun getCommandState(sessionId: String): SessionCommandState? {
        return byId[sessionId]?.activeCommand
    }

    fun unregister(sessionId: String): SessionMeta? {
        val meta = byId.remove(sessionId)
        if (meta?.alias != null) {
            byAlias.remove(aliasKey(meta.scope, meta.alias), sessionId)
        }
        return meta
    }

    fun all(): List<SessionMeta> = byId.values.toList()

    fun clear() {
        byId.clear()
        byAlias.clear()
    }
}

data class SessionMeta(
    val sessionId: String,
    val alias: String?,
    val scope: String = SessionRegistry.SCOPE_LOCAL,
    val createdAt: Long = System.currentTimeMillis(),
    val metadata: Map<String, String> = emptyMap(),
    @Volatile var activeCommand: SessionCommandState? = null,
)

data class SessionCommandState(
    val command: String,
    val token: String,
    val startTimeMs: Long,
    val initialOffset: Int = 0,
    @Volatile var status: String = "running",
    @Volatile var exitCode: Int? = null,
    @Volatile var cleanOutput: String = "",
    @Volatile var timedOut: Boolean = false,
    @Volatile var endTimestampMs: Long? = null,
    @Volatile var outputDelivered: Boolean = false,
    @Volatile var lastReadOffset: Int = initialOffset,
)
