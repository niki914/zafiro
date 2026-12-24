package com.niki914.zafiro.envcontext

import com.niki914.zafiro.api.screen.VirtualDisplayContext
import com.niki914.zafiro.settings.model.RuntimeEnvContextConfig

object EnvContextFormatter {

    private val PLACEHOLDER_REGEX = Regex("\\{\\{([a-zA-Z0-9_-]+)\\}\\}")

    fun formatVirtualDisplay(context: VirtualDisplayContext?): String? {
        if (context == null) return null
        val screenId = context.screenId.value.trim()
        if (screenId.isEmpty()) return null
        val packageName = context.packageName?.trim().orEmpty()
        val appName = context.appName?.trim().orEmpty()
        if (packageName.isEmpty()) {
            return "Virtual Display: $screenId, No App Launched"
        }
        val appLabel = if (appName.isNotEmpty() && appName != packageName) {
            "$appName ($packageName)"
        } else {
            packageName
        }
        return "Virtual Display: $screenId, Last App: $appLabel"
    }

    fun formatContextBlock(
        timestamp: Long,
        deviceState: DeviceStateSnapshot?,
        config: RuntimeEnvContextConfig,
        timeZoneId: String? = null,
        localeTag: String? = null,
        virtualDisplayText: String? = null,
    ): String? {
        if (!config.enabled || config.keys.isEmpty()) return null

        val parts = mutableListOf<String>()

        if (config.keys.contains(RuntimeEnvContextConfig.KEY_DATE)) {
            parts += formatEnvDate(timestamp, timeZoneId, localeTag)
        }
        if (config.keys.contains(RuntimeEnvContextConfig.KEY_TIME)) {
            parts += formatEnvTime(timestamp, timeZoneId, localeTag)
        }
        if (config.keys.contains(RuntimeEnvContextConfig.KEY_DEVICE)) {
            val formattedDevice = deviceState?.format().orEmpty()
            if (formattedDevice.isNotBlank()) {
                parts += formattedDevice
            }
        }
        if (config.keys.contains(RuntimeEnvContextConfig.KEY_VIRTUAL_DISPLAY)) {
            val formattedVirtualDisplay = virtualDisplayText?.trim().orEmpty()
            if (formattedVirtualDisplay.isNotEmpty()) {
                parts += formattedVirtualDisplay
            }
        }

        val customKeys = config.keys.filter {
            !isBuiltinKey(it) &&
                config.variables.containsKey(it)
        }.sorted()

        for (key in customKeys) {
            val value = config.variables[key].orEmpty()
            parts += "$key: $value"
        }

        val unknownKeys = config.keys.filter {
            !isBuiltinKey(it) &&
                !config.variables.containsKey(it)
        }.sorted()

        if (unknownKeys.isNotEmpty()) {
            parts += "Unknown Keys: ${unknownKeys.joinToString(", ")}"
        }

        if (parts.isEmpty()) return null

        return "<zfr-context>\n    ${parts.joinToString(" | ")}\n</zfr-context>"
    }

    fun replacePlaceholders(
        text: String,
        timestamp: Long,
        deviceState: DeviceStateSnapshot?,
        config: RuntimeEnvContextConfig,
        timeZoneId: String? = null,
        localeTag: String? = null,
        virtualDisplayText: String? = null,
    ): String {
        if (!text.contains("{{")) return text

        return PLACEHOLDER_REGEX.replace(text) { matchResult ->
            val key = matchResult.groupValues[1]
            when {
                key.equals(RuntimeEnvContextConfig.KEY_DATE, ignoreCase = true) ->
                    formatEnvDate(timestamp, timeZoneId, localeTag)
                key.equals(RuntimeEnvContextConfig.KEY_TIME, ignoreCase = true) ->
                    formatEnvTime(timestamp, timeZoneId, localeTag)
                key.equals(RuntimeEnvContextConfig.KEY_DEVICE, ignoreCase = true) ->
                    deviceState?.format().orEmpty()
                key.equals(RuntimeEnvContextConfig.KEY_VIRTUAL_DISPLAY, ignoreCase = true) ->
                    virtualDisplayText.orEmpty()
                config.variables.containsKey(key) ->
                    config.variables[key].orEmpty()
                else -> matchResult.value
            }
        }
    }

    fun injectIntoText(
        text: String,
        timestamp: Long,
        deviceState: DeviceStateSnapshot?,
        config: RuntimeEnvContextConfig,
        timeZoneId: String? = null,
        localeTag: String? = null,
        virtualDisplayText: String? = null,
    ): String {
        if (!config.enabled) return text

        val replaced = replacePlaceholders(
            text = text,
            timestamp = timestamp,
            deviceState = deviceState,
            config = config,
            timeZoneId = timeZoneId,
            localeTag = localeTag,
            virtualDisplayText = virtualDisplayText,
        )
        if (replaced.contains("<zfr-context>")) {
            return replaced
        }

        val block = formatContextBlock(
            timestamp = timestamp,
            deviceState = deviceState,
            config = config,
            timeZoneId = timeZoneId,
            localeTag = localeTag,
            virtualDisplayText = virtualDisplayText,
        ) ?: return replaced
        return if (replaced.isBlank()) {
            block
        } else {
            "${replaced.trimEnd()}\n\n$block"
        }
    }

    private fun isBuiltinKey(key: String): Boolean {
        return key == RuntimeEnvContextConfig.KEY_DATE ||
            key == RuntimeEnvContextConfig.KEY_TIME ||
            key == RuntimeEnvContextConfig.KEY_DEVICE ||
            key == RuntimeEnvContextConfig.KEY_VIRTUAL_DISPLAY
    }
}
