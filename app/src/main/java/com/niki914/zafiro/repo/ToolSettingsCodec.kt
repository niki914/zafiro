package com.niki914.zafiro.repo

import com.niki914.zafiro.repo.SettingsJsonCodecUtils.array
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.longClamped
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.orEmptyObjects
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.parseObject
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.string
import com.niki914.zafiro.repo.SettingsJsonCodecUtils.stringNonBlankOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import com.niki914.zafiro.settings.model.RuntimeCustomPyTool as CustomPyTool

internal object ToolSettingsCodec {
    // WHY: v2 stores per-tool booleans only; version is for audit and unknown tool names are ignored on read.
    fun parseBuiltinEnabled(json: String): Map<String, Boolean> {
        val enabled = parseObject(json)[ENABLED_KEY] as? JsonObject ?: return emptyMap()
        return enabled.mapNotNull { (toolName, value) ->
            (value as? JsonPrimitive)?.booleanOrNull?.let { toolName to it }
        }.toMap()
    }

    fun encodeBuiltinEnabled(enabled: Map<String, Boolean>): String {
        val flags = enabled.mapValues { (_, isEnabled) -> JsonPrimitive(isEnabled) }
        return JsonObject(
            mapOf(
                VERSION_KEY to JsonPrimitive(BUILTIN_VERSION),
                ENABLED_KEY to JsonObject(flags),
            )
        ).toString()
    }

    fun parseCustomPyTools(json: String): List<CustomPyTool> {
        return parseObject(json)
            .array(TOOLS_KEY)
            .orEmptyObjects()
            .mapNotNull { obj ->
                val name = obj.stringNonBlankOrNull(NAME_KEY) ?: return@mapNotNull null
                val code = obj.stringNonBlankOrNull(CODE_KEY) ?: return@mapNotNull null
                CustomPyTool(
                    name = name,
                    code = code,
                    description = obj.string(DESCRIPTION_KEY),
                    schemaJson = obj.string(SCHEMA_KEY),
                    enabled = (obj[ENABLED_KEY] as? JsonPrimitive)?.booleanOrNull ?: true,
                    // WHY: clamp timeoutMs on read because negative values throw in withTimeout and huge values never time out.
                    timeoutMs = obj.longClamped(
                        TIMEOUT_KEY,
                        default = CustomPyTool.DEFAULT_CUSTOM_PY_TOOL_TIMEOUT_MS,
                        min = CustomPyTool.MIN_CUSTOM_PY_TOOL_TIMEOUT_MS,
                        max = CustomPyTool.MAX_CUSTOM_PY_TOOL_TIMEOUT_MS,
                    ),
                )
            }
    }

    fun encodeCustomPyTools(tools: List<CustomPyTool>): String {
        return JsonObject(
            mapOf(
                TOOLS_KEY to JsonArray(
                    tools.map { tool ->
                        JsonObject(
                            mapOf(
                                NAME_KEY to JsonPrimitive(tool.name),
                                CODE_KEY to JsonPrimitive(tool.code),
                                DESCRIPTION_KEY to JsonPrimitive(tool.description),
                                SCHEMA_KEY to JsonPrimitive(tool.schemaJson),
                                ENABLED_KEY to JsonPrimitive(tool.enabled),
                                TIMEOUT_KEY to JsonPrimitive(tool.timeoutMs),
                            )
                        )
                    }
                )
            )
        ).toString()
    }

    private const val VERSION_KEY = "version"
    private const val BUILTIN_VERSION = 2
    private const val ENABLED_KEY = "enabled"
    private const val TOOLS_KEY = "tools"
    private const val NAME_KEY = "name"
    private const val DESCRIPTION_KEY = "description"
    private const val CODE_KEY = "code"
    private const val SCHEMA_KEY = "schema"
    private const val TIMEOUT_KEY = "timeout_ms"
}
