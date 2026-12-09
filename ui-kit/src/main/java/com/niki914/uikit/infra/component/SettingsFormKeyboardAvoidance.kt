package com.niki914.uikit.infra.component

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect

// WHY: scoped to settings forms so IME avoidance does not affect the shared text field container (chat composer / dialogs).
@Stable
internal class SettingsFormKeyboardAvoidance {
    var activeKey: Any? by mutableStateOf(null)
        private set

    // WHY: activeBounds is intentionally non-State so layout/scroll updates do not recompose callers; the avoidance loop reads it per frame.
    internal var activeBounds: Rect? = null

    internal fun request(key: Any) {
        activeKey = key
    }

    internal fun release(key: Any) {
        if (activeKey === key) {
            activeKey = null
            activeBounds = null
        }
    }
}

internal val LocalSettingsFormKeyboardAvoidance =
    compositionLocalOf<SettingsFormKeyboardAvoidance?> { null }
