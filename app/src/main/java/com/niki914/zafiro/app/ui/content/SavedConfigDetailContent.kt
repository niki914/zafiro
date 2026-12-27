package com.niki914.zafiro.app.ui.content

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.uikit.dialog.ZafiroConfirmationDialog
import com.niki914.uikit.dialog.ZafiroInputDialog
import com.niki914.uikit.infra.nav.pageViewModel
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.model.ConfigureEffect
import com.niki914.zafiro.app.ui.model.ConfigureIntent
import com.niki914.zafiro.app.ui.model.ConfigureScene
import com.niki914.zafiro.app.ui.model.ConfigureUiState
import com.niki914.zafiro.app.ui.model.ConfigureViewModel
import com.niki914.zafiro.app.ui.model.hasUnsavedChanges
import com.niki914.zafiro.app.ui.model.unsavedFieldLabelRes
import com.niki914.zafiro.app.ui.nav.SavedConfigDetailPage
import com.niki914.zafiro.app.ui.settings.form.EditableSettingsDetailChrome
import com.niki914.zafiro.app.ui.settings.form.EditableSettingsDetailFormScaffold

@Composable
fun SavedConfigDetailContent(
    page: SavedConfigDetailPage,
    onBack: () -> Unit,
    onOpenPromptEdit: () -> Unit = {},
    onSaveCompleted: () -> Unit = onBack,
) {
    val viewModel = pageViewModel<ConfigureViewModel>(
        key = "saved-config-detail:${page.configId ?: page.providerId}",
    )
    val uiState by viewModel.uiStateFlow.collectAsState()
    val browser = LocalUriHandler.current
    var pendingFocusField by rememberSaveable {
        mutableStateOf<ConfigureEditableField?>(null)
    }
    var showDeleteConfirmation by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.sendIntent(
            if (page.configId == null) {
                ConfigureIntent.Initialize(
                    scene = ConfigureScene.SettingsNew,
                    providerId = page.providerId,
                )
            } else {
                ConfigureIntent.Initialize(
                    scene = ConfigureScene.SettingsEdit,
                    configId = page.configId,
                )
            },
        )
    }
    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is ConfigureEffect.OpenChatGpt -> {
                    runCatchingCancellable { browser.openUri(effect.url) }
                        .onFailure { viewModel.sendIntent(ConfigureIntent.BrowserUnavailable) }
                }
                ConfigureEffect.SettingsSaveSucceeded -> onSaveCompleted()
                ConfigureEffect.ConfigDeleted -> onBack()

                ConfigureEffect.FocusName -> pendingFocusField = ConfigureEditableField.Name
                ConfigureEffect.FocusModel -> pendingFocusField = ConfigureEditableField.Model
                ConfigureEffect.FocusApiKey -> pendingFocusField = ConfigureEditableField.ApiKey
                ConfigureEffect.FocusEndpoint -> pendingFocusField = ConfigureEditableField.Endpoint
                ConfigureEffect.FocusProxy -> pendingFocusField = ConfigureEditableField.Proxy
                ConfigureEffect.FocusHeaders -> pendingFocusField = ConfigureEditableField.Headers

                ConfigureEffect.OnboardingSaveSucceeded,
                is ConfigureEffect.SaveFailed,
                    -> Unit
            }
        }
    }

    val isEditingActiveConfig = uiState.editingConfigId != null &&
            uiState.editingConfigId == uiState.activeConfigId

    EditableSettingsDetailChrome(
        isCreating = page.isCreating,
        hasUnsavedChanges = { uiState.hasUnsavedChanges },
        unsavedFieldLabelRes = { uiState.unsavedFieldLabelRes() },
        onDiscardChanges = onBack,
        onDelete = if (page.isCreating || isEditingActiveConfig) {
            null
        } else {
            { showDeleteConfirmation = true }
        },
        hasDeleteConfirmation = { showDeleteConfirmation },
        onDismissDeleteConfirmation = { showDeleteConfirmation = false },
    ) {
        SavedConfigDetailContentBody(
            uiState = uiState,
            showEndpointOverrideToggle = page.isCreating,
            requestedFocusField = pendingFocusField,
            onRequestedFocusHandled = { pendingFocusField = null },
            onNameChange = { viewModel.sendIntent(ConfigureIntent.UpdateName(it)) },
            onEndpointOverrideChange = { viewModel.sendIntent(ConfigureIntent.SetEndpointOverride(it)) },
            onEndpointChange = { viewModel.sendIntent(ConfigureIntent.UpdateEndpoint(it)) },
            onModelChange = { viewModel.sendIntent(ConfigureIntent.UpdateModel(it)) },
            onApiKeyChange = { viewModel.sendIntent(ConfigureIntent.UpdateApiKey(it)) },
            onHeadersChange = { viewModel.sendIntent(ConfigureIntent.UpdateHeaders(it)) },
            onProtocolSelected = { viewModel.sendIntent(ConfigureIntent.SelectProtocol(it)) },
            onThinkingLevelSelected = { viewModel.sendIntent(ConfigureIntent.UpdateThinkingLevel(it)) },
            onSupportsImagesChange = { enabled ->
                viewModel.sendIntent(ConfigureIntent.UpdateSupportsImages(enabled))
            },
            onChatGptAction = { viewModel.sendIntent(ConfigureIntent.ChatGptAction) },
            onToggleApiKeyVisibility = { viewModel.sendIntent(ConfigureIntent.ToggleApiKeyVisibility) },
            onOpenPromptEdit = onOpenPromptEdit,
            onProxyChange = { viewModel.sendIntent(ConfigureIntent.UpdateProxy(it)) },
            onMaxTokensChange = { viewModel.sendIntent(ConfigureIntent.UpdateMaxTokens(it)) },
            onContextWindowChange = { viewModel.sendIntent(ConfigureIntent.UpdateContextWindow(it)) },
            onSave = { viewModel.sendIntent(ConfigureIntent.Save) },
            onShowModelCatalogSheet = { viewModel.sendIntent(ConfigureIntent.ShowModelCatalogSheet) },
            onHideModelCatalogSheet = { viewModel.sendIntent(ConfigureIntent.HideModelCatalogSheet) },
            onSelectCatalogModel = { viewModel.sendIntent(ConfigureIntent.SelectCatalogModel(it)) },
            onShowAddModelDialog = { viewModel.sendIntent(ConfigureIntent.ShowAddModelDialog) },
        )

        EndpointMismatchDialog(
            mismatch = uiState.pendingEndpointMismatch,
            onConfirm = { viewModel.sendIntent(ConfigureIntent.ConfirmEndpointMismatch) },
            onCancel = { viewModel.sendIntent(ConfigureIntent.CancelEndpointMismatch) },
        )

        var addModelInput by rememberSaveable { mutableStateOf("") }
        if (uiState.showAddModelDialog) {
            ZafiroInputDialog(
                visible = true,
                onDismissRequest = { viewModel.sendIntent(ConfigureIntent.HideAddModelDialog) },
                title = stringResource(R.string.ui_onboard_configure_model_add_title),
                value = addModelInput,
                onValueChange = { addModelInput = it },
                placeholder = stringResource(R.string.ui_onboard_configure_model_add_placeholder),
                positiveButtonText = stringResource(android.R.string.ok),
                positiveEnabled = addModelInput.trim().isNotBlank(),
                onPositiveClick = {
                    val trimmed = addModelInput.trim()
                    if (trimmed.isNotBlank()) {
                        viewModel.sendIntent(ConfigureIntent.AddAvailableModel(trimmed))
                        addModelInput = ""
                    } else {
                        viewModel.sendIntent(ConfigureIntent.HideAddModelDialog)
                    }
                },
            )
        }

        ModelCatalogSheet(
            visible = uiState.showModelCatalogSheet,
            catalog = uiState.availableModels,
            displayNames = uiState.chatGptModels,
            currentModelInput = uiState.modelInput,
            fetchStatus = uiState.catalogFetchStatus,
            onDismissRequest = { viewModel.sendIntent(ConfigureIntent.HideModelCatalogSheet) },
            onSelect = { viewModel.sendIntent(ConfigureIntent.SelectCatalogModel(it)) },
            onRefresh = { viewModel.sendIntent(ConfigureIntent.RefreshModelCatalog) },
            onRequestAddModel = { viewModel.sendIntent(ConfigureIntent.ShowAddModelDialog) },
        )

        ZafiroConfirmationDialog(
            visible = showDeleteConfirmation,
            onDismissRequest = { showDeleteConfirmation = false },
            title = stringResource(R.string.ui_settings_saved_configuration_delete_title),
            text = stringResource(R.string.ui_settings_saved_configuration_delete_text),
            negativeButtonText = stringResource(R.string.dialog_cancel),
            positiveButtonText = stringResource(R.string.dialog_confirm_delete),
            onNegativeClick = { showDeleteConfirmation = false },
            onPositiveClick = {
                showDeleteConfirmation = false
                page.configId?.let { viewModel.sendIntent(ConfigureIntent.DeleteConfig(it)) }
            },
        )
    }
}

