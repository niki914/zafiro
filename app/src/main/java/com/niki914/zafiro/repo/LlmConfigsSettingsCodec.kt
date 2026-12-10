package com.niki914.zafiro.repo

import com.niki914.zafiro.repo.SettingsJsonCodecUtils.array
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.boolean
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.long
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.obj
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.orEmptyObjects
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.parseObject
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.string
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.stringNonBlankOrNull
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.stringValues
import com.niki914.zafiro.settings.model.RuntimeEnvContextConfig
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class AvailableModelSource(val wireId: String) {
    Custom("custom"),
    Remote("remote");

    companion object {
        fun fromWire(wire: String?): AvailableModelSource {
            return entries.firstOrNull { it.wireId.equals(wire, ignoreCase = true) } ?: Custom
        }
    }
}

data class AvailableModelItem(
    val id: String,
    val source: AvailableModelSource = AvailableModelSource.Custom,
)

data class SavedLlmConfig(
    val id: String,
    val name: String,
    val provider: String,
    val endpoint: String,
    val apiKey: String,
    val model: String,
    val availableModels: List<AvailableModelItem> = emptyList(),
    val protocol: String,
    val supportsImages: Boolean = false,
    val prompt: String = "",
    val proxy: String,
    val thinkingLevel: String = "",
    val maxTokensText: String = "",
    val contextWindowText: String = "",
    val headers: Map<String, String> = emptyMap(),
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

internal object LlmConfigSanitizer {
    fun sanitizeApiKey(raw: String): String {
        return raw.replace("\r", "").replace("\n", "").trim()
    }

    fun sanitizeEndpoint(raw: String): String {
        return raw.replace("\r", "").replace("\n", "").trim().trimEnd('/')
    }

    fun isValidHeaderName(name: String): Boolean {
        if (name.isEmpty()) return false
        return name.all { ch -> ch in '\u0021'..'\u007e' }
    }

    fun isValidHeaderValue(value: String): Boolean {
        return value.all { ch -> ch == '\t' || ch in '\u0020'..'\u007e' || ch in '\u0080'..'\u00ff' }
    }

    fun sanitizeHeaders(raw: Map<String, String>): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val byLowerKey = linkedMapOf<String, Pair<String, String>>()
        for ((rawKey, rawValue) in raw) {
            val key = rawKey.replace("\r", "").replace("\n", "").trim()
            val value = rawValue.replace("\r", "").replace("\n", "").trim()
            if (isValidHeaderName(key) && isValidHeaderValue(value)) {
                byLowerKey[key.lowercase()] = key to value
            }
        }
        return byLowerKey.values.toMap()
    }
}

data class LlmConfigsDocument(
    val activeId: String? = null,
    val prompt: String = "",
    val envContext: RuntimeEnvContextConfig = RuntimeEnvContextConfig(),
    val configs: List<SavedLlmConfig> = emptyList(),
) {
    fun activeConfig(): SavedLlmConfig? {
        return configs.firstOrNull { it.id == activeId }
    }
}

internal object LlmConfigsSettingsCodec {
    fun parse(json: String): LlmConfigsDocument {
        val root = parseObject(json)
        return LlmConfigsDocument(
            activeId = root.stringNonBlankOrNull(ACTIVE_ID_KEY),
            prompt = root.string(PROMPT_KEY),
            envContext = parseEnvContext(root.obj(ENV_CONTEXT_KEY)),
            configs = root.array(CONFIGS_KEY).orEmptyObjects().mapNotNull(::parseConfig),
        )
    }

    fun encode(document: LlmConfigsDocument): String {
        return JsonObject(
            mapOf(
                ACTIVE_ID_KEY to JsonPrimitive(document.activeId.orEmpty()),
                PROMPT_KEY to JsonPrimitive(document.prompt),
                ENV_CONTEXT_KEY to encodeEnvContext(document.envContext),
                CONFIGS_KEY to JsonArray(
                    document.configs.map(::encodeConfig)
                ),
            )
        ).toString()
    }

