package com.niki914.zafiro.apple

import com.niki914.okia.transport.AppleHttpEngine
import com.niki914.store.ConfigStore
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.repo.AgentSettingsCodec
import com.niki914.zafiro.repo.AppStateSettings
import com.niki914.zafiro.repo.AppStateSettingsCodec
import com.niki914.zafiro.repo.EndpointInference
import com.niki914.zafiro.repo.LlmConfigsDocument
import com.niki914.zafiro.repo.LlmConfigsSettingsCodec
import com.niki914.zafiro.repo.LocalSettingsDefaults
import com.niki914.zafiro.repo.McpSettingsCodec
import com.niki914.zafiro.repo.MemorySettingsCodec
import com.niki914.zafiro.repo.ModelCatalog
import com.niki914.zafiro.repo.ModelCatalogClient
import com.niki914.zafiro.repo.PinnedConversation
import com.niki914.zafiro.repo.RuleSettingsCodec
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.repo.ToolSettingsCodec
import com.niki914.zafiro.settings.model.LlmProtocol
import com.niki914.zafiro.settings.model.RepetitionSensitivity
import com.niki914.zafiro.settings.model.RuntimeAgentProfile
import com.niki914.zafiro.settings.model.RuntimeBuiltinToolSetting
import com.niki914.zafiro.settings.model.RuntimeEnvContextConfig
import com.niki914.zafiro.settings.model.RuntimeLoadedSkill
import com.niki914.zafiro.settings.model.RuntimeMaskingRule
import com.niki914.zafiro.settings.model.RuntimeMcpServer
import com.niki914.zafiro.settings.model.RuntimeSkillMetadata
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class AppleSettingsFacade internal constructor(
    private val configStore: ConfigStore,
    private val skillRepository: AppleSkillRepository,
    private val builtinTools: List<BuiltinTool>,
) {
    private val llmConfigsMutex = Mutex()
    private val appStateMutex = Mutex()
    private val memoriesMutex = Mutex()
    private val maskingRulesMutex = Mutex()
    private val builtinToolsMutex = Mutex()
    private val mcpServersMutex = Mutex()

    suspend fun loadLlmConfigs(): LlmConfigsDocument {
        val raw = configStore.readJson(StoreDescriptorRegistry.LLM_CONFIGS_ID)
        return LlmConfigsSettingsCodec.parse(raw)
    }

    suspend fun saveLlmConfigs(document: LlmConfigsDocument): LlmConfigsDocument {
        return llmConfigsMutex.withLock {
            saveLlmConfigsLocked(document)
        }
    }

    private suspend fun saveLlmConfigsLocked(document: LlmConfigsDocument): LlmConfigsDocument {
        val encoded = LlmConfigsSettingsCodec.encode(document)
        configStore.writeJson(StoreDescriptorRegistry.LLM_CONFIGS_ID, encoded)
        return LlmConfigsSettingsCodec.parse(encoded)
    }

    suspend fun upsertLlmConfig(
        config: SavedLlmConfig,
        activate: Boolean = false,
    ): LlmConfigsDocument = llmConfigsMutex.withLock {
        require(config.id.isNotBlank()) { "config.id must not be blank" }
        val current = loadLlmConfigs()
        val index = current.configs.indexOfFirst { it.id == config.id }
        val updatedConfigs = if (index >= 0) {
            current.configs.toMutableList().apply { set(index, config) }
        } else {
            current.configs + config
        }
        val activeStillPresent = current.activeId != null &&
            updatedConfigs.any { it.id == current.activeId }
        val nextActiveId = when {
            activate -> config.id
            activeStillPresent -> current.activeId
            else -> config.id
        }
        saveLlmConfigsLocked(
            current.copy(
                activeId = nextActiveId,
                configs = updatedConfigs,
            )
        )
    }

    suspend fun deleteLlmConfig(configId: String): LlmConfigsDocument = llmConfigsMutex.withLock {
        val current = loadLlmConfigs()
        val remaining = current.configs.filterNot { it.id == configId }
        val nextActiveId = if (current.activeId == configId) {
            remaining.firstOrNull()?.id
        } else {
            current.activeId?.takeIf { id -> remaining.any { it.id == id } }
        }
        saveLlmConfigsLocked(
            current.copy(
                activeId = nextActiveId,
                configs = remaining,
            )
        )
    }

    suspend fun setActiveLlmConfig(configId: String?): LlmConfigsDocument = llmConfigsMutex.withLock {
        val current = loadLlmConfigs()
        val normalized = configId?.trim()?.takeIf(String::isNotBlank)
        if (normalized != null) {
            require(current.configs.any { it.id == normalized }) {
                "Unknown LLM config id=$normalized"
            }
        }
        saveLlmConfigsLocked(current.copy(activeId = normalized))
    }

    suspend fun updateConfigModel(
        configId: String,
        modelId: String,
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): LlmConfigsDocument = llmConfigsMutex.withLock {
        val targetId = configId.trim()
        val targetModel = modelId.trim()
        val current = loadLlmConfigs()
        if (targetId.isBlank() || targetModel.isBlank()) return@withLock current
        val existing = current.configs.firstOrNull { it.id == targetId } ?: return@withLock current
        if (existing.model == targetModel) return@withLock current
        val updatedConfigs = current.configs.map { config ->
            if (config.id == targetId) {
                config.copy(model = targetModel, updatedAt = nowMs)
            } else {
                config
            }
        }
        saveLlmConfigsLocked(current.copy(configs = updatedConfigs))
    }

    suspend fun updateThinkingLevel(
        configId: String,
        wireValue: String,
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): LlmConfigsDocument = llmConfigsMutex.withLock {
        val targetId = configId.trim()
        val targetWire = wireValue.trim()
        val current = loadLlmConfigs()
        if (targetId.isBlank()) return@withLock current
        val existing = current.configs.firstOrNull { it.id == targetId } ?: return@withLock current
        if (existing.thinkingLevel == targetWire) return@withLock current
        val updatedConfigs = current.configs.map { config ->
            if (config.id == targetId) {
                config.copy(thinkingLevel = targetWire, updatedAt = nowMs)
            } else {
                config
            }
        }
        saveLlmConfigsLocked(current.copy(configs = updatedConfigs))
    }

    suspend fun loadAppState(): AppStateSettings {
        val raw = configStore.readJson(StoreDescriptorRegistry.APP_STATE_ID)
        return AppStateSettingsCodec.parse(raw)
    }

    suspend fun saveAppState(state: AppStateSettings): AppStateSettings {
        return appStateMutex.withLock {
            saveAppStateLocked(state)
        }
    }

    private suspend fun saveAppStateLocked(state: AppStateSettings): AppStateSettings {
        val encoded = AppStateSettingsCodec.encode(state)
        configStore.writeJson(StoreDescriptorRegistry.APP_STATE_ID, encoded)
        return AppStateSettingsCodec.parse(encoded)
    }

    suspend fun updateLastOpenedConversationId(conversationId: String?) = appStateMutex.withLock {
        val current = loadAppState()
        val normalized = conversationId.orEmpty()
        if (current.lastOpenedConversationId == normalized) return@withLock
        saveAppStateLocked(current.copy(lastOpenedConversationId = normalized))
    }

    suspend fun updateDraftText(text: String): AppStateSettings = appStateMutex.withLock {
        val current = loadAppState()
        if (current.draftText == text) return@withLock current
        saveAppStateLocked(current.copy(draftText = text))
    }

    suspend fun setConversationPinned(
        conversationId: String,
        pinned: Boolean,
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): AppStateSettings = appStateMutex.withLock {
        val id = conversationId.trim()
        val current = loadAppState()
        if (id.isEmpty()) return@withLock current
        val remaining = current.pinnedConversations.filterNot { it.id == id }
        val updated = if (pinned) remaining + PinnedConversation(id = id, pinnedAt = nowMs) else remaining
        saveAppStateLocked(current.copy(pinnedConversations = updated))
    }

    suspend fun updateModelChooserStyle(style: String): AppStateSettings = appStateMutex.withLock {
        val normalized = when (style) {
            "detailed", "compact" -> style
            else -> "detailed"
        }
        val current = loadAppState()
        if (current.modelChooserStyle == normalized) return@withLock current
        saveAppStateLocked(current.copy(modelChooserStyle = normalized))
    }

    suspend fun updateThemeMode(mode: String): AppStateSettings = appStateMutex.withLock {
        val candidate = mode.trim().lowercase()
        val normalized = when (candidate) {
            "system", "light", "dark" -> candidate
            else -> "light"
        }
        val current = loadAppState()
        if (current.themeMode == normalized) return@withLock current
        saveAppStateLocked(current.copy(themeMode = normalized))
    }

    suspend fun updateMarkdownScale(scale: Float): AppStateSettings = appStateMutex.withLock {
        val sanitized = if (scale.isFinite()) scale.coerceIn(0.6f, 1.4f) else 1.0f
        val current = loadAppState()
        if (current.markdownScale == sanitized) return@withLock current
        saveAppStateLocked(current.copy(markdownScale = sanitized))
    }

    suspend fun updateGeneralPreferences(
        loadLastConversationOnStartup: Boolean,
        alwaysShowMessageActions: Boolean,
        alwaysShowDetailedToolOutput: Boolean,
    ): AppStateSettings = appStateMutex.withLock {
        val current = loadAppState()
        if (current.loadLastConversationOnStartup == loadLastConversationOnStartup &&
            current.alwaysShowMessageActions == alwaysShowMessageActions &&
            current.alwaysShowDetailedToolOutput == alwaysShowDetailedToolOutput
        ) {
            return@withLock current
        }
        saveAppStateLocked(
            current.copy(
                loadLastConversationOnStartup = loadLastConversationOnStartup,
                alwaysShowMessageActions = alwaysShowMessageActions,
                alwaysShowDetailedToolOutput = alwaysShowDetailedToolOutput,
            )
        )
    }

    suspend fun updateRuntimeControl(
        idleTimeoutSeconds: Long,
        retryMaxAttempts: Int,
        repetitionSensitivity: String,
        compactionThresholdPercent: Int,
        keepScreenOn: Boolean,
    ): AppStateSettings = appStateMutex.withLock {
        val sanitizedIdle = idleTimeoutSeconds.coerceIn(0L, 120L)
        val sanitizedRetry = retryMaxAttempts.coerceIn(0, 5)
        val sanitizedRepetition = RepetitionSensitivity.fromWire(repetitionSensitivity).wireValue
        val sanitizedCompaction = if (compactionThresholdPercent <= 0) {
            0
        } else {
            compactionThresholdPercent.coerceIn(30, 95)
        }
        val current = loadAppState()
        saveAppStateLocked(
            current.copy(
                llmIdleTimeoutSeconds = sanitizedIdle,
                llmRetryMaxAttempts = sanitizedRetry,
                repetitionSensitivity = sanitizedRepetition,
                contextCompactionThresholdPercent = sanitizedCompaction,
                keepScreenOn = keepScreenOn,
            )
        )
    }

    suspend fun loadMemories(): List<String> {
        val raw = configStore.readJson(StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID)
        return MemorySettingsCodec.parseMemories(raw)
    }

    internal suspend fun <T> withMemoriesLock(block: suspend () -> T): T =
        memoriesMutex.withLock { block() }

    suspend fun saveMemories(
        memories: List<String>,
        nowMs: Long = Clock.System.now().toEpochMilliseconds(),
    ): List<String> = memoriesMutex.withLock {
        val cleaned = memories.map(String::trim).filter(String::isNotBlank)
        val encoded = MemorySettingsCodec.encodeMemories(cleaned, nowMs)
        configStore.writeJson(StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID, encoded)
        MemorySettingsCodec.parseMemories(encoded)
    }

    suspend fun saveEnvContext(config: RuntimeEnvContextConfig): LlmConfigsDocument =
        llmConfigsMutex.withLock {
            val current = loadLlmConfigs()
            saveLlmConfigsLocked(current.copy(envContext = config))
        }

    suspend fun loadMaskingRules(): List<RuntimeMaskingRule> {
        val raw = configStore.readJson(StoreDescriptorRegistry.RULES_MASKING_ID)
        return parseMaskingRulesWithDefaults(raw)
    }

    suspend fun saveMaskingRules(rules: List<RuntimeMaskingRule>): List<RuntimeMaskingRule> =
        maskingRulesMutex.withLock {
            val encoded = encodeMaskingRulesForWrite(rules)
            configStore.writeJson(StoreDescriptorRegistry.RULES_MASKING_ID, encoded)
            RuleSettingsCodec.parseMaskingRules(encoded)
        }

    suspend fun loadAgentProfiles(): List<RuntimeAgentProfile> {
        val raw = configStore.readJson(StoreDescriptorRegistry.AGENT_REGISTRY_ID)
        return AgentSettingsCodec.parseRegistry(raw)
    }

    suspend fun saveAgentProfiles(profiles: List<RuntimeAgentProfile>): List<RuntimeAgentProfile> {
        val encoded = AgentSettingsCodec.encodeRegistry(profiles)
        configStore.writeJson(StoreDescriptorRegistry.AGENT_REGISTRY_ID, encoded)
        return AgentSettingsCodec.parseRegistry(encoded)
    }

    suspend fun loadBuiltinTools(): List<RuntimeBuiltinToolSetting> {
        val flags = ToolSettingsCodec.parseBuiltinEnabled(
            configStore.readJson(StoreDescriptorRegistry.TOOLS_BUILTIN_ID)
        )
        return builtinTools.sortedBy { it.name }.map { tool ->
            RuntimeBuiltinToolSetting(
                name = tool.name,
                description = tool.description,
                enabled = flags[tool.name] ?: tool.defaultEnabled,
            )
        }
    }

    @Throws(Exception::class)
    suspend fun setBuiltinToolEnabled(
        name: String,
        enabled: Boolean,
    ): List<RuntimeBuiltinToolSetting> = builtinToolsMutex.withLock {
        require(builtinTools.any { it.name == name }) {
            "Builtin tool is not registered: $name"
        }
        val knownNames = builtinTools.mapTo(HashSet()) { it.name }
        val flags = ToolSettingsCodec.parseBuiltinEnabled(
            configStore.readJson(StoreDescriptorRegistry.TOOLS_BUILTIN_ID)
        ).filterKeys { it in knownNames }.toMutableMap()
        flags[name] = enabled
        configStore.writeJson(
            StoreDescriptorRegistry.TOOLS_BUILTIN_ID,
            ToolSettingsCodec.encodeBuiltinEnabled(flags),
        )
        loadBuiltinTools()
    }

    suspend fun loadSkills(): List<RuntimeSkillMetadata> = skillRepository.listAll()

    suspend fun loadSkill(id: String): RuntimeLoadedSkill? = skillRepository.load(id)

    @Throws(Exception::class)
    suspend fun setSkillEnabled(
        id: String,
        enabled: Boolean,
    ): List<RuntimeSkillMetadata> = skillRepository.setEnabled(id, enabled)

    @Throws(Exception::class)
    suspend fun saveSkillContent(
        id: String,
        content: String,
    ): RuntimeLoadedSkill = skillRepository.saveContent(id, content)

    @Throws(Exception::class)
    suspend fun deleteSkill(id: String): List<RuntimeSkillMetadata> = skillRepository.delete(id)

    @Throws(Exception::class)
    suspend fun importSkill(
        sourceDirPath: String,
        overwrite: Boolean = false,
    ): AppleSkillImportResult = skillRepository.importSkill(sourceDirPath, overwrite)

    suspend fun loadMcpServers(): List<RuntimeMcpServer> {
        val raw = configStore.readJson(StoreDescriptorRegistry.TOOLS_MCP_SERVERS_ID)
        return McpSettingsCodec.parseServers(raw)
    }

    @Throws(Exception::class)
    suspend fun saveMcpServers(servers: List<RuntimeMcpServer>): List<RuntimeMcpServer> =
        mcpServersMutex.withLock {
            saveMcpServersLocked(servers)
        }

    @Throws(Exception::class)
    suspend fun upsertMcpServer(
        previousName: String?,
        server: RuntimeMcpServer,
    ): List<RuntimeMcpServer> = mcpServersMutex.withLock {
        val trimmedName = server.name.trim()
        val trimmedUrl = server.url.trim()
        require(trimmedName.isNotBlank()) { "MCP server name must not be blank" }
        require(trimmedUrl.isNotBlank()) { "MCP server URL must not be blank" }
        val prevTrimmed = previousName?.trim()?.takeIf(String::isNotBlank)
        val current = loadMcpServers()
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
        saveMcpServersLocked(updated)
    }

    @Throws(Exception::class)
    suspend fun deleteMcpServer(name: String): List<RuntimeMcpServer> =
        mcpServersMutex.withLock {
            val remaining = loadMcpServers().filterNot { it.name == name }
            saveMcpServersLocked(remaining)
        }

    @Throws(Exception::class)
    suspend fun setMcpServerEnabled(
        name: String,
        enabled: Boolean,
    ): List<RuntimeMcpServer> = mcpServersMutex.withLock {
        val updated = loadMcpServers().map { server ->
            if (server.name == name) server.copy(enabled = enabled) else server
        }
        saveMcpServersLocked(updated)
    }

    private suspend fun saveMcpServersLocked(servers: List<RuntimeMcpServer>): List<RuntimeMcpServer> {
        val encoded = McpSettingsCodec.encodeServers(servers)
        configStore.writeJson(StoreDescriptorRegistry.TOOLS_MCP_SERVERS_ID, encoded)
        return McpSettingsCodec.parseServers(encoded)
    }

    @Throws(Exception::class)
    suspend fun fetchModelCatalog(
        endpoint: String,
        apiKey: String,
        protocol: LlmProtocol,
        headers: Map<String, String> = emptyMap(),
        proxy: String = "",
    ): ModelCatalog {
        val modelsUrl = EndpointInference.modelsUrl(endpoint, protocol)
            ?: error("Unable to infer models URL from endpoint")
        val engine = AppleHttpEngine(proxyUrl = proxy)
        return try {
            ModelCatalogClient.fetch(
                httpEngine = engine,
                modelsUrl = modelsUrl,
                apiKey = apiKey,
                protocol = protocol,
                headers = headers,
            )
        } finally {
            engine.close()
        }
    }
}

private const val UNINITIALIZED_EMPTY_RULES_JSON = """{"rules":[]}"""
private const val EXPLICIT_EMPTY_RULES_JSON = """{"rules":[],"_explicit":true}"""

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
