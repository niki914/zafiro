package com.niki914.zafiro.settings.model

import com.niki914.okia.loop.RepetitionConfig

// WHY: declaration order defines UI order; wireValue is persisted so threshold tuning does not require user data migration.
enum class RepetitionSensitivity(
    val wireValue: String,
    val minUnit: Int,
    val maxRepeats: Int,
) {
    Off("off", minUnit = Int.MAX_VALUE, maxRepeats = Int.MAX_VALUE),
    Relaxed("relaxed", minUnit = 8, maxRepeats = 24),
    Loose("loose", minUnit = 6, maxRepeats = 16),
    Standard("standard", minUnit = 5, maxRepeats = 14),
    Strict("strict", minUnit = 4, maxRepeats = 10),
    Stricter("stricter", minUnit = 4, maxRepeats = 7),
    Strictest("strictest", minUnit = 3, maxRepeats = 6);

    fun toRepetitionConfig(): RepetitionConfig =
        RepetitionConfig(minUnit = minUnit, maxRepeats = maxRepeats)

    companion object {
        val DEFAULT = Loose

        fun fromWire(value: String?): RepetitionSensitivity {
            return entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) }
                ?: DEFAULT
        }
    }
}