    private fun parseEnvContext(obj: JsonObject?): RuntimeEnvContextConfig {
        if (obj == null) return RuntimeEnvContextConfig()
        val enabled = obj.boolean(ENV_ENABLED_KEY, default = true)
        val rawKeys = (obj[ENV_KEYS_KEY] as? JsonArray)?.stringValues().orEmpty()
        val keys = rawKeys
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()
        val rawVariables = (obj[ENV_VARIABLES_KEY] as? JsonObject)?.let { varObj ->
            varObj.mapValues { (_, value) -> (value as? JsonPrimitive)?.contentOrNull.orEmpty() }
        } ?: emptyMap()
        val variables = rawVariables
            .mapNotNull { (k, v) ->
                val trimmed = k.trim()
                if (trimmed.isNotBlank() &&
                    trimmed != RuntimeEnvContextConfig.KEY_DATE &&
                    trimmed != RuntimeEnvContextConfig.KEY_TIME &&
                    trimmed != RuntimeEnvContextConfig.KEY_DEVICE &&
                    trimmed != RuntimeEnvContextConfig.KEY_VIRTUAL_DISPLAY
                ) {
                    trimmed to v.trim()
                } else null
            }
            .toMap()
        return RuntimeEnvContextConfig(
            enabled = enabled,
            keys = keys,
            variables = variables,
        )
    }

    private fun encodeEnvContext(config: RuntimeEnvContextConfig): JsonObject {
        val sanitizedKeys = config.keys.map { it.trim() }.filter { it.isNotBlank() }
        val sanitizedVariables = config.variables
            .mapNotNull { (k, v) ->
                val trimmed = k.trim()
                if (trimmed.isNotBlank() &&
                    trimmed != RuntimeEnvContextConfig.KEY_DATE &&
                    trimmed != RuntimeEnvContextConfig.KEY_TIME &&
                    trimmed != RuntimeEnvContextConfig.KEY_DEVICE &&
                    trimmed != RuntimeEnvContextConfig.KEY_VIRTUAL_DISPLAY
                ) {
                    trimmed to v.trim()
                } else null
            }
            .toMap()
        return JsonObject(
            mapOf(
                ENV_ENABLED_KEY to JsonPrimitive(config.enabled),
                ENV_KEYS_KEY to JsonArray(sanitizedKeys.map { JsonPrimitive(it) }),
                ENV_VARIABLES_KEY to JsonObject(sanitizedVariables.mapValues { JsonPrimitive(it.value) }),
            )
        )
    }

    private fun parseConfig(obj: JsonObject): SavedLlmConfig? {
        val id = obj.stringNonBlankOrNull(ID_KEY) ?: return null
        return SavedLlmConfig(
            id = id,
            name = obj.string(NAME_KEY).trim(),
            provider = obj.string(PROVIDER_KEY),
            endpoint = LlmConfigSanitizer.sanitizeEndpoint(obj.string(ENDPOINT_KEY)),
            apiKey = LlmConfigSanitizer.sanitizeApiKey(obj.string(API_KEY_KEY)),
            model = obj.string(MODEL_KEY),
            availableModels = (obj[AVAILABLE_MODELS_KEY] as? JsonArray)?.mapNotNull { element ->
                when (element) {
                    is JsonObject -> {
                        val id = element.string("id").trim()
                        val source = AvailableModelSource.fromWire(element.string("source"))
                        if (id.isNotBlank()) AvailableModelItem(id, source) else null
                    }
                    is JsonPrimitive -> {
                        val id = element.contentOrNull?.trim().orEmpty()
                        if (id.isNotBlank()) AvailableModelItem(id, AvailableModelSource.Custom) else null
                    }
                    else -> null
                }
            }.orEmpty(),
            protocol = obj.string(PROTOCOL_KEY),
            supportsImages = obj.boolean(SUPPORTS_IMAGES_KEY, default = false),
            prompt = obj.string(PROMPT_KEY),
            proxy = obj.string(PROXY_KEY),
            thinkingLevel = obj.string(THINKING_LEVEL_KEY),
            // WHY: numeric JSON values are read as literal strings; blank or "0" means unset.
            maxTokensText = obj.string(MAX_TOKENS_KEY).trim().takeUnless { it == "0" }.orEmpty(),
            contextWindowText = obj.string(CONTEXT_WINDOW_TOKENS_KEY).trim()
                .takeUnless { it == "0" }.orEmpty(),
            headers = LlmConfigSanitizer.sanitizeHeaders(
                obj.obj(HEADERS_KEY)
                    ?.mapNotNull { (key, value) ->
                        val primitive = value as? JsonPrimitive ?: return@mapNotNull null
                        if (!primitive.isString) return@mapNotNull null
                        primitive.contentOrNull?.let { headerValue -> key to headerValue }
                    }
                    ?.toMap()
                    .orEmpty()
            ),
            createdAt = obj.long(CREATED_AT_KEY, 0L),
            updatedAt = obj.long(UPDATED_AT_KEY, 0L),
        )
    }

