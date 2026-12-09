package com.niki914.uikit.base

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

enum class UiStylePart(val storageKey: String) {
    TopBarPlate("top_bar_plate"),
    TopBarButtons("top_bar_buttons"),
    Button("button"),
    Slider("slider"),
    Switch("switch"),
    PageScroll("page_scroll"),
    Dialog("dialog"),
    Menu("menu"),
    TextField("text_field"),
    Settings("settings"),
    Composer("composer"),
    Search("search"),
    Loading("loading"),
}

// WHY: singleton instance avoids invalidating staticCompositionLocalOf across the Compose tree.
val FollowGlobalUiStyle = UiStyleLookup { null }

fun interface UiStyleLookup {
    fun styleFor(part: UiStylePart): ThemeStyle?
}

val LocalUiStyleLookup = staticCompositionLocalOf<UiStyleLookup> { UiStyleLookup { null } }

@Composable
fun resolvedUiStyle(part: UiStylePart): ThemeStyle =
    LocalUiStyleLookup.current.styleFor(part) ?: LocalThemeStyle.current
