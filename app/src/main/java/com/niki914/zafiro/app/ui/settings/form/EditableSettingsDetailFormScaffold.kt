package com.niki914.zafiro.app.ui.settings.form

import androidx.compose.runtime.Composable
import com.niki914.uikit.infra.component.SettingsDetailFormScaffold

@Composable
fun <Field : Enum<Field>> EditableSettingsDetailFormScaffold(
    actionText: String,
    requestedFocusField: Field?,
    onRequestedFocusHandled: () -> Unit,
    onActionClick: () -> Unit,
    description: String? = null,
    inlineErrorText: String? = null,
    actionEnabled: Boolean = true,
    content: @Composable (EditableDetailFieldController<Field>) -> Unit,
) {
    val fieldController = rememberEditableDetailFieldController(
        requestedFocusField = requestedFocusField,
        onRequestedFocusHandled = onRequestedFocusHandled,
    )

    SettingsDetailFormScaffold(
        actionText = actionText,
        onActionClick = {
            fieldController.clearActiveField()
            onActionClick()
        },
        description = description,
        inlineErrorText = inlineErrorText,
        actionEnabled = actionEnabled,
        onBackgroundTap = fieldController.clearActiveField,
    ) {
        content(fieldController)
    }
}