    private fun encodeConfig(config: SavedLlmConfig): JsonObject {
        return JsonObject(
            mapOf(
                ID_KEY to JsonPrimitive(config.id),
                NAME_KEY to JsonPrimitive(config.name),
                PROVIDER_KEY to JsonPrimitive(config.provider),
                ENDPOINT_KEY to JsonPrimitive(LlmConfigSanitizer.sanitizeEndpoint(config.endpoint)),
                API_KEY_KEY to JsonPrimitive(LlmConfigSanitizer.sanitizeApiKey(config.apiKey)),
                MODEL_KEY to JsonPrimitive(config.model),
                AVAILABLE_MODELS_KEY to JsonArray(
                    config.availableModels.map { item ->
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive(item.id),
                                "source" to JsonPrimitive(item.source.wireId),
                            )
                        )
                    }
                ),
                PROTOCOL_KEY to JsonPrimitive(config.protocol),
                SUPPORTS_IMAGES_KEY to JsonPrimitive(config.supportsImages),
                PROMPT_KEY to JsonPrimitive(config.prompt),
                PROXY_KEY to JsonPrimitive(config.proxy),
                THINKING_LEVEL_KEY to JsonPrimitive(config.thinkingLevel),
                MAX_TOKENS_KEY to JsonPrimitive(config.maxTokensText),
                CONTEXT_WINDOW_TOKENS_KEY to JsonPrimitive(config.contextWindowText),
                HEADERS_KEY to JsonObject(
                    LlmConfigSanitizer.sanitizeHeaders(config.headers)
                        .mapValues { (_, value) -> JsonPrimitive(value) }
                ),
                CREATED_AT_KEY to JsonPrimitive(config.createdAt),
                UPDATED_AT_KEY to JsonPrimitive(config.updatedAt),
            )
        )
    }

    private const val ACTIVE_ID_KEY = "active_id"
    private const val PROMPT_KEY = "prompt"
    private const val ENV_CONTEXT_KEY = "env_context"
    private const val ENV_ENABLED_KEY = "enabled"
    private const val ENV_KEYS_KEY = "keys"
    private const val ENV_VARIABLES_KEY = "variables"
    private const val CONFIGS_KEY = "configs"
    private const val ID_KEY = "id"
    private const val NAME_KEY = "name"
    private const val PROVIDER_KEY = "provider"
    private const val ENDPOINT_KEY = "endpoint"
    private const val API_KEY_KEY = "api_key"
    private const val MODEL_KEY = "model"
    private const val AVAILABLE_MODELS_KEY = "available_models"
    private const val PROTOCOL_KEY = "protocol"
    private const val SUPPORTS_IMAGES_KEY = "supports_images"
    private const val PROXY_KEY = "proxy"
    private const val THINKING_LEVEL_KEY = "thinking_level"
    private const val MAX_TOKENS_KEY = "max_tokens"
    private const val CONTEXT_WINDOW_TOKENS_KEY = "context_window_tokens"
    private const val HEADERS_KEY = "headers"
    private const val CREATED_AT_KEY = "created_at"
    private const val UPDATED_AT_KEY = "updated_at"
}
