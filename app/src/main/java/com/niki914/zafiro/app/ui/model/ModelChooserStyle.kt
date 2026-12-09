package com.niki914.zafiro.app.ui.model

enum class ModelChooserStyle(val storageKey: String) {
    Detailed("detailed"),
    Compact("compact");

    companion object {
        fun fromStorageKey(value: String?): ModelChooserStyle =
            entries.firstOrNull { it.storageKey == value } ?: Detailed
    }
}
