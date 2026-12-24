package com.niki914.uikit.base

enum class ThemeStyle(val storageKey: String) {
    LiquidGlass("liquid"),
    Material3("md3"),
    Material3Expressive("md3e");

    companion object {
        fun default(): ThemeStyle = Material3Expressive

        fun fromStorageKey(value: String?): ThemeStyle =
            entries.firstOrNull { it.storageKey == value } ?: default()
    }
}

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
