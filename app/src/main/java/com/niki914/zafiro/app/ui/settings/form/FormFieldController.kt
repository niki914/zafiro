package com.niki914.zafiro.app.ui.settings.form

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import com.niki914.uikit.infra.component.SettingExpandableTextItem
import com.niki914.uikit.infra.component.settings.item.SettingsTokens
import com.niki914.uikit.infra.shape.G2CardShape

data class EditableDetailFieldController<Field>(
    val expandedField: Field?,
    val onExpandedFieldChange: (Field?) -> Unit,
    val clearActiveField: () -> Unit,
)

@Composable
fun <Field : Enum<Field>> rememberEditableDetailFieldController(
    requestedFocusField: Field?,
    onRequestedFocusHandled: () -> Unit,
): EditableDetailFieldController<Field> {
    val focusManager = LocalFocusManager.current
    var expandedField by rememberSaveable { mutableStateOf<Field?>(null) }

    fun clearActiveField() {
        expandedField = null
        focusManager.clearFocus()
    }

    LaunchedEffect(requestedFocusField) {
        if (requestedFocusField != null) {
            expandedField = requestedFocusField
            onRequestedFocusHandled()
        }
    }

    return EditableDetailFieldController(
        expandedField = expandedField,
        onExpandedFieldChange = { field ->
            expandedField = field
        },
        clearActiveField = ::clearActiveField,
    )
}

@Composable
fun <Field : Enum<Field>> SettingControlledExpandableTextItem(
    field: Field,
    controller: EditableDetailFieldController<Field>,
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    description: String? = null,
    enabled: Boolean = true,
    shape: Shape = G2CardShape(SettingsTokens.CardCornerRadius),
    isStandaloneCard: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = 1,
    secretVisible: Boolean = false,
    onToggleSecretVisibility: (() -> Unit)? = null,
    toggleSecretVisibleContentDescription: String? = null,
    toggleSecretHiddenContentDescription: String? = null,
    fieldTrailingContent: (@Composable () -> Unit)? = null,
) {
    SettingExpandableTextItem(
        title = title,
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        description = description,
        enabled = enabled,
        shape = shape,
        isStandaloneCard = isStandaloneCard,
        expanded = controller.expandedField == field,
        minLines = minLines,
        maxLines = maxLines,
        secretVisible = secretVisible,
        onToggleSecretVisibility = onToggleSecretVisibility,
        toggleSecretVisibleContentDescription = toggleSecretVisibleContentDescription,
        toggleSecretHiddenContentDescription = toggleSecretHiddenContentDescription,
        onExpandedChange = { expanded ->
            controller.onExpandedFieldChange(if (expanded) field else null)
        },
        fieldTrailingContent = fieldTrailingContent,
    )
}

@Composable
fun <State, Field : Enum<Field>> SettingControlledExpandableTextItem(
    spec: FormFieldSpec<State, Field>,
    controller: EditableDetailFieldController<Field>,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    description: String? = null,
    enabled: Boolean = true,
    shape: Shape = G2CardShape(SettingsTokens.CardCornerRadius),
    isStandaloneCard: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = 1,
    secretVisible: Boolean = false,
    onToggleSecretVisibility: (() -> Unit)? = null,
    toggleSecretVisibleContentDescription: String? = null,
    toggleSecretHiddenContentDescription: String? = null,
    fieldTrailingContent: (@Composable () -> Unit)? = null,
) {
    SettingControlledExpandableTextItem(
        field = spec.id,
        controller = controller,
        title = stringResource(spec.labelRes),
        value = value,
        onValueChange = onValueChange,
        placeholder = placeholder,
        description = description,
        enabled = enabled,
        shape = shape,
        isStandaloneCard = isStandaloneCard,
        minLines = minLines,
        maxLines = maxLines,
        secretVisible = secretVisible,
        onToggleSecretVisibility = onToggleSecretVisibility,
        toggleSecretVisibleContentDescription = toggleSecretVisibleContentDescription,
        toggleSecretHiddenContentDescription = toggleSecretHiddenContentDescription,
        fieldTrailingContent = fieldTrailingContent,
    )
}
