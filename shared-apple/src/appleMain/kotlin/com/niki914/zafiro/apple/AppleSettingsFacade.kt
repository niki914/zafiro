package com.niki914.zafiro.apple

import com.niki914.okia.transport.AppleHttpEngine
import com.niki914.store.ConfigStore
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.zafiro.repo.AgentSettingsCodec
import com.niki914.zafiro.repo.AppStateSettings
import com.niki914.zafiro.repo.AppStateSettingsCodec
import com.niki914.zafiro.repo.EndpointInference
import com.niki914.zafiro.repo.LlmConfigsDocument
import com.niki914.zafiro.repo.LlmConfigsSettingsCodec
import com.niki914.zafiro.repo.ModelCatalog
import com.niki914.zafiro.repo.ModelCatalogClient
import com.niki914.zafiro.repo.PinnedConversation
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.settings.model.LlmProtocol
import com.niki914.zafiro.settings.model.RuntimeAgentProfile
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
class AppleSettingsFacade internal constructor(
    private val configStore: ConfigStore,
) {
    private val llmConfigsMutex = Mutex()
    private val appStateMutex = Mutex()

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

    suspend fun loadAgentProfiles(): List<RuntimeAgentProfile> {
        val raw = configStore.readJson(StoreDescriptorRegistry.AGENT_REGISTRY_ID)
        return AgentSettingsCodec.parseRegistry(raw)
    }

    suspend fun saveAgentProfiles(profiles: List<RuntimeAgentProfile>): List<RuntimeAgentProfile> {
        val encoded = AgentSettingsCodec.encodeRegistry(profiles)
        configStore.writeJson(StoreDescriptorRegistry.AGENT_REGISTRY_ID, encoded)
        return AgentSettingsCodec.parseRegistry(encoded)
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
