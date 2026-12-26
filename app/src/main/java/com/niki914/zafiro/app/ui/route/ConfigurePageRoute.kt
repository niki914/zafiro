package com.niki914.zafiro.app.ui.route

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.uikit.infra.nav.pageViewModel
import com.niki914.zafiro.app.ui.content.ConfigureEditableField
import com.niki914.zafiro.app.ui.content.ConfigurePageContent
import com.niki914.zafiro.app.ui.model.ConfigureEffect
import com.niki914.zafiro.app.ui.model.ConfigureIntent
import com.niki914.zafiro.app.ui.model.ConfigureScene
import com.niki914.zafiro.app.ui.model.ConfigureViewModel
import com.niki914.zafiro.app.ui.nav.ConfigurePage
import com.niki914.zafiro.app.ui.nav.DonePage
import com.niki914.zafiro.app.ui.nav.ZafiroPage

@Composable
internal fun ConfigurePageRoute(
    page: ConfigurePage,
    onPush: (ZafiroPage) -> Unit,
) {
    val viewModel = pageViewModel<ConfigureViewModel>(
        key = page.providerId,
    )
    val uiState by viewModel.uiStateFlow.collectAsState()
    val browser = LocalUriHandler.current
    val colors = providerButtonColors(uiState.providerSpec)
    var pendingFocusField by rememberSaveable {
        mutableStateOf<ConfigureEditableField?>(null)
    }

    LaunchedEffect(page.providerId) {
        viewModel.sendIntent(
            ConfigureIntent.Initialize(
                scene = ConfigureScene.Onboarding,
                providerId = page.providerId,
            ),
        )
    }
    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is ConfigureEffect.OpenChatGpt -> {
                    runCatchingCancellable { browser.openUri(effect.url) }
                        .onFailure { viewModel.sendIntent(ConfigureIntent.BrowserUnavailable) }
                }
                ConfigureEffect.OnboardingSaveSucceeded -> onPush(DonePage)
                ConfigureEffect.SettingsSaveSucceeded -> Unit
                ConfigureEffect.ConfigDeleted -> Unit
                ConfigureEffect.FocusName -> {
                    pendingFocusField = ConfigureEditableField.Name
                }

                ConfigureEffect.FocusModel -> {
                    pendingFocusField = ConfigureEditableField.Model
                }

                ConfigureEffect.FocusApiKey -> {
                    pendingFocusField = ConfigureEditableField.ApiKey
                }

                ConfigureEffect.FocusEndpoint -> {
                    pendingFocusField = ConfigureEditableField.Endpoint
                }

                ConfigureEffect.FocusProxy -> {
                    pendingFocusField = ConfigureEditableField.Proxy
                }

                ConfigureEffect.FocusHeaders -> Unit

                is ConfigureEffect.SaveFailed -> Unit
            }
        }
    }

    ConfigurePageContent(
        uiState = uiState,
        buttonDarkContainerColor = colors.darkContainerColor,
        buttonLightContainerColor = colors.lightContainerColor,
        buttonDarkContentColor = colors.darkContentColor,
        buttonLightContentColor = colors.lightContentColor,
        onEndpointOverrideChange = { enabled ->
            viewModel.sendIntent(ConfigureIntent.SetEndpointOverride(enabled))
        },
        onEndpointChange = { endpoint ->
            viewModel.sendIntent(ConfigureIntent.UpdateEndpoint(endpoint))
        },
        onModelChange = { model ->
            viewModel.sendIntent(ConfigureIntent.UpdateModel(model))
        },
        onApiKeyChange = { apiKey ->
            viewModel.sendIntent(ConfigureIntent.UpdateApiKey(apiKey))
        },
        onProtocolSelected = { wireId ->
            viewModel.sendIntent(ConfigureIntent.SelectProtocol(wireId))
        },
        onThinkingLevelSelected = { wireValue ->
            viewModel.sendIntent(ConfigureIntent.UpdateThinkingLevel(wireValue))
        },
        onSupportsImagesChange = { enabled ->
            viewModel.sendIntent(ConfigureIntent.UpdateSupportsImages(enabled))
        },
        onChatGptAction = { viewModel.sendIntent(ConfigureIntent.ChatGptAction) },
        onToggleApiKeyVisibility = {
            viewModel.sendIntent(ConfigureIntent.ToggleApiKeyVisibility)
        },
        onMaxTokensChange = { value ->
            viewModel.sendIntent(ConfigureIntent.UpdateMaxTokens(value))
        },
        onComplete = { viewModel.sendIntent(ConfigureIntent.Save) },
        onConfirmEndpointMismatch = { viewModel.sendIntent(ConfigureIntent.ConfirmEndpointMismatch) },
        onCancelEndpointMismatch = { viewModel.sendIntent(ConfigureIntent.CancelEndpointMismatch) },
        onShowModelCatalogSheet = { viewModel.sendIntent(ConfigureIntent.ShowModelCatalogSheet) },
        onHideModelCatalogSheet = { viewModel.sendIntent(ConfigureIntent.HideModelCatalogSheet) },
        onSelectCatalogModel = { viewModel.sendIntent(ConfigureIntent.SelectCatalogModel(it)) },
        onShowAddModelDialog = { viewModel.sendIntent(ConfigureIntent.ShowAddModelDialog) },
        onHideAddModelDialog = { viewModel.sendIntent(ConfigureIntent.HideAddModelDialog) },
        onAddAvailableModel = { viewModel.sendIntent(ConfigureIntent.AddAvailableModel(it)) },
        onRefreshModelCatalog = { viewModel.sendIntent(ConfigureIntent.RefreshModelCatalog) },
        requestedFocusField = pendingFocusField,
        onRequestedFocusHandled = {
            pendingFocusField = null
        },
    )
}
