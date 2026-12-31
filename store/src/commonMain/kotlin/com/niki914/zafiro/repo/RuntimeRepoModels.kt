package com.niki914.zafiro.repo

data class RuntimeQuickPrompt(
    val name: String,
    val prompt: String,
    val enabled: Boolean = true,
)

data class RuntimeTextAction(
    val name: String,
    val prompt: String,
    val enabled: Boolean = true,
    val requiresScreenshot: Boolean = false,
    val runInBackground: Boolean = false,
)
