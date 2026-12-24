package com.niki914.zafiro.settings.model

data class RuntimeEnvContextConfig(
    val enabled: Boolean = true,
    val keys: Set<String> = DEFAULT_KEYS,
    val variables: Map<String, String> = emptyMap(),
) {
    companion object {
        const val KEY_DATE = "date"
        const val KEY_TIME = "time"
        const val KEY_DEVICE = "device"
        const val KEY_VIRTUAL_DISPLAY = "virtual_display"
        val DEFAULT_KEYS = setOf(KEY_DATE, KEY_TIME, KEY_DEVICE, KEY_VIRTUAL_DISPLAY)
    }
}
