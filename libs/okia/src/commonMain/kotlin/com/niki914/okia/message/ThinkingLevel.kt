package com.niki914.okia.message

enum class ThinkingLevel(val wireValue: String) {
    OFF("none"),
    MINIMAL("minimal"),
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    XHIGH("xhigh"),
    MAX("max");

    val requestsThinking: Boolean
        get() = this != OFF

    companion object {
        val Default = HIGH

        fun fromWire(value: String?): ThinkingLevel {
            val normalized = value?.trim()?.lowercase().orEmpty()
            if (normalized.isEmpty()) return Default
            return entries.firstOrNull { it.wireValue == normalized } ?: when (normalized) {
                "off", "disabled" -> OFF
                "x-high", "extra_high", "extra-high" -> XHIGH
                else -> Default
            }
        }

        fun toWire(level: ThinkingLevel): String = level.wireValue
    }
}
