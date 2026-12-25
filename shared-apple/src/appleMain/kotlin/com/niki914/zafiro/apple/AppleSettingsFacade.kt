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
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.settings.model.LlmProtocol
import com.niki914.zafiro.settings.model.RuntimeAgentProfile

class AppleSettingsFacade internal constructor(
    private val configStore: ConfigStore,
) {
    suspend fun loadLlmConfigs(): LlmConfigsDocument {
        val raw = configStore.readJson(StoreDescriptorRegistry.LLM_CONFIGS_ID)
        return LlmConfigsSettingsCodec.parse(raw)
    }

    suspend fun saveLlmConfigs(document: LlmConfigsDocument): LlmConfigsDocument {
        val encoded = LlmConfigsSettingsCodec.encode(document)
        configStore.writeJson(StoreDescriptorRegistry.LLM_CONFIGS_ID, encoded)
        return LlmConfigsSettingsCodec.parse(encoded)
    }

    suspend fun upsertLlmConfig(
        config: SavedLlmConfig,
        activate: Boolean = false,
    ): LlmConfigsDocument {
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
        return saveLlmConfigs(
            current.copy(
                activeId = nextActiveId,
                configs = updatedConfigs,
            )
        )
    }

    suspend fun deleteLlmConfig(configId: String): LlmConfigsDocument {
        val current = loadLlmConfigs()
        val remaining = current.configs.filterNot { it.id == configId }
        val nextActiveId = if (current.activeId == configId) {
            remaining.firstOrNull()?.id
        } else {
            current.activeId?.takeIf { id -> remaining.any { it.id == id } }
        }
        return saveLlmConfigs(
            current.copy(
                activeId = nextActiveId,
                configs = remaining,
            )
        )
    }

    suspend fun setActiveLlmConfig(configId: String?): LlmConfigsDocument {
        val current = loadLlmConfigs()
        val normalized = configId?.trim()?.takeIf(String::isNotBlank)
        if (normalized != null) {
            require(current.configs.any { it.id == normalized }) {
                "Unknown LLM config id=$normalized"
            }
        }
        return saveLlmConfigs(current.copy(activeId = normalized))
    }

    suspend fun loadAppState(): AppStateSettings {
        val raw = configStore.readJson(StoreDescriptorRegistry.APP_STATE_ID)
        return AppStateSettingsCodec.parse(raw)
    }

    suspend fun saveAppState(state: AppStateSettings): AppStateSettings {
        val encoded = AppStateSettingsCodec.encode(state)
        configStore.writeJson(StoreDescriptorRegistry.APP_STATE_ID, encoded)
        return AppStateSettingsCodec.parse(encoded)
    }

    suspend fun updateLastOpenedConversationId(conversationId: String?) {
        val current = loadAppState()
        val normalized = conversationId.orEmpty()
        if (current.lastOpenedConversationId == normalized) return
        saveAppState(current.copy(lastOpenedConversationId = normalized))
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
