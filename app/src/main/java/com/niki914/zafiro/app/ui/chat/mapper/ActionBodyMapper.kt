package com.niki914.zafiro.app.ui.chat.mapper

import com.niki914.zafiro.app.ui.chat.model.ActionBodyUi
import com.niki914.zafiro.app.ui.model.ToolPresentation
import com.niki914.zafiro.app.ui.model.home.HomeToolState
import com.niki914.zafiro.app.ui.model.home.HomeToolStatus

private val CommandToolNames = setOf("shell", "ssh", "execute_python", "codemode")

internal fun HomeToolStatus.toActionBodyUi(alwaysShowDetailed: Boolean): ActionBodyUi {
    val isCustomPy = name == "py_meta_tools" && !inputText.isNullOrBlank()
    val useCommandBody = (name in CommandToolNames || isCustomPy) && !inputText.isNullOrBlank()

    if (images.isNotEmpty()) {
        return ActionBodyUi.Custom.ImagePreview(images = images)
    }

    if (useCommandBody) {
        val inputPreview = ToolPresentation.previewOf(inputText).orEmpty()
        val text = if (alwaysShowDetailed) {
            resultText ?: failedReason
        } else {
            ToolPresentation.formatConciseOutput(name, resultText) ?: failedReason
        }
        val output = text.orEmpty().trim()
        val isRunning = state == HomeToolState.Running
        return ActionBodyUi.Custom.Command(
            command = inputPreview,
            copyText = inputText,
            output = output,
            isError = state == HomeToolState.Failed,
            isRunning = isRunning,
        )
    }

    if (name == "load_skill") {
        val skillContent = (resultText ?: failedReason)?.trim().orEmpty()
        return ActionBodyUi.Custom.SkillContent(markdown = skillContent)
    }

    if (alwaysShowDetailed) {
        val raw = (resultText ?: failedReason)?.trim().orEmpty()
        val isMeaningful = raw.isNotBlank()
        return ActionBodyUi.Standard.Detailed(
            text = raw,
            isError = state == HomeToolState.Failed,
            showCopyButton = isMeaningful,
        )
    }

    val conciseText = ToolPresentation.formatConciseOutput(name, resultText) ?: failedReason
    val conciseTrimmed = conciseText?.trim()

    return when {
        state == HomeToolState.Failed -> {
            ActionBodyUi.Standard.Simple(
                isFailed = true,
                isRunning = false,
                reason = failedReason ?: conciseTrimmed,
            )
        }
        !conciseTrimmed.isNullOrBlank() -> {
            ActionBodyUi.Standard.Detailed(
                text = conciseTrimmed,
                isError = false,
                showCopyButton = false,
            )
        }
        else -> {
            ActionBodyUi.Standard.Simple(
                isFailed = false,
                isRunning = state == HomeToolState.Running,
            )
        }
    }
}
