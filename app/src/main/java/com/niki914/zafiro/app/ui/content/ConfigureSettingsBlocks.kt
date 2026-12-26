package com.niki914.zafiro.app.ui.content

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.okia.message.ThinkingLevel
import com.niki914.uikit.button.ZafiroActionButton
import com.niki914.uikit.dialog.ZafiroSingleChoiceDialog
import com.niki914.uikit.infra.component.SettingExpandableSliderItem
import com.niki914.uikit.infra.component.SettingNavigationItem
import com.niki914.uikit.infra.component.SettingToggleItem
import com.niki914.uikit.infra.component.SettingsConnectedGroup
import com.niki914.uikit.infra.component.SettingsListItem
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.model.ConfigureUiState
import com.niki914.zafiro.app.ui.model.THINKING_LEVEL_OPTIONS
import com.niki914.zafiro.app.ui.model.usesChatGpt
import com.niki914.zafiro.app.ui.settings.form.EditableDetailFieldController
import com.niki914.zafiro.app.ui.settings.form.SettingControlledExpandableTextItem
import com.niki914.zafiro.settings.model.LlmProtocol
import kotlin.math.roundToInt

@Composable
internal fun ConfigureIdentitySettingsBlock(
    uiState: ConfigureUiState,
    showNameField: Boolean,
    fieldController: EditableDetailFieldController<ConfigureEditableField>,
    onNameChange: (String) -> Unit,
    onProxyChange: (String) -> Unit,
    onPromptClick: (() -> Unit)? = null,
) {
    val openPrompt = onPromptClick
    SettingsConnectedGroup {
        if (showNameField) {
            item { shape, isStandalone, _ ->
                SettingControlledExpandableTextItem(
                    field = ConfigureEditableField.Name,
                    controller = fieldController,
                    title = stringResource(R.string.ui_settings_configure_name_label),
                    value = uiState.configNameInput,
                    onValueChange = onNameChange,
                    placeholder = stringResource(R.string.ui_settings_configure_name_placeholder),
                    description = uiState.nameErrorResId?.let { stringResource(it) },
                    enabled = !uiState.isSaving,
                    shape = shape,
                    isStandaloneCard = isStandalone,
                    minLines = 1,
                    maxLines = 1,
                )
            }
            if (openPrompt != null) {
                item { shape, isStandalone, _ ->
                    SettingNavigationItem(
                        title = stringResource(R.string.ui_settings_configure_prompt_label),
                        currentState = if (uiState.promptInput.isNotBlank()) {
                            stringResource(R.string.ui_settings_configure_prompt_state_custom)
                        } else {
                            stringResource(R.string.ui_settings_configure_prompt_state_global)
                        },
                        enabled = !uiState.isSaving,
                        shape = shape,
                        isStandaloneCard = isStandalone,
                        onClick = openPrompt,
                    )
                }
            }
        }
        item { shape, isStandalone, _ ->
            SettingControlledExpandableTextItem(
                field = ConfigureEditableField.Proxy,
                controller = fieldController,
                title = stringResource(R.string.ui_settings_configure_proxy_label),
                value = uiState.proxyInput,
                onValueChange = onProxyChange,
                placeholder = stringResource(R.string.ui_settings_configure_proxy_placeholder),
                description = uiState.proxyErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSaving,
                shape = shape,
                isStandaloneCard = isStandalone,
                minLines = 1,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun ConfigureConnectionSettingsBlock(
    uiState: ConfigureUiState,
    policy: ConfigurePagePolicy,
    fieldController: EditableDetailFieldController<ConfigureEditableField>,
    onEndpointOverrideChange: (Boolean) -> Unit,
    onEndpointChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onToggleApiKeyVisibility: () -> Unit,
    onChatGptAction: () -> Unit,
    onHeadersChange: ((String) -> Unit)? = null,
    onShowModelCatalogSheet: () -> Unit = {},
    onShowAddModelDialog: () -> Unit = {},
) {
    val onClearActiveField = fieldController.clearActiveField
    SettingsConnectedGroup {
        if (uiState.usesChatGpt) {
            item { shape, isStandalone, _ ->
                val label = when {
                    uiState.chatGptBusy && !uiState.chatGptSignedIn -> R.string.chatgpt_cancel
                    uiState.chatGptSignedIn -> R.string.chatgpt_sign_out
                    else -> R.string.chatgpt_sign_in
                }
                SettingNavigationItem(
                    title = stringResource(label),
                    summary = uiState.apiKeyErrorResId?.let { stringResource(it) }
                        ?: uiState.chatGptEmail ?: stringResource(R.string.chatgpt_plan_description),
                    enabled = !uiState.isSaving && !(uiState.chatGptBusy && uiState.chatGptSignedIn),
                    shape = shape,
                    isStandaloneCard = isStandalone,
                    onClick = {
                        onClearActiveField()
                        onChatGptAction()
                    },
                )
            }
            if (uiState.chatGptSignedIn) {
                item { shape, isStandalone, _ ->
                    val browser = LocalUriHandler.current
                    SettingNavigationItem(
                        title = stringResource(R.string.chatgpt_usage),
                        summary = stringResource(R.string.chatgpt_using_plan),
                        shape = shape,
                        isStandaloneCard = isStandalone,
                        onClick = { runCatchingCancellable { browser.openUri("https://chatgpt.com/settings/usage") } },
                    )
                }
            }
        } else {
            item { shape, isStandalone, _ ->
                SettingControlledExpandableTextItem(
                    field = ConfigureEditableField.ApiKey,
                    controller = fieldController,
                    title = stringResource(R.string.ui_onboard_configure_api_key_label),
                    value = uiState.apiKeyInput,
                    onValueChange = onApiKeyChange,
                    placeholder = stringResource(R.string.ui_onboard_configure_api_key_placeholder),
                    description = uiState.apiKeyErrorResId?.let { stringResource(it) },
                    enabled = !uiState.isSaving,
                    shape = shape,
                    isStandaloneCard = isStandalone,
                    minLines = 1,
                    maxLines = 1,
                    secretVisible = uiState.apiKeyVisible,
                    onToggleSecretVisibility = onToggleApiKeyVisibility,
                    toggleSecretVisibleContentDescription = stringResource(
                        R.string.ui_onboard_configure_api_key_show,
                    ),
                    toggleSecretHiddenContentDescription = stringResource(
                        R.string.ui_onboard_configure_api_key_hide,
                    ),
                )
            }
        }
        item { shape, isStandalone, _ ->
            val hasChoices = uiState.usesChatGpt || uiState.availableModels.isNotEmpty() || uiState.modelCatalog.isNotEmpty()
            val trailingButton: @Composable () -> Unit = {
                if (hasChoices) {
                    ModelCatalogButton(
                        enabled = !uiState.isSaving,
                        onClick = {
                            onClearActiveField()
                            onShowModelCatalogSheet()
                        },
                    )
                } else {
                    ModelAddButton(
                        enabled = !uiState.isSaving,
                        onClick = {
                            onClearActiveField()
                            onShowAddModelDialog()
                        },
                    )
                }
            }
            SettingControlledExpandableTextItem(
                field = ConfigureEditableField.Model,
                controller = fieldController,
                title = stringResource(R.string.ui_onboard_configure_model_label),
                value = uiState.modelInput,
                onValueChange = onModelChange,
                placeholder = stringResource(R.string.ui_onboard_configure_model_placeholder),
                description = uiState.modelErrorResId?.let { stringResource(it) }
                    ?: if (uiState.modelInput.isBlank()) {
                        stringResource(
                            R.string.ui_onboard_configure_model_example,
                            uiState.providerSpec.exampleModelId,
                        )
                    } else {
                        null
                    },
                enabled = !uiState.isSaving,
                shape = shape,
                isStandaloneCard = isStandalone,
                minLines = 1,
                maxLines = 1,
                fieldTrailingContent = trailingButton,
            )
        }
        if (policy.showEndpointSection && !uiState.usesChatGpt) {
            val endpointEditable = policy.endpointEditable &&
                    (!policy.showEndpointOverrideToggle || uiState.endpointOverrideEnabled)
            item { shape, isStandalone, _ ->
                SettingControlledExpandableTextItem(
                    field = ConfigureEditableField.Endpoint,
                    controller = fieldController,
                    title = stringResource(R.string.ui_onboard_configure_endpoint_label),
                    value = uiState.endpointInput,
                    onValueChange = onEndpointChange,
                    placeholder = stringResource(R.string.ui_onboard_configure_endpoint_placeholder),
                    description = uiState.endpointErrorResId?.let { stringResource(it) },
                    enabled = endpointEditable && !uiState.isSaving,
                    shape = shape,
                    isStandaloneCard = isStandalone,
                    minLines = 3,
                    maxLines = 6,
                )
            }
            if (policy.showEndpointOverrideToggle) {
                item { shape, isStandalone, _ ->
                    SettingToggleItem(
                        title = stringResource(R.string.ui_onboard_configure_endpoint_override_title),
                        description = stringResource(
                            if (uiState.endpointOverrideEnabled) {
                                R.string.ui_onboard_configure_endpoint_override_description_on
                            } else {
                                R.string.ui_onboard_configure_endpoint_override_description_off
                            },
                        ),
                        checked = uiState.endpointOverrideEnabled,
                        enabled = !uiState.isSaving,
                        shape = shape,
                        isStandaloneCard = isStandalone,
                        onCheckedChange = { enabled ->
                            if (!uiState.isSaving) {
                                onClearActiveField()
                                onEndpointOverrideChange(enabled)
                            }
                        },
                    )
                }
            }
        }
        if (onHeadersChange != null && !uiState.usesChatGpt) {
            item { shape, isStandalone, _ ->
                SettingControlledExpandableTextItem(
                    field = ConfigureEditableField.Headers,
                    controller = fieldController,
                    title = stringResource(R.string.mcp_field_headers),
                    value = uiState.headersInput,
                    onValueChange = onHeadersChange,
                    placeholder = stringResource(R.string.mcp_field_headers_hint),
                    description = uiState.headersErrorResId?.let { stringResource(it) },
                    enabled = !uiState.isSaving,
                    shape = shape,
                    isStandaloneCard = isStandalone,
                    minLines = 4,
                    maxLines = 10,
                )
            }
        }
    }
}

@Composable
private fun ModelCatalogButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.primary,
    ) {
        ZafiroActionButton(
            onClick = onClick,
            enabled = enabled,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.FormatListBulleted,
                contentDescription = "Pick model",
            )
        }
    }
}

@Composable
private fun ModelAddButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    CompositionLocalProvider(
        LocalContentColor provides MaterialTheme.colorScheme.primary,
    ) {
        ZafiroActionButton(
            onClick = onClick,
            enabled = enabled,
        ) {
            Icon(
                imageVector = Icons.Default.Add,
                contentDescription = "Add model",
            )
        }
    }
}

