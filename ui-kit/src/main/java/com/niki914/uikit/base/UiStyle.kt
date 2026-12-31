package com.niki914.uikit.base

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

// WHY: singleton instance avoids invalidating staticCompositionLocalOf across the Compose tree.
val FollowGlobalUiStyle = UiStyleLookup { null }

fun interface UiStyleLookup {
    fun styleFor(part: UiStylePart): ThemeStyle?
}

val LocalUiStyleLookup = staticCompositionLocalOf<UiStyleLookup> { UiStyleLookup { null } }

@Composable
fun resolvedUiStyle(part: UiStylePart): ThemeStyle =
    LocalUiStyleLookup.current.styleFor(part) ?: LocalThemeStyle.current
