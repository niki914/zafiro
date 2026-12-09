package com.niki914.uikit.screen

sealed interface TopBarLoad {
    data object None : TopBarLoad

    data object Indeterminate : TopBarLoad

    @ConsistentCopyVisibility
    data class Determinate internal constructor(val fraction: Float) : TopBarLoad

    companion object {
        fun determinate(fraction: Float): Determinate {
            val safe = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
            return Determinate(safe)
        }
    }
}