@Composable
internal fun ConfigureProtocolSettingsBlock(
    uiState: ConfigureUiState,
    fieldController: EditableDetailFieldController<ConfigureEditableField>,
    onSupportsImagesChange: (Boolean) -> Unit,
    onProtocolSelected: (String) -> Unit,
    onThinkingLevelSelected: (String) -> Unit,
    onMaxTokensChange: (String) -> Unit,
    onContextWindowChange: (String) -> Unit,
) {
    val onClearActiveField = fieldController.clearActiveField
    var showProtocolDialog by rememberSaveable { mutableStateOf(false) }
    val thinkingOptions = THINKING_LEVEL_OPTIONS
    val currentLevelIndex = thinkingOptions.indexOfFirst { it.wire == uiState.thinkingLevelWire }
        .takeIf { it >= 0 } ?: 0

    SettingsConnectedGroup {
        item { shape, isStandalone, _ ->
            SettingToggleItem(
                title = stringResource(R.string.ui_settings_configure_vision_label),
                checked = uiState.supportsImages,
                enabled = !uiState.isSaving,
                shape = shape,
                isStandaloneCard = isStandalone,
                onCheckedChange = { enabled ->
                    if (!uiState.isSaving) {
                        onClearActiveField()
                        onSupportsImagesChange(enabled)
                    }
                },
            )
        }
        if (!uiState.usesChatGpt) {
            item { shape, isStandalone, _ ->
                SettingsListItem(
                    title = stringResource(R.string.ui_settings_configure_protocol_label),
                    currentState = uiState.protocolWireId,
                    showChevron = true,
                    shape = shape,
                    isStandaloneCard = isStandalone,
                    onClick = {
                        onClearActiveField()
                        showProtocolDialog = true
                    },
                )
            }
        }
        item { shape, isStandalone, _ ->
            SettingExpandableSliderItem(
                title = stringResource(R.string.ui_settings_configure_thinking_label),
                summary = stringResource(R.string.ui_settings_configure_thinking_hint),
                value = currentLevelIndex.toFloat(),
                onValueChange = { rawIndex ->
                    val idx = rawIndex.roundToInt().coerceIn(0, thinkingOptions.lastIndex)
                    onThinkingLevelSelected(thinkingOptions[idx].wire)
                },
                valueRange = 0f..thinkingOptions.lastIndex.toFloat(),
                steps = (thinkingOptions.size - 2).coerceAtLeast(0),
                valueLabel = thinkingOptions[currentLevelIndex].label,
                startLabel = thinkingOptions.first().label,
                endLabel = thinkingOptions.last().label,
                enabled = !uiState.isSaving,
                shape = shape,
                isStandaloneCard = isStandalone,
                expanded = fieldController.expandedField == ConfigureEditableField.Thinking,
                onExpandedChange = { expanded ->
                    fieldController.onExpandedFieldChange(
                        if (expanded) ConfigureEditableField.Thinking else null
                    )
                },
            )
        }
        if (!uiState.usesChatGpt) {
            item { shape, isStandalone, _ ->
                SettingControlledExpandableTextItem(
                    field = ConfigureEditableField.MaxTokens,
                    controller = fieldController,
                    title = stringResource(R.string.ui_settings_configure_max_tokens_label),
                    value = uiState.maxTokensInput,
                    onValueChange = onMaxTokensChange,
                    placeholder = stringResource(R.string.ui_settings_configure_max_tokens_placeholder),
                    description = uiState.maxTokensErrorResId?.let { stringResource(it) },
                    enabled = !uiState.isSaving,
                    shape = shape,
                    isStandaloneCard = isStandalone,
                    minLines = 1,
                    maxLines = 1,
                )
            }
        }
        item { shape, isStandalone, _ ->
            SettingControlledExpandableTextItem(
                field = ConfigureEditableField.ContextWindow,
                controller = fieldController,
                title = stringResource(R.string.ui_settings_configure_context_window_label),
                value = uiState.contextWindowInput,
                onValueChange = onContextWindowChange,
                placeholder = stringResource(R.string.ui_settings_configure_context_window_placeholder),
                description = uiState.contextWindowErrorResId?.let { stringResource(it) },
                enabled = !uiState.isSaving,
                shape = shape,
                isStandaloneCard = isStandalone,
                minLines = 1,
                maxLines = 1,
            )
        }
    }

    // WHY: DeepSeek shares the openai-chat-completions protocol, so it is omitted from new selections while remaining valid in stored configs.
    val selectableProtocols = LlmProtocol.entries.filter { it != LlmProtocol.DeepSeek }
    ZafiroSingleChoiceDialog(
        visible = showProtocolDialog,
        onDismissRequest = { showProtocolDialog = false },
        title = stringResource(R.string.ui_settings_configure_protocol_label),
        hint = stringResource(R.string.ui_settings_configure_protocol_hint),
        options = selectableProtocols,
        selectedId = uiState.protocolWireId,
        optionId = LlmProtocol::wireId,
        optionLabel = LlmProtocol::wireId,
        onSelect = { protocol ->
            showProtocolDialog = false
            onProtocolSelected(protocol.wireId)
        },
    )
}
