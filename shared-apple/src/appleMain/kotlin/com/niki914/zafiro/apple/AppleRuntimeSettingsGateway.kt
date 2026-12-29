package com.niki914.zafiro.apple

import com.niki914.logging.Logger
import com.niki914.store.ConfigStore
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.zafiro.repo.LlmConfigSanitizer
import com.niki914.zafiro.repo.McpSettingsCodec
import com.niki914.zafiro.repo.MemorySettingsCodec
import com.niki914.zafiro.repo.RuleSettingsCodec
import com.niki914.zafiro.settings.MemoryMutationResult
import com.niki914.zafiro.settings.RuntimeHostGateway
import com.niki914.zafiro.settings.RuntimeSettingsGateway
import com.niki914.zafiro.settings.model.DEFAULT_CONTEXT_WINDOW_TOKENS
import com.niki914.zafiro.settings.model.DEFAULT_MAX_TOKENS
import com.niki914.zafiro.settings.model.RepetitionSensitivity
import com.niki914.zafiro.settings.model.RuntimeAgentMemoryMode
import com.niki914.zafiro.settings.model.RuntimeBuiltinToolSetting
import com.niki914.zafiro.settings.model.RuntimeCustomPyTool
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeLlmConfig
import com.niki914.zafiro.settings.model.RuntimeLoadedSkill
import com.niki914.zafiro.settings.model.RuntimeMaskingRule
import com.niki914.zafiro.settings.model.RuntimeMcpServer
import com.niki914.zafiro.settings.model.RuntimeSkillMetadata
import com.niki914.zafiro.settings.model.RuntimeToolValidation
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
internal class AppleRuntimeSettingsGateway(
    private val configStore: ConfigStore,
    private val settings: AppleSettingsFacade,
) : RuntimeSettingsGateway {

    override suspend fun readLlmConfig(
        agentId: String,
        configId: String?,
    ): RuntimeLlmConfig {
        val doc = settings.loadLlmConfigs()
        val appState = settings.loadAppState()
        val target = configId?.takeIf(String::isNotBlank)?.let { id ->
            doc.configs.firstOrNull { it.id == id } ?: run {
                Logger.w(LOG_TAG, "Config id=$id not found, falling back to active config")
                null
            }
        }
        val active = target ?: doc.activeConfig()
        val memories = readMemoriesFor(agentId)

        val maxTokens = parsePositiveTokenCount(active?.maxTokensText)
            ?.coerceAtMost(Int.MAX_VALUE.toLong())
            ?.toInt()
            ?: DEFAULT_MAX_TOKENS
        val contextWindowTokens = parsePositiveTokenCount(active?.contextWindowText)
            ?: DEFAULT_CONTEXT_WINDOW_TOKENS

        return RuntimeLlmConfig(
            provider = active?.provider.orEmpty(),
            endpoint = LlmConfigSanitizer.sanitizeEndpoint(active?.endpoint.orEmpty()),
            apiKey = LlmConfigSanitizer.sanitizeApiKey(active?.apiKey.orEmpty()),
            model = active?.model.orEmpty(),
            protocol = active?.protocol.orEmpty(),
            supportsImages = active?.supportsImages ?: false,
            prompt = active?.prompt?.trim()?.takeIf(String::isNotBlank)
                ?: doc.prompt.trim().takeIf(String::isNotBlank)
                ?: "",
            proxy = active?.proxy.orEmpty(),
            memories = memories,
            idleTimeoutSeconds = appState.llmIdleTimeoutSeconds.takeIf { it > 0L },
            retryMaxAttempts = appState.llmRetryMaxAttempts,
            maxTokens = maxTokens,
            contextWindowTokens = contextWindowTokens,
            thinkingLevel = active?.thinkingLevel.orEmpty(),
            repetitionSensitivity = RepetitionSensitivity.fromWire(appState.repetitionSensitivity),
            compactionThresholdPercent = appState.contextCompactionThresholdPercent,
            envContext = doc.envContext,
            headers = active?.headers.orEmpty(),
        )
    }

    override suspend fun listEnabledSkills(): List<RuntimeSkillMetadata> =
        settings.loadSkills().filter { it.enabled }

    override suspend fun loadSkill(id: String): RuntimeLoadedSkill? =
        settings.loadSkill(id)

    override suspend fun listMcpServers(): List<RuntimeMcpServer> {
        val raw = configStore.readJson(StoreDescriptorRegistry.TOOLS_MCP_SERVERS_ID)
        return McpSettingsCodec.parseServers(raw)
    }

    override suspend fun addMemory(value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return
        settings.withMemoriesLock {
            val current = readMainMemories()
            if (trimmed in current) return@withMemoriesLock
            val nowMs = Clock.System.now().toEpochMilliseconds()
            val encoded = MemorySettingsCodec.encodeMemories(current + trimmed, nowMs)
            configStore.writeJson(StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID, encoded)
        }
    }

    override suspend fun removeMemory(oldText: String): MemoryMutationResult {
        val needle = oldText.trim()
        if (needle.isEmpty()) return MemoryMutationResult.NotFound
        return settings.withMemoriesLock {
            val current = readMainMemories()
            val matches = current.indices.filter { current[it].contains(needle, ignoreCase = true) }
            when {
                matches.isEmpty() -> MemoryMutationResult.NotFound
                matches.map { current[it] }.distinct().size > 1 -> MemoryMutationResult.Ambiguous
                else -> {
                    val matchIndices = matches.toSet()
                    val updated = current.filterIndexed { index, _ -> index !in matchIndices }
                    val nowMs = Clock.System.now().toEpochMilliseconds()
                    val encoded = MemorySettingsCodec.encodeMemories(updated, nowMs)
                    configStore.writeJson(StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID, encoded)
                    MemoryMutationResult.Ok
                }
            }
        }
    }

    override suspend fun replaceMemory(oldText: String, content: String): MemoryMutationResult {
        val needle = oldText.trim()
        val replacement = content.trim()
        if (needle.isEmpty() || replacement.isEmpty()) return MemoryMutationResult.NotFound
        return settings.withMemoriesLock {
            val current = readMainMemories()
            val matches = current.indices.filter { current[it].contains(needle, ignoreCase = true) }
            when {
                matches.isEmpty() -> MemoryMutationResult.NotFound
                matches.map { current[it] }.distinct().size > 1 -> MemoryMutationResult.Ambiguous
                else -> {
                    val matchIndices = matches.toSet()
                    val updated = current.mapIndexed { index, item ->
                        if (index in matchIndices) replacement else item
                    }
                    val nowMs = Clock.System.now().toEpochMilliseconds()
                    val encoded = MemorySettingsCodec.encodeMemories(updated, nowMs)
                    configStore.writeJson(StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID, encoded)
                    MemoryMutationResult.Ok
                }
            }
        }
    }

    override suspend fun listCustomPyTools(): List<RuntimeCustomPyTool> = emptyList()

    override suspend fun saveCustomPyTool(
        tool: RuntimeCustomPyTool,
        overwrite: Boolean,
    ): RuntimeToolValidation {
        return RuntimeToolValidation(field = "platform", message = "Custom Python tools are unsupported on Apple")
    }

    override suspend fun deleteCustomPyTool(name: String) = Unit

    override suspend fun setCustomPyToolEnabled(name: String, enabled: Boolean) = Unit

    override suspend fun listBuiltinToolSettings(): List<RuntimeBuiltinToolSetting> =
        settings.loadBuiltinTools()

    override suspend fun setBuiltinToolEnabled(
        name: String,
        enabled: Boolean,
    ): RuntimeToolValidation? {
        return try {
            settings.setBuiltinToolEnabled(name, enabled)
            null
        } catch (e: IllegalArgumentException) {
            RuntimeToolValidation(
                field = "name",
                message = e.message ?: "Builtin tool is not registered.",
            )
        }
    }

    override suspend fun setBuiltinToolGroupEnabled(
        groupId: String,
        enabled: Boolean,
    ): RuntimeToolValidation {
        return RuntimeToolValidation(
            field = "groupId",
            message = "Builtin tool groups are not supported on Apple",
        )
    }

    override suspend fun listExecutionRules(): List<RuntimeExecutionRule> {
        val raw = configStore.readJson(StoreDescriptorRegistry.RULES_EXECUTION_ID)
        return RuleSettingsCodec.parseExecutionRules(raw)
    }

    override suspend fun listMaskingRules(): List<RuntimeMaskingRule> {
        return settings.loadMaskingRules()
    }

    private suspend fun readMemoriesFor(agentId: String): List<String> {
        val profile = settings.loadAgentProfiles().firstOrNull { it.id == agentId }
        if (profile?.memoryMode == RuntimeAgentMemoryMode.Disabled) return emptyList()
        return readMainMemories()
    }

    private suspend fun readMainMemories(): List<String> {
        val raw = configStore.readJson(StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID)
        return MemorySettingsCodec.parseMemories(raw)
    }

    private companion object {
        const val LOG_TAG = "niki914_zafiro_AppleRuntimeSettingsGateway"
    }
}

internal class AppleRuntimeHostGateway : RuntimeHostGateway {
    override suspend fun postNotification(
        title: String,
        content: String,
        uri: String?,
    ): Boolean = false
}

internal fun parsePositiveTokenCount(raw: String?): Long? {
    val cleaned = raw?.trim()?.replace(",", "")?.replace("_", "")?.lowercase()
        ?.takeIf(String::isNotBlank)
        ?: return null
    val multiplier: Long
    val numberPart: String
    when {
        cleaned.endsWith("m") -> {
            multiplier = 1_000_000L
            numberPart = cleaned.dropLast(1).trim()
        }
        cleaned.endsWith("k") -> {
            multiplier = 1_000L
            numberPart = cleaned.dropLast(1).trim()
        }
        else -> {
            multiplier = 1L
            numberPart = cleaned
        }
    }
    val numeric = numberPart.toDoubleOrNull() ?: return null
    if (!numeric.isFinite() || numeric <= 0.0) return null
    val scaled = numeric * multiplier
    if (!scaled.isFinite() || scaled <= 0.0 || scaled > Long.MAX_VALUE.toDouble()) return null
    return scaled.toLong().takeIf { it > 0L }
}
