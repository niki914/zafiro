package com.niki914.zafiro.apple

import com.niki914.store.ConfigStore
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.zafiro.repo.LocalSettingsDefaults
import com.niki914.zafiro.repo.McpSettingsCodec
import com.niki914.zafiro.repo.RuleSettingsCodec
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeMaskingRule
import com.niki914.zafiro.settings.model.RuntimeMcpServer
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val UNINITIALIZED_EMPTY_RULES_JSON = """{"rules":[]}"""
private const val EXPLICIT_EMPTY_RULES_JSON = """{"rules":[],"_explicit":true}"""

internal fun parseExecutionRulesWithDefaults(raw: String): List<RuntimeExecutionRule> {
    if (raw.trim() == UNINITIALIZED_EMPTY_RULES_JSON) {
        return LocalSettingsDefaults.defaultAppleExecutionRules
    }
    return RuleSettingsCodec.parseExecutionRules(raw)
}

internal fun encodeExecutionRulesForWrite(rules: List<RuntimeExecutionRule>): String {
    return if (rules.isEmpty()) {
        EXPLICIT_EMPTY_RULES_JSON
    } else {
        RuleSettingsCodec.encodeExecutionRules(rules)
    }
}

internal fun parseMaskingRulesWithDefaults(raw: String): List<RuntimeMaskingRule> {
    if (raw.trim() == UNINITIALIZED_EMPTY_RULES_JSON) {
        return LocalSettingsDefaults.defaultMaskingRules
    }
    return RuleSettingsCodec.parseMaskingRules(raw)
}

internal fun encodeMaskingRulesForWrite(rules: List<RuntimeMaskingRule>): String {
    return if (rules.isEmpty()) {
        EXPLICIT_EMPTY_RULES_JSON
    } else {
        RuleSettingsCodec.encodeMaskingRules(rules)
    }
}

internal class AppleMcpSettingsStore(
    private val configStore: ConfigStore,
) {
    private val mutex = Mutex()

    suspend fun load(): List<RuntimeMcpServer> {
        val raw = configStore.readJson(StoreDescriptorRegistry.TOOLS_MCP_SERVERS_ID)
        return McpSettingsCodec.parseServers(raw)
    }

    suspend fun save(servers: List<RuntimeMcpServer>): List<RuntimeMcpServer> =
        mutex.withLock { saveLocked(servers) }

    suspend fun upsert(
        previousName: String?,
        server: RuntimeMcpServer,
    ): List<RuntimeMcpServer> = mutex.withLock {
        val trimmedName = server.name.trim()
        val trimmedUrl = server.url.trim()
        require(trimmedName.isNotBlank()) { "MCP server name must not be blank" }
        require(trimmedUrl.isNotBlank()) { "MCP server URL must not be blank" }
        val prevTrimmed = previousName?.trim()?.takeIf(String::isNotBlank)
        val current = load()
        val duplicate = current.any { existing ->
            existing.name == trimmedName && existing.name != prevTrimmed
        }
        require(!duplicate) { "MCP server '$trimmedName' already exists" }
        val normalized = server.copy(
            name = trimmedName,
            url = trimmedUrl,
            headers = server.headers.filterKeys(String::isNotBlank),
        )
        val targetIndex = if (prevTrimmed != null) {
            current.indexOfFirst { it.name == prevTrimmed }
        } else {
            -1
        }
        val updated = if (targetIndex >= 0) {
            current.toMutableList().apply { set(targetIndex, normalized) }
        } else {
            current + normalized
        }
        saveLocked(updated)
    }

    suspend fun delete(name: String): List<RuntimeMcpServer> = mutex.withLock {
        val remaining = load().filterNot { it.name == name }
        saveLocked(remaining)
    }

    suspend fun setEnabled(
        name: String,
        enabled: Boolean,
    ): List<RuntimeMcpServer> = mutex.withLock {
        val updated = load().map { server ->
            if (server.name == name) server.copy(enabled = enabled) else server
        }
        saveLocked(updated)
    }

    private suspend fun saveLocked(servers: List<RuntimeMcpServer>): List<RuntimeMcpServer> {
        val encoded = McpSettingsCodec.encodeServers(servers)
        configStore.writeJson(StoreDescriptorRegistry.TOOLS_MCP_SERVERS_ID, encoded)
        return McpSettingsCodec.parseServers(encoded)
    }
}
