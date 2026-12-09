package com.niki914.zafiro.app.ui.chat.model

import com.niki914.zafiro.app.ui.model.home.HomeChatImage

sealed interface ActionBodyUi {

    sealed interface Custom : ActionBodyUi {
        data class Command(
            val command: String,
            val copyText: String?,
            val output: String,
            val isError: Boolean,
            val isRunning: Boolean = false,
        ) : Custom

        data class ImagePreview(
            val images: List<HomeChatImage>,
        ) : Custom

        data class SkillContent(
            val markdown: String,
        ) : Custom

        data class Thinking(
            val text: String,
            val isComplete: Boolean,
            val autoScrollToEnd: Boolean = false,
        ) : Custom

        data class ErrorDetail(
            val title: String,
            val body: String?,
            val isMonospace: Boolean,
            val showCopyButton: Boolean,
        ) : Custom

        data class Retrying(
            val attempt: Int,
            val maxAttempts: Int,
            val reason: String,
        ) : Custom
    }

    sealed interface Standard : ActionBodyUi {
        data class Simple(
            val isFailed: Boolean = false,
            val isRunning: Boolean = false,
            val reason: String? = null,
        ) : Standard

        data class Detailed(
            val text: String,
            val isError: Boolean,
            val showCopyButton: Boolean,
        ) : Standard
    }
}
