package com.niki914.zafiro.app.ui.chat.model

import com.niki914.zafiro.app.ui.model.home.HomeChatFile
import com.niki914.zafiro.app.ui.model.home.HomeChatImage

data class TurnUiModel(
    val id: Long,
    val userText: String = "",
    val userImages: List<HomeChatImage> = emptyList(),
    val userFiles: List<HomeChatFile> = emptyList(),
    val sections: List<TurnSection> = emptyList(),
    val isCompactedDivider: Boolean = false,
    val isCompacting: Boolean = false,
) {
    val hasUserContent: Boolean
        get() = userText.isNotBlank() || userImages.isNotEmpty() || userFiles.isNotEmpty()
}

sealed interface TurnSection {
    val key: String

    data class Text(
        override val key: String,
        val text: String,
    ) : TurnSection

    data class Step(
        override val key: String,
        val action: ActionUiModel,
    ) : TurnSection

    data class WrappedSteps(
        override val key: String,
        val steps: List<ActionUiModel>,
        val isExpanded: Boolean = false,
        val onToggle: () -> Unit = {},
    ) : TurnSection

    data class Error(
        override val key: String,
        val action: ActionUiModel,
    ) : TurnSection

    data class Retrying(
        override val key: String,
        val action: ActionUiModel,
    ) : TurnSection
}