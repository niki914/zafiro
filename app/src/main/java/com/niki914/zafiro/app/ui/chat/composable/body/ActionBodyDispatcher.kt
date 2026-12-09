package com.niki914.zafiro.app.ui.chat.composable.body

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.niki914.zafiro.app.ui.chat.composable.body.custom.CodeToolBody
import com.niki914.zafiro.app.ui.chat.composable.body.custom.ErrorDetailBody
import com.niki914.zafiro.app.ui.chat.composable.body.custom.ImagePreviewBody
import com.niki914.zafiro.app.ui.chat.composable.body.custom.RetryingBody
import com.niki914.zafiro.app.ui.chat.composable.body.custom.SkillBody
import com.niki914.zafiro.app.ui.chat.composable.body.custom.ThinkingBody
import com.niki914.zafiro.app.ui.chat.composable.body.standard.DetailedResultBody
import com.niki914.zafiro.app.ui.chat.composable.body.standard.SimpleStatusBody
import com.niki914.zafiro.app.ui.chat.model.ActionBodyUi

@Composable
internal fun ActionBodyDispatcher(
    ui: ActionBodyUi,
    modifier: Modifier = Modifier,
) {
    when (ui) {
        is ActionBodyUi.Custom.Command      -> CodeToolBody(ui = ui, modifier = modifier)
        is ActionBodyUi.Custom.SkillContent -> SkillBody(ui = ui, modifier = modifier)
        is ActionBodyUi.Custom.ImagePreview -> ImagePreviewBody(ui = ui, modifier = modifier)
        is ActionBodyUi.Custom.Thinking     -> ThinkingBody(ui = ui, modifier = modifier)
        is ActionBodyUi.Custom.ErrorDetail  -> ErrorDetailBody(ui = ui, modifier = modifier)
        is ActionBodyUi.Custom.Retrying     -> RetryingBody(ui = ui, modifier = modifier)

        is ActionBodyUi.Standard.Simple     -> SimpleStatusBody(ui = ui, modifier = modifier)
        is ActionBodyUi.Standard.Detailed   -> DetailedResultBody(ui = ui, modifier = modifier)
    }
}