@Composable
private fun SavedConfigDetailContentBody(
    uiState: ConfigureUiState,
    showEndpointOverrideToggle: Boolean,
    requestedFocusField: ConfigureEditableField?,
    onRequestedFocusHandled: () -> Unit,
    onNameChange: (String) -> Unit,
    onEndpointOverrideChange: (Boolean) -> Unit,
    onEndpointChange: (String) -> Unit,
    onModelChange: (String) -> Unit,
    onApiKeyChange: (String) -> Unit,
    onHeadersChange: (String) -> Unit,
    onProtocolSelected: (String) -> Unit,
    onThinkingLevelSelected: (String) -> Unit,
    onSupportsImagesChange: (Boolean) -> Unit,
    onToggleApiKeyVisibility: () -> Unit,
    onChatGptAction: () -> Unit = {},
    onOpenPromptEdit: () -> Unit,
    onProxyChange: (String) -> Unit,
    onMaxTokensChange: (String) -> Unit,
    onContextWindowChange: (String) -> Unit,
    onSave: () -> Unit,
    onShowModelCatalogSheet: () -> Unit = {},
    onHideModelCatalogSheet: () -> Unit = {},
    onSelectCatalogModel: (String) -> Unit = {},
    onShowAddModelDialog: () -> Unit = {},
) {
    // WHY: existing configs allow endpoint edits, while new configs follow provider policy.
    val policy = if (!showEndpointOverrideToggle) {
        ConfigurePagePolicy(
            showEndpointSection = true,
            showEndpointOverrideToggle = false,
            endpointEditable = true,
        )
    } else {
        onboardingConfigurePolicy(uiState.providerSpec)
    }
    EditableSettingsDetailFormScaffold(
        actionText = stringResource(R.string.ui_settings_configure_save),
        requestedFocusField = requestedFocusField,
        onRequestedFocusHandled = onRequestedFocusHandled,
        onActionClick = onSave,
        description = stringResource(R.string.ui_settings_configure_description),
        inlineErrorText = configureInlineErrorText(uiState.inlineError),
        actionEnabled = !uiState.isSaving && !uiState.chatGptBusy,
    ) { fieldController ->
        ConfigureIdentitySettingsBlock(
            uiState = uiState,
            showNameField = true,
            fieldController = fieldController,
            onNameChange = onNameChange,
            onPromptClick = onOpenPromptEdit,
            onProxyChange = onProxyChange,
        )

        ConfigureConnectionSettingsBlock(
            uiState = uiState,
            policy = policy,
            fieldController = fieldController,
            onEndpointOverrideChange = onEndpointOverrideChange,
            onEndpointChange = onEndpointChange,
            onModelChange = onModelChange,
            onApiKeyChange = onApiKeyChange,
            onToggleApiKeyVisibility = onToggleApiKeyVisibility,
            onChatGptAction = onChatGptAction,
            onHeadersChange = onHeadersChange,
            onShowModelCatalogSheet = onShowModelCatalogSheet,
            onShowAddModelDialog = onShowAddModelDialog,
        )

        ConfigureProtocolSettingsBlock(
            uiState = uiState,
            fieldController = fieldController,
            onSupportsImagesChange = onSupportsImagesChange,
            onProtocolSelected = onProtocolSelected,
            onThinkingLevelSelected = onThinkingLevelSelected,
            onMaxTokensChange = onMaxTokensChange,
            onContextWindowChange = onContextWindowChange,
        )
    }
}
