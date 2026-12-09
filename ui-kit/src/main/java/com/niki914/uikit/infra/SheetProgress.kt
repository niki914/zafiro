package com.niki914.uikit.infra

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

// WHY: modal sheets run in a separate window that cannot sample page content or track continuous drag scrim, so the page side drives blur/scrim via this progress.
internal class SheetProgressState {
    var progress by mutableFloatStateOf(0f)
        private set

    fun update(progress: Float) {
        this.progress = progress.coerceIn(0f, 1f)
    }
}

internal val LocalSheetProgress: ProvidableCompositionLocal<SheetProgressState?> =
    staticCompositionLocalOf { null }
