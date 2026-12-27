// githooks:ignore-file file-token-limit
package com.niki914.zafiro.app.ui.model

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.niki914.logging.Logger
import com.niki914.okia.message.ThinkingLevel
import com.niki914.uikit.base.ComposeMVIViewModel
import com.niki914.zafiro.api.util.Debouncer
import com.niki914.zafiro.api.util.debouncer
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.api.util.tryIgnore
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.ui.settings.form.buildFormSpec
import com.niki914.zafiro.repo.AvailableModelItem
import com.niki914.zafiro.repo.AvailableModelSource
import com.niki914.zafiro.repo.CloudModelFacts
import com.niki914.zafiro.repo.LlmConfigSanitizer
import com.niki914.zafiro.repo.LlmConfigsDocument
import com.niki914.zafiro.repo.ModelCatalog
import com.niki914.zafiro.repo.ModelCatalogApi
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.repo.TokenCountText
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.repo.chatgpt.ChatGptAccounts
import com.niki914.zafiro.repo.chatgpt.ChatGptOAuth
import com.niki914.zafiro.repo.chatgpt.PlanPermissionMissing
import com.niki914.zafiro.repo.chatgpt.Registration
import com.niki914.zafiro.repo.chatgpt.SignInRequired
import com.niki914.zafiro.settings.model.ChatGptPlan
import com.niki914.zafiro.settings.model.LlmProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.UUID

enum class ConfigureScene {
    Onboarding,
    SettingsNew,
    SettingsEdit,
}

data class SavedConfigSummary(
    val id: String,
    val name: String,
    val providerBrandName: String = "",
    val modelId: String,
    val availableModels: List<AvailableModelItem> = emptyList(),
    val thinkingLevel: String = "",
    val isActive: Boolean,
)

data class ThinkingLevelOption(val wire: String, val label: String)

val THINKING_LEVEL_OPTIONS: List<ThinkingLevelOption> = listOf(
    ThinkingLevelOption("", "Default"),
    ThinkingLevelOption(ThinkingLevel.OFF.wireValue, "Off"),
    ThinkingLevelOption(ThinkingLevel.MINIMAL.wireValue, "Minimal"),
    ThinkingLevelOption(ThinkingLevel.LOW.wireValue, "Low"),
    ThinkingLevelOption(ThinkingLevel.MEDIUM.wireValue, "Medium"),
    ThinkingLevelOption(ThinkingLevel.HIGH.wireValue, "High"),
    ThinkingLevelOption(ThinkingLevel.XHIGH.wireValue, "X-High"),
    ThinkingLevelOption(ThinkingLevel.MAX.wireValue, "Max"),
)

internal fun summariesOf(document: LlmConfigsDocument): List<SavedConfigSummary> {
    return document.configs
        .sortedBy(SavedLlmConfig::createdAt)
        .map { config ->
            val providerSpec = ProviderSpecs.find(config.provider)
            val effectiveModels = if (config.model.isNotBlank() && config.availableModels.none { it.id == config.model }) {
                listOf(AvailableModelItem(config.model, AvailableModelSource.Custom)) + config.availableModels
            } else {
                config.availableModels
            }
            SavedConfigSummary(
                id = config.id,
                name = config.name.ifBlank { providerSpec.brandName },
                providerBrandName = providerSpec.brandName,
                modelId = config.model,
                availableModels = effectiveModels,
                thinkingLevel = config.thinkingLevel,
                isActive = config.id == document.activeId,
            )
        }
}

data class ConfigureUiState(
    val scene: ConfigureScene = ConfigureScene.Onboarding,
    val providerSpec: ProviderSpec = ProviderSpecs.default,
    val editingConfigId: String? = null,
    val configNameInput: String = "",
    val endpointOverrideEnabled: Boolean = false,
    val endpointInput: String = ProviderSpecs.default.officialEndpoint,
    val modelInput: String = "",
    val apiKeyInput: String = "",
    val apiKeyVisible: Boolean = false,
    val chatGptSignedIn: Boolean = false,
    val chatGptBusy: Boolean = false,
    val chatGptEmail: String? = null,
    val chatGptModels: Map<String, String> = emptyMap(),
    val protocolWireId: String = LlmProtocol.Default.wireId,
    val thinkingLevelWire: String = "",
    val supportsImages: Boolean = true,
    @param:StringRes val nameErrorResId: Int? = null,
    @param:StringRes val endpointErrorResId: Int? = null,
    @param:StringRes val modelErrorResId: Int? = null,
    @param:StringRes val apiKeyErrorResId: Int? = null,
    val headersInput: String = "",
    @param:StringRes val headersErrorResId: Int? = null,
    val promptInput: String = "",
    val proxyInput: String = "",
    @param:StringRes val proxyErrorResId: Int? = null,
    val maxTokensInput: String = "",
    @param:StringRes val maxTokensErrorResId: Int? = null,
    val contextWindowInput: String = "",
    @param:StringRes val contextWindowErrorResId: Int? = null,
    val isSaving: Boolean = false,
    val inlineError: ConfigureInlineError? = null,
    val initialSettingsSnapshot: ConfigureSnapshot? = null,
    val savedConfigs: List<SavedConfigSummary> = emptyList(),
    val activeConfigId: String? = null,
    val pendingEndpointMismatch: EndpointMismatch? = null,
    val modelCatalog: List<String> = emptyList(),
    val availableModels: List<AvailableModelItem> = emptyList(),
    val catalogFetchStatus: ModelCatalogFetchStatus = ModelCatalogFetchStatus.Idle,
    val showModelCatalogSheet: Boolean = false,
    val showAddModelDialog: Boolean = false,
)

val ConfigureUiState.usesChatGpt get() = providerSpec.id == ChatGptPlan.PROVIDER

enum class ModelCatalogFetchStatus {
    Idle,
    Loading,
    Success,
    Failure,
}

data class ConfigureSnapshot(
    val configName: String,
    val providerId: String,
    val endpoint: String,
    val model: String,
    val apiKey: String,
    val protocolWireId: String,
    val thinkingLevelWire: String,
    val supportsImages: Boolean,
    val prompt: String,
    val proxy: String,
    val maxTokens: String,
    val contextWindow: String,
    val headers: Map<String, String>? = emptyMap(),
    val headersInputFallback: String = "",
    val availableModels: List<AvailableModelItem> = emptyList(),
)

val ConfigureFormSpec = buildFormSpec<ConfigureSnapshot, String> {
    field("name", R.string.ui_settings_configure_name_label) { it.configName }
    field("prompt", R.string.ui_settings_configure_prompt_label) { it.prompt }
    field("proxy", R.string.ui_settings_configure_proxy_label) { it.proxy }
    field("endpoint", R.string.ui_onboard_configure_endpoint_label) { it.endpoint }
    field("model", R.string.ui_onboard_configure_model_label) { it.model }
    field("apiKey", R.string.ui_onboard_configure_api_key_label) { it.apiKey }
    field("headers", R.string.mcp_field_headers) { it.headers to it.headersInputFallback }
    field("protocol", R.string.ui_settings_configure_protocol_label) { it.protocolWireId }
    field("thinking", R.string.ui_settings_configure_thinking_label) { it.thinkingLevelWire }
    field("vision", R.string.ui_settings_configure_vision_label) { it.supportsImages }
    field("maxTokens", R.string.ui_settings_configure_max_tokens_label) { it.maxTokens }
    field("contextWindow", R.string.ui_settings_configure_context_window_label) { it.contextWindow }
}

val ConfigureUiState.hasUnsavedChanges: Boolean
    get() = scene != ConfigureScene.Onboarding &&
            ConfigureFormSpec.hasChanges(initialSettingsSnapshot, toSettingsSnapshot())

fun ConfigureUiState.unsavedFieldLabelRes(): List<Int> {
    return ConfigureFormSpec.dirtyFieldLabelRes(initialSettingsSnapshot, toSettingsSnapshot())
}

sealed interface ConfigureInlineError {
    data class LoadFailed(val reason: ConfigureErrorReason.LoadSettingsFailed) :
        ConfigureInlineError

    data class SaveFailed(val reason: ConfigureErrorReason.SaveSettingsFailed) :
        ConfigureInlineError
}

sealed interface ConfigureErrorReason {
    data class LoadSettingsFailed(val message: String) : ConfigureErrorReason
    data class SaveSettingsFailed(val message: String) : ConfigureErrorReason
}

sealed interface ConfigureIntent {
    data class Initialize(
        val scene: ConfigureScene,
        val providerId: String? = null,
        val configId: String? = null,
    ) : ConfigureIntent

    data class UpdateName(val value: String) : ConfigureIntent
    data class SetEndpointOverride(val enabled: Boolean) : ConfigureIntent
    data class UpdateEndpoint(val value: String) : ConfigureIntent
    data class UpdateModel(val value: String) : ConfigureIntent
    data class UpdateApiKey(val value: String) : ConfigureIntent
    data class UpdateHeaders(val value: String) : ConfigureIntent
    data class SelectProtocol(val wireId: String) : ConfigureIntent
    data class UpdateThinkingLevel(val wireValue: String) : ConfigureIntent
    data class UpdateSupportsImages(val enabled: Boolean) : ConfigureIntent
    data class UpdatePrompt(val value: String) : ConfigureIntent
    data class UpdateProxy(val value: String) : ConfigureIntent
    data class UpdateMaxTokens(val value: String) : ConfigureIntent
    data class UpdateContextWindow(val value: String) : ConfigureIntent
    data object ToggleApiKeyVisibility : ConfigureIntent
    data object ChatGptAction : ConfigureIntent
    data object BrowserUnavailable : ConfigureIntent
    data class ActivateConfig(val configId: String) : ConfigureIntent
    data class DeleteConfig(val configId: String) : ConfigureIntent
    data object Save : ConfigureIntent
    data object ShowModelCatalogSheet : ConfigureIntent
    data object HideModelCatalogSheet : ConfigureIntent
    data class SelectCatalogModel(val modelId: String) : ConfigureIntent
    data object ShowAddModelDialog : ConfigureIntent
    data object HideAddModelDialog : ConfigureIntent
    data class AddAvailableModel(val modelId: String) : ConfigureIntent
    data object RefreshModelCatalog : ConfigureIntent
    data object ConfirmEndpointMismatch : ConfigureIntent
    data object CancelEndpointMismatch : ConfigureIntent
}

sealed interface ConfigureEffect {
    class OpenChatGpt(val url: String) : ConfigureEffect
    data object OnboardingSaveSucceeded : ConfigureEffect
    data object SettingsSaveSucceeded : ConfigureEffect
    data class SaveFailed(val reason: ConfigureErrorReason) : ConfigureEffect
    data object FocusName : ConfigureEffect
    data object FocusModel : ConfigureEffect
    data object FocusApiKey : ConfigureEffect
    data object FocusEndpoint : ConfigureEffect
    data object FocusProxy : ConfigureEffect
    data object FocusHeaders : ConfigureEffect
    data object ConfigDeleted : ConfigureEffect
}

data class EndpointMismatch(
    val protocol: String,
    val expectedEndpoint: String,
    val currentEndpoint: String,
    val origin: Origin,
) {
    enum class Origin { SwitchProtocol, Save }
}

internal data class ConfigureViewModelDependencies(
    val loadDocument: suspend () -> LlmConfigsDocument,
    val upsertConfig: suspend (SavedLlmConfig) -> String?,
    val updateAvailableModels: suspend (String, List<AvailableModelItem>) -> Unit = { id, models ->
        XRepo.llmConfigs.updateAvailableModels(id, models)
    },
    val deleteConfig: suspend (String) -> Unit,
    val setActiveConfig: suspend (String) -> Unit,
    val fetchModelCatalog: suspend (
        modelsUrl: String,
        apiKey: String,
        protocol: LlmProtocol,
        headers: Map<String, String>,
    ) -> ModelCatalog,
    val saveModelFacts: suspend (endpoint: String, factsByModel: Map<String, CloudModelFacts>) -> Unit,
    val revisions: Flow<Long> = emptyFlow(),
) {
    companion object {
        val Default = ConfigureViewModelDependencies(
            loadDocument = { XRepo.llmConfigs.document() },
            upsertConfig = { XRepo.llmConfigs.upsert(it) },
            deleteConfig = { XRepo.llmConfigs.delete(it) },
            setActiveConfig = { XRepo.llmConfigs.setActive(it) },
            fetchModelCatalog = { modelsUrl, apiKey, protocol, headers ->
                ModelCatalogApi.fetch(modelsUrl, apiKey, protocol, headers)
            },
            saveModelFacts = { endpoint, factsByModel ->
                XRepo.cloudFacts.saveProviderFacts(endpoint, factsByModel)
            },
            revisions = XRepo.llmConfigs.revision,
        )
    }
}

class ConfigureViewModel internal constructor(
    private val dependencies: ConfigureViewModelDependencies,
) : ComposeMVIViewModel<ConfigureIntent, ConfigureUiState, ConfigureEffect>() {
    constructor() : this(ConfigureViewModelDependencies.Default)

    init {
        viewModelScope.launch {
            dependencies.revisions.collect {
                refreshSavedConfigs()
            }
        }
    }

    private suspend fun refreshSavedConfigs() {
        tryIgnore {
            val document = dependencies.loadDocument()
            updateState {
                copy(
                    savedConfigs = summariesOf(document),
                    activeConfigId = document.activeId,
                )
            }
        }
    }

    override fun initUiState(): ConfigureUiState = ConfigureUiState()

    private companion object {
        private const val LOG_TAG = "niki914_zafiro_ConfigureViewModel"
        private const val CATALOG_DEBOUNCE_MS = 50L
    }

    // WHY: guard against re-initializing on composition re-entry so user drafts are not wiped.
    private var initializedKey: Triple<ConfigureScene, String?, String?>? = null
    private val catalogDebouncer: Debouncer = viewModelScope.debouncer(CATALOG_DEBOUNCE_MS)
    private var lastCatalogKey: CatalogKey? = null
    private var chatGptJob: Job? = null
    private var draftAccount: Registration? = null
    private var draftConfigId = newConfigId()

    override suspend fun handleIntent(intent: ConfigureIntent) {
        when (intent) {
            is ConfigureIntent.Initialize ->
                initialize(intent.scene, intent.providerId, intent.configId)

            is ConfigureIntent.UpdateName -> updateState {
                copy(configNameInput = intent.value, nameErrorResId = null, inlineError = null)
            }

            is ConfigureIntent.SetEndpointOverride -> setEndpointOverride(intent.enabled)

            is ConfigureIntent.UpdateEndpoint -> updateState {
                copy(endpointInput = intent.value, endpointErrorResId = null, inlineError = null)
            }.also { scheduleCatalogFetch() }

            is ConfigureIntent.UpdateModel -> updateState {
                copy(modelInput = intent.value, modelErrorResId = null, inlineError = null)
            }

            is ConfigureIntent.UpdateApiKey -> updateState {
                copy(apiKeyInput = intent.value, apiKeyErrorResId = null, inlineError = null)
            }.also { scheduleCatalogFetch() }

            is ConfigureIntent.UpdateHeaders -> updateState {
                copy(headersInput = intent.value, headersErrorResId = null, inlineError = null)
            }.also { scheduleCatalogFetch() }

            is ConfigureIntent.SelectProtocol -> handleProtocolSwitch(intent.wireId)

            is ConfigureIntent.UpdateThinkingLevel -> updateState {
                copy(thinkingLevelWire = intent.wireValue)
            }

            is ConfigureIntent.UpdateSupportsImages -> updateState {
                copy(supportsImages = intent.enabled)
            }

            is ConfigureIntent.UpdatePrompt -> updateState {
                copy(promptInput = intent.value, inlineError = null)
            }

            is ConfigureIntent.UpdateProxy -> updateState {
                copy(proxyInput = intent.value, proxyErrorResId = null, inlineError = null)
            }

            is ConfigureIntent.UpdateMaxTokens -> updateState {
                copy(maxTokensInput = intent.value, maxTokensErrorResId = null, inlineError = null)
            }

            is ConfigureIntent.UpdateContextWindow -> updateState {
                copy(
                    contextWindowInput = intent.value,
                    contextWindowErrorResId = null,
                    inlineError = null,
                )
            }

            ConfigureIntent.ChatGptAction -> chatGptAction()
            ConfigureIntent.BrowserUnavailable -> {
                chatGptJob?.cancel()
                updateState { copy(chatGptBusy = false, apiKeyErrorResId = R.string.chatgpt_failed) }
            }
            ConfigureIntent.ToggleApiKeyVisibility -> updateState {
                copy(apiKeyVisible = !apiKeyVisible)
            }

            is ConfigureIntent.ActivateConfig -> activateConfig(intent.configId)
            is ConfigureIntent.DeleteConfig -> deleteConfig(intent.configId)
            ConfigureIntent.Save -> handleSave()
            ConfigureIntent.ConfirmEndpointMismatch -> confirmEndpointMismatch()
            ConfigureIntent.CancelEndpointMismatch -> cancelEndpointMismatch()
            ConfigureIntent.ShowModelCatalogSheet -> updateState {
                copy(showModelCatalogSheet = true)
            }

            ConfigureIntent.HideModelCatalogSheet -> updateState {
                copy(showModelCatalogSheet = false)
            }

            is ConfigureIntent.SelectCatalogModel -> updateState {
                val trimmed = intent.modelId.trim()
                val updated = if (trimmed.isNotBlank() && availableModels.none { it.id == trimmed }) {
                    availableModels + AvailableModelItem(trimmed, AvailableModelSource.Remote)
                } else {
                    availableModels
                }
                copy(
                    modelInput = trimmed,
                    availableModels = updated,
                    modelErrorResId = null,
                    inlineError = null,
                    showModelCatalogSheet = false,
                )
            }

            ConfigureIntent.ShowAddModelDialog -> updateState {
                copy(showAddModelDialog = true)
            }

            ConfigureIntent.HideAddModelDialog -> updateState {
                copy(showAddModelDialog = false)
            }

            is ConfigureIntent.AddAvailableModel -> {
                val trimmed = intent.modelId.trim()
                if (trimmed.isNotBlank()) {
                    val currentModels = currentState.availableModels
                    val updated = if (currentModels.any { it.id == trimmed }) {
                        currentModels
                    } else {
                        currentModels + AvailableModelItem(trimmed, AvailableModelSource.Custom)
                    }
                    updateState {
                        copy(
                            availableModels = updated,
                            modelInput = trimmed,
                            modelErrorResId = null,
                            inlineError = null,
                            showAddModelDialog = false,
                        )
                    }
                    val editingId = currentState.editingConfigId
                    if (editingId != null) {
                        viewModelScope.launch {
                            runCatchingCancellable {
                                dependencies.updateAvailableModels(editingId, updated)
                            }.onFailure { throwable ->
                                Logger.w(LOG_TAG, "auto-persist custom model failed: ${throwable.message}")
                            }
                        }
                    }
                } else {
                    updateState { copy(showAddModelDialog = false) }
                }
            }

            ConfigureIntent.RefreshModelCatalog -> {
                if (currentState.usesChatGpt) loadChatGptModels() else refreshModelCatalog()
            }
        }
    }

    private suspend fun initialize(
        scene: ConfigureScene,
        initialProviderId: String?,
        configId: String?,
    ) {
        val key = Triple(scene, initialProviderId, configId)
        if (key == initializedKey) return
        lastCatalogKey = null
        chatGptJob?.cancel()
        draftAccount = null
        draftConfigId = newConfigId()
        updateState { copy(chatGptBusy = false, chatGptSignedIn = false, chatGptEmail = null, chatGptModels = emptyMap()) }
        catalogDebouncer.cancel()
        runCatchingCancellable {
            val document = dependencies.loadDocument()
            Logger.d(LOG_TAG, "initialize scene=$scene configs=${document.configs.size}")
            when (scene) {
                ConfigureScene.Onboarding ->
                    initializeOnboarding(document, initialProviderId)

                ConfigureScene.SettingsNew ->
                    initializeNew(document, initialProviderId)

                ConfigureScene.SettingsEdit ->
                    initializeEdit(document, configId ?: document.activeId)
            }
            // WHY: record initializedKey only after load succeeds so failed loads can retry on re-entry.
            initializedKey = key
            if (currentState.usesChatGpt) {
                currentState.editingConfigId?.let { id ->
                    val account = ChatGptAccounts.get(id)
                    updateState { copy(chatGptEmail = account?.email, chatGptSignedIn = account?.credentials != null) }
                    if (account?.credentials != null) loadChatGptModels()
                }
            } else scheduleCatalogFetch(immediate = true)
        }.onFailure { throwable ->
            val message = throwable.message ?: throwable::class.java.simpleName
            Logger.w(LOG_TAG, "initialize failed scene=$scene reason=$message")
            val reason = ConfigureErrorReason.LoadSettingsFailed(message)
            updateState {
                copy(
                    scene = scene,
                    isSaving = false,
                    inlineError = ConfigureInlineError.LoadFailed(reason)
                )
            }
        }
    }


    private fun initializeOnboarding(document: LlmConfigsDocument, initialProviderId: String?) {
        val resolvedProviderId = initialProviderId?.takeIf(String::isNotBlank)
            ?: ProviderSpecs.default.id
        val providerSpec = ProviderSpecs.find(resolvedProviderId)
        updateState {
            val next = copy(
                scene = ConfigureScene.Onboarding,
                providerSpec = providerSpec,
                editingConfigId = null,
                configNameInput = providerSpec.brandName,
                endpointOverrideEnabled = false,
                endpointInput = providerSpec.officialEndpoint,
                modelInput = providerSpec.initialModelId.orEmpty(),
                apiKeyInput = "",
                apiKeyVisible = false,
                protocolWireId = providerSpec.defaultProtocol,
                thinkingLevelWire = ThinkingLevel.Default.wireValue,
                nameErrorResId = null,
                endpointErrorResId = null,
                modelErrorResId = null,
                apiKeyErrorResId = null,
                headersInput = "",
                headersErrorResId = null,
                promptInput = "",
                proxyInput = "",
                proxyErrorResId = null,
                // WHY: leave blank so cloud/gateway defaults apply instead of pinning a static value.
                maxTokensInput = "",
                maxTokensErrorResId = null,
                contextWindowInput = "",
                contextWindowErrorResId = null,
                isSaving = false,
                inlineError = null,
                initialSettingsSnapshot = null,
                savedConfigs = summariesOf(document),
                activeConfigId = document.activeId,
                // WHY: clear modelCatalog on init because the VM can be reused across config sessions.
                modelCatalog = emptyList(),
                availableModels = emptyList(),
                catalogFetchStatus = ModelCatalogFetchStatus.Idle,
                showAddModelDialog = false,
                showModelCatalogSheet = false,
            )
            next
        }
    }

    private fun defaultUniqueConfigName(brandName: String, existing: List<SavedLlmConfig>): String {
        val existingNames = existing.map { it.name.trim() }.toSet()
        if (brandName !in existingNames) return brandName
        var counter = 2
        while ("$brandName $counter" in existingNames) {
            counter++
        }
        return "$brandName $counter"
    }

    private fun initializeNew(document: LlmConfigsDocument, initialProviderId: String?) {
        val providerSpec = ProviderSpecs.find(initialProviderId)
        val defaultName = defaultUniqueConfigName(providerSpec.brandName, document.configs)
        updateState {
            val next = copy(
                scene = ConfigureScene.SettingsNew,
                providerSpec = providerSpec,
                editingConfigId = null,
                configNameInput = defaultName,
                endpointOverrideEnabled = false,
                endpointInput = providerSpec.officialEndpoint,
                modelInput = providerSpec.initialModelId.orEmpty(),
                apiKeyInput = "",
                apiKeyVisible = false,
                protocolWireId = providerSpec.defaultProtocol,
                thinkingLevelWire = ThinkingLevel.Default.wireValue,
                nameErrorResId = null,
                endpointErrorResId = null,
                modelErrorResId = null,
                apiKeyErrorResId = null,
                headersInput = "",
                headersErrorResId = null,
                promptInput = "",
                proxyInput = "",
                proxyErrorResId = null,
                // WHY: leave blank so cloud/gateway defaults apply instead of pinning a static value.
                maxTokensInput = "",
                maxTokensErrorResId = null,
                contextWindowInput = "",
                contextWindowErrorResId = null,
                isSaving = false,
                inlineError = null,
                savedConfigs = summariesOf(document),
                activeConfigId = document.activeId,
                // WHY: clear modelCatalog on init because the VM can be reused across config sessions.
                modelCatalog = emptyList(),
                availableModels = emptyList(),
                catalogFetchStatus = ModelCatalogFetchStatus.Idle,
                showAddModelDialog = false,
                showModelCatalogSheet = false,
            )
            // WHY: snapshot must reflect the initialized state so an untouched form is not marked dirty.
            next.copy(initialSettingsSnapshot = next.toSettingsSnapshot())
        }
    }

    private fun initializeEdit(document: LlmConfigsDocument, configId: String?) {
        val target = configId?.let { id ->
            document.configs.firstOrNull { it.id == id.trim() }
        }
        if (target == null) {
            initializeNew(document, null)
            return
        }
        val providerSpec = ProviderSpecs.find(target.provider)
        val plan = target.provider == ChatGptPlan.PROVIDER
        updateState {
            val next = copy(
                scene = ConfigureScene.SettingsEdit,
                providerSpec = providerSpec,
                editingConfigId = target.id,
                configNameInput = target.name,
                endpointOverrideEnabled = true,
                endpointInput = if (plan) ChatGptPlan.ENDPOINT else target.endpoint.trim().ifBlank { providerSpec.officialEndpoint },
                modelInput = target.model,
                apiKeyInput = if (plan) "" else target.apiKey,
                apiKeyVisible = false,
                protocolWireId = if (plan) providerSpec.defaultProtocol else LlmProtocol.fromWire(target.protocol).wireId,
                thinkingLevelWire = target.thinkingLevel,
                supportsImages = target.supportsImages,
                nameErrorResId = null,
                endpointErrorResId = null,
                modelErrorResId = null,
                apiKeyErrorResId = null,
                headersInput = if (plan) "" else HeadersJsonCodec.format(target.headers),
                headersErrorResId = null,
                promptInput = target.prompt,
                proxyInput = target.proxy,
                proxyErrorResId = null,
                maxTokensInput = if (plan) "" else target.maxTokensText,
                maxTokensErrorResId = null,
                contextWindowInput = target.contextWindowText,
                contextWindowErrorResId = null,
                isSaving = false,
                inlineError = null,
                savedConfigs = summariesOf(document),
                activeConfigId = document.activeId,
                // WHY: clear modelCatalog on init because the VM can be reused across config sessions.
                modelCatalog = emptyList(),
                availableModels = target.availableModels,
                catalogFetchStatus = ModelCatalogFetchStatus.Idle,
                showAddModelDialog = false,
                showModelCatalogSheet = false,
            )
            // WHY: snapshot must reflect the initialized state so an untouched form is not marked dirty.
            next.copy(initialSettingsSnapshot = next.toSettingsSnapshot())
        }
    }

    private fun chatGptAction() {
        if (!currentState.usesChatGpt || currentState.isSaving) return
        if (currentState.chatGptBusy) {
            if (currentState.chatGptSignedIn) return
            chatGptJob?.cancel()
            updateState { copy(chatGptBusy = false) }
            return
        }
        chatGptJob?.cancel()
        val id = currentState.editingConfigId
        val signOut = currentState.chatGptSignedIn
        updateState { copy(chatGptBusy = true, apiKeyErrorResId = null) }
        chatGptJob = viewModelScope.launch {
            runCatchingCancellable {
                if (signOut) {
                    if (id != null) {
                        ChatGptAccounts.signOut(id)
                    } else {
                        draftAccount?.let { account ->
                            draftAccount = account.copy(credentials = null)
                            withContext(Dispatchers.IO) { runCatchingCancellable { ChatGptOAuth.revoke(account) } }
                        }
                    }
                    updateState {
                        copy(
                            chatGptSignedIn = false,
                            chatGptBusy = false,
                            chatGptModels = emptyMap(),
                            modelCatalog = emptyList(),
                            availableModels = availableModels.filter { it.source == AvailableModelSource.Custom },
                            catalogFetchStatus = ModelCatalogFetchStatus.Idle,
                        )
                    }
                } else {
                    val previous = if (id == null) draftAccount else ChatGptAccounts.get(id)
                    val account = ChatGptOAuth.authorize(
                        ChatGptAccounts.hostId(), previous, XRepo.context().getString(R.string.chatgpt_return),
                    ) { sendEffect(ConfigureEffect.OpenChatGpt(it)) }
                    if (id == null) draftAccount = account else ChatGptAccounts.save(id, account)
                    updateState {
                        copy(chatGptSignedIn = true, chatGptBusy = false, chatGptEmail = account.email,
                            apiKeyErrorResId = null)
                    }
                    fetchChatGptModels()
                }
            }.onFailure { failure ->
                updateState {
                    copy(chatGptBusy = false, apiKeyErrorResId = if (failure is PlanPermissionMissing) {
                        R.string.chatgpt_permission
                    } else R.string.chatgpt_failed)
                }
            }
        }
    }

    private fun loadChatGptModels() {
        if (!currentState.chatGptSignedIn || currentState.chatGptBusy) return
        chatGptJob?.cancel()
        chatGptJob = viewModelScope.launch { fetchChatGptModels() }
    }

    private suspend fun fetchChatGptModels() {
        updateState { copy(catalogFetchStatus = ModelCatalogFetchStatus.Loading) }
        runCatchingCancellable {
            val token = currentState.editingConfigId?.let { ChatGptAccounts.accessToken(it) }
                ?: draftAccount?.credentials?.accessToken ?: throw SignInRequired()
            val models = withContext(Dispatchers.IO) { ChatGptOAuth.models(token) }
            check(models.isNotEmpty())
            val ids = models.keys.toList()
            updateState {
                copy(
                    modelInput = modelInput.ifBlank { ids.first() },
                    modelErrorResId = null,
                    modelCatalog = ids,
                    chatGptModels = models,
                    apiKeyErrorResId = null,
                    availableModels = mergeAvailableModelsWithRemote(availableModels, ids),
                    catalogFetchStatus = ModelCatalogFetchStatus.Success,
                )
            }
        }.onFailure { failure ->
            updateState {
                val expired = failure is SignInRequired || failure is PlanPermissionMissing
                copy(
                    chatGptSignedIn = !expired,
                    apiKeyErrorResId = when (failure) {
                        is PlanPermissionMissing -> R.string.chatgpt_permission
                        is SignInRequired -> R.string.chatgpt_failed
                        else -> R.string.chatgpt_catalog_failed
                    },
                    catalogFetchStatus = ModelCatalogFetchStatus.Failure,
                )
            }
        }
    }

    // WHY: debounces catalog fetch by 50ms, deduplicates by endpoint/key/protocol, and backfills modelInput only when blank.
    private fun scheduleCatalogFetch(immediate: Boolean = false) {
        if (currentState.usesChatGpt) return
        val delayMs = if (immediate) 0L else CATALOG_DEBOUNCE_MS
        catalogDebouncer.debounce(delayMs) {
            val state = currentState
            val headers = (HeadersJsonCodec.parse(state.headersInput, validateHttpChars = true) as? HeadersParseResult.Success)
                ?.headers.orEmpty()
            val key = CatalogKey(
                endpoint = LlmConfigSanitizer.sanitizeEndpoint(state.endpointInput),
                apiKey = LlmConfigSanitizer.sanitizeApiKey(state.apiKeyInput),
                protocolWireId = state.protocolWireId,
                headers = headers,
            )
            if (key == lastCatalogKey) return@debounce
            if (key.endpoint.isBlank() || key.apiKey.isBlank()) return@debounce
            val protocol = LlmProtocol.fromWire(key.protocolWireId)
            val modelsUrl = EndpointInference.modelsUrl(key.endpoint, protocol)
                ?: return@debounce
            lastCatalogKey = key
            runCatchingCancellable {
                val catalog = dependencies.fetchModelCatalog(modelsUrl, key.apiKey, protocol, key.headers)
                // WHY: persist cloud model facts per endpoint+model independently of Save; skip empty facts to preserve existing cache.
                if (catalog.facts.isNotEmpty()) {
                    runCatchingCancellable {
                        dependencies.saveModelFacts(key.endpoint, catalog.facts)
                    }.onFailure { throwable ->
                        Logger.w(LOG_TAG, "save model facts failed: ${throwable.message}")
                    }
                }
                val ids = catalog.ids
                updateState {
                    val merged = mergeAvailableModelsWithRemote(availableModels, ids)
                    if (modelInput.isBlank() && ids.isNotEmpty()) {
                        copy(
                            modelCatalog = ids,
                            availableModels = merged,
                            modelInput = ids.first(),
                            modelErrorResId = null,
                            inlineError = null,
                            showModelCatalogSheet = false,
                        )
                    } else {
                        copy(
                            modelCatalog = ids,
                            availableModels = merged,
                        )
                    }
                }
                val editingId = currentState.editingConfigId
                if (editingId != null && ids.isNotEmpty()) {
                    runCatchingCancellable {
                        dependencies.updateAvailableModels(editingId, currentState.availableModels)
                    }.onFailure { throwable ->
                        Logger.w(LOG_TAG, "auto-persist catalog fetch failed: ${throwable.message}")
                    }
                }
            }.onFailure { throwable ->
                Logger.w(LOG_TAG, "catalog fetch failed: ${throwable.message}")
            }
        }
    }

    private suspend fun refreshModelCatalog() {
        if (currentState.catalogFetchStatus == ModelCatalogFetchStatus.Loading) return
        updateState { copy(catalogFetchStatus = ModelCatalogFetchStatus.Loading) }
        val state = currentState
        val endpoint = LlmConfigSanitizer.sanitizeEndpoint(state.endpointInput)
        val apiKey = LlmConfigSanitizer.sanitizeApiKey(state.apiKeyInput)
        val headers = (HeadersJsonCodec.parse(state.headersInput, validateHttpChars = true) as? HeadersParseResult.Success)
            ?.headers.orEmpty()
        val protocolWireId = state.protocolWireId
        if (endpoint.isBlank() || apiKey.isBlank()) {
            updateState { copy(catalogFetchStatus = ModelCatalogFetchStatus.Failure) }
            return
        }
        val protocol = LlmProtocol.fromWire(protocolWireId)
        val modelsUrl = EndpointInference.modelsUrl(endpoint, protocol)
        if (modelsUrl == null) {
            updateState { copy(catalogFetchStatus = ModelCatalogFetchStatus.Failure) }
            return
        }
        runCatchingCancellable {
            val catalog = dependencies.fetchModelCatalog(modelsUrl, apiKey, protocol, headers)
            if (catalog.facts.isNotEmpty()) {
                runCatchingCancellable {
                    dependencies.saveModelFacts(endpoint, catalog.facts)
                }.onFailure { throwable ->
                    Logger.w(LOG_TAG, "save model facts failed: ${throwable.message}")
                }
            }
            val ids = catalog.ids
            updateState {
                val merged = mergeAvailableModelsWithRemote(availableModels, ids)
                copy(
                    modelCatalog = ids,
                    availableModels = merged,
                    catalogFetchStatus = if (ids.isNotEmpty()) ModelCatalogFetchStatus.Success else ModelCatalogFetchStatus.Failure,
                )
            }
            val editingId = currentState.editingConfigId
            if (editingId != null && ids.isNotEmpty()) {
                runCatchingCancellable {
                    dependencies.updateAvailableModels(editingId, currentState.availableModels)
                }.onFailure { throwable ->
                    Logger.w(LOG_TAG, "auto-persist catalog refresh failed: ${throwable.message}")
                }
            }
        }.onFailure { throwable ->
            Logger.w(LOG_TAG, "catalog fetch failed: ${throwable.message}")
            updateState { copy(catalogFetchStatus = ModelCatalogFetchStatus.Failure) }
        }
    }

    private fun mergeAvailableModelsWithRemote(
        current: List<AvailableModelItem>,
        remoteIds: List<String>,
    ): List<AvailableModelItem> {
        val customItems = current.filter { it.source == AvailableModelSource.Custom }
        val remoteItems = remoteIds.mapNotNull { id ->
            val trimmed = id.trim()
            if (trimmed.isBlank() || customItems.any { it.id == trimmed }) null
            else AvailableModelItem(trimmed, AvailableModelSource.Remote)
        }
        return customItems + remoteItems
    }

    private data class CatalogKey(
        val endpoint: String,
        val apiKey: String,
        val protocolWireId: String,
        val headers: Map<String, String> = emptyMap(),
    )

    private fun setEndpointOverride(enabled: Boolean) {
        updateState {
            val nextEndpointInput = if (enabled) {
                endpointInput.takeIf(String::isNotBlank) ?: providerSpec.officialEndpoint
            } else {
                providerSpec.officialEndpoint
            }
            copy(
                endpointOverrideEnabled = enabled,
                endpointInput = nextEndpointInput,
                endpointErrorResId = null,
                inlineError = null,
            )
        }
        scheduleCatalogFetch()
    }

    private suspend fun activateConfig(configId: String) {
        dependencies.setActiveConfig(configId)
        updateState {
            copy(
                activeConfigId = configId,
                savedConfigs = savedConfigs.map { summary ->
                    summary.copy(isActive = summary.id == configId)
                },
            )
        }
    }

    private suspend fun deleteConfig(configId: String) {
        dependencies.deleteConfig(configId)
        val document = dependencies.loadDocument()
        updateState {
            copy(
                savedConfigs = summariesOf(document),
                activeConfigId = document.activeId,
                // WHY: deleting the currently edited config clears editingConfigId so the next Save creates a new config.
                editingConfigId = editingConfigId?.takeIf { it != configId },
                initialSettingsSnapshot = initialSettingsSnapshot?.takeIf {
                    editingConfigId != configId
                },
            )
        }
        sendEffect(ConfigureEffect.ConfigDeleted)
    }

    private fun handleProtocolSwitch(newProtocolWireId: String) {
        if (newProtocolWireId == currentState.protocolWireId) {
            return
        }
        val newProtocol = LlmProtocol.fromWire(newProtocolWireId)
        val currentEndpoint = currentState.endpointInput.trim()
        if (currentEndpoint.isBlank() ||
            EndpointInference.endpointMatchesProtocol(currentEndpoint, newProtocol)
        ) {
            switchProtocolQuietly(newProtocolWireId)
            return
        }
        if (EndpointInference.isPresetEndpoint(currentEndpoint)) {
            updateState {
                copy(
                    endpointInput = EndpointInference.replaceSuffix(currentEndpoint, newProtocol),
                    protocolWireId = newProtocolWireId,
                )
            }
            scheduleCatalogFetch()
            return
        }
        updateState {
            copy(
                pendingEndpointMismatch = EndpointMismatch(
                    protocol = newProtocolWireId,
                    expectedEndpoint = EndpointInference.replaceSuffix(
                        currentEndpoint,
                        newProtocol
                    ),
                    currentEndpoint = currentEndpoint,
                    origin = EndpointMismatch.Origin.SwitchProtocol,
                )
            )
        }
    }

    private suspend fun handleSave() {
        if (!validate()) return
        val currentProtocol = LlmProtocol.fromWire(currentState.protocolWireId)
        val currentEndpoint = currentState.endpointInput.trim()
        if (EndpointInference.endpointMatchesProtocol(currentEndpoint, currentProtocol)) {
            saveConfig()
            return
        }
        if (EndpointInference.isPresetEndpoint(currentEndpoint)) {
            updateState {
                copy(
                    endpointInput = EndpointInference.replaceSuffix(
                        currentEndpoint,
                        currentProtocol
                    )
                )
            }
            saveConfig()
            return
        }
        updateState {
            copy(
                pendingEndpointMismatch = EndpointMismatch(
                    protocol = currentState.protocolWireId,
                    expectedEndpoint = EndpointInference.replaceSuffix(
                        currentEndpoint,
                        currentProtocol
                    ),
                    currentEndpoint = currentEndpoint,
                    origin = EndpointMismatch.Origin.Save,
                )
            )
        }
    }

    private suspend fun confirmEndpointMismatch() {
        val pending = currentState.pendingEndpointMismatch ?: return
        updateState {
            copy(
                endpointInput = pending.expectedEndpoint,
                endpointErrorResId = null,
                inlineError = null,
                pendingEndpointMismatch = null,
                protocolWireId = when (pending.origin) {
                    EndpointMismatch.Origin.SwitchProtocol -> pending.protocol
                    EndpointMismatch.Origin.Save -> protocolWireId
                },
            )
        }
        if (pending.origin == EndpointMismatch.Origin.Save) {
            save()
        }
    }

    private suspend fun cancelEndpointMismatch() {
        val pending = currentState.pendingEndpointMismatch ?: return
        updateState { copy(pendingEndpointMismatch = null) }
        when (pending.origin) {
            EndpointMismatch.Origin.SwitchProtocol -> {
                switchProtocolQuietly(pending.protocol)
            }

            EndpointMismatch.Origin.Save -> {
                save()
            }
        }
    }

    private fun switchProtocolQuietly(wireId: String) {
        updateState { copy(protocolWireId = wireId) }
        scheduleCatalogFetch()
    }

    private suspend fun validate(): Boolean {
        if (currentState.isSaving) {
            return false
        }
        if (currentState.usesChatGpt && (!currentState.chatGptSignedIn || currentState.chatGptBusy)) {
            updateState { copy(apiKeyErrorResId = R.string.chatgpt_sign_in) }
            return false
        }
        val trimmedName = currentState.configNameInput.trim()
        val duplicateExists = dependencies.loadDocument().configs.any {
            it.id != currentState.editingConfigId && it.name.trim() == trimmedName
        }
        if (duplicateExists) {
            updateState {
                copy(nameErrorResId = R.string.ui_settings_configure_error_name_duplicate)
            }
            sendEffect(ConfigureEffect.FocusName)
            return false
        }
        when (val invalidField = currentState.firstInvalidField()) {
            ConfigureFieldTarget.Model -> {
                updateState { copy(modelErrorResId = R.string.ui_settings_configure_error_required) }
                sendEffect(ConfigureEffect.FocusModel)
                return false
            }

            ConfigureFieldTarget.ApiKey -> {
                updateState { copy(apiKeyErrorResId = R.string.ui_settings_configure_error_required) }
                sendEffect(ConfigureEffect.FocusApiKey)
                return false
            }

            ConfigureFieldTarget.Endpoint -> {
                updateState {
                    copy(endpointErrorResId = R.string.ui_settings_configure_error_required)
                }
                sendEffect(ConfigureEffect.FocusEndpoint)
                return false
            }

            ConfigureFieldTarget.Proxy -> {
                updateState {
                    copy(proxyErrorResId = R.string.ui_settings_configure_error_proxy_invalid)
                }
                sendEffect(ConfigureEffect.FocusProxy)
                return false
            }

            ConfigureFieldTarget.MaxTokens -> {
                updateState {
                    copy(maxTokensErrorResId = R.string.ui_settings_configure_error_max_tokens_invalid)
                }
                return false
            }

            ConfigureFieldTarget.ContextWindow -> {
                updateState {
                    copy(
                        contextWindowErrorResId =
                            R.string.ui_settings_configure_error_context_window_invalid,
                    )
                }
                return false
            }

            null -> Unit
        }
        val headersResult = HeadersJsonCodec.parse(currentState.headersInput, validateHttpChars = true)
        if (headersResult is HeadersParseResult.Error) {
            updateState { copy(headersErrorResId = headersResult.messageResId) }
            sendEffect(ConfigureEffect.FocusHeaders)
            return false
        }
        return true
    }

    private suspend fun save() {
        if (validate()) {
            saveConfig()
        }
    }

    private suspend fun saveConfig() {
        updateState {
            copy(isSaving = true, inlineError = null)
        }
        runCatchingCancellable {
            val current = currentState
            val targetConfigId = current.editingConfigId ?: draftConfigId
            val draft = draftAccount.takeIf { current.usesChatGpt && current.editingConfigId == null }
            if (draft != null) ChatGptAccounts.save(targetConfigId, draft)
            runCatchingCancellable {
                dependencies.upsertConfig(current.toSavedLlmConfig().copy(id = targetConfigId))
            }.onFailure {
                if (draft != null) ChatGptAccounts.discardDraft(targetConfigId)
            }.getOrThrow()
            draftAccount = null
            val refreshed = dependencies.loadDocument()
            updateState {
                val next = copy(
                    isSaving = false,
                    inlineError = null,
                    // WHY: repo auto-activates newly created configs; editing an existing config preserves activeId.
                    activeConfigId = if (current.editingConfigId == null) {
                        targetConfigId
                    } else {
                        refreshed.activeId
                    },
                    savedConfigs = summariesOf(refreshed),
                    editingConfigId = targetConfigId,
                )
                next.copy(initialSettingsSnapshot = next.toSettingsSnapshot())
            }
            when (currentState.scene) {
                ConfigureScene.Onboarding -> sendEffect(ConfigureEffect.OnboardingSaveSucceeded)
                ConfigureScene.SettingsNew,
                ConfigureScene.SettingsEdit,
                    -> sendEffect(ConfigureEffect.SettingsSaveSucceeded)
            }
        }.onFailure { throwable ->
            val message = throwable.message ?: throwable::class.java.simpleName
            Logger.w(LOG_TAG, "save failed reason=$message")
            val reason = ConfigureErrorReason.SaveSettingsFailed(message)
            updateState {
                copy(isSaving = false, inlineError = ConfigureInlineError.SaveFailed(reason))
            }
            sendEffect(ConfigureEffect.SaveFailed(reason))
        }
    }

    private fun newConfigId(): String {
        return "cfg-" + UUID.randomUUID().toString().replace("-", "").take(12)
    }
}

private fun ConfigureUiState.toSavedLlmConfig(): SavedLlmConfig {
    val parsedHeaders = (HeadersJsonCodec.parse(headersInput, validateHttpChars = true) as? HeadersParseResult.Success)
        ?.headers.orEmpty()
    return SavedLlmConfig(
        id = editingConfigId.orEmpty(),
        name = configNameInput,
        provider = providerSpec.id,
        endpoint = LlmConfigSanitizer.sanitizeEndpoint(resolvedEndpoint()),
        apiKey = LlmConfigSanitizer.sanitizeApiKey(apiKeyInput),
        model = modelInput,
        availableModels = availableModels,
        protocol = protocolWireId,
        thinkingLevel = thinkingLevelWire,
        supportsImages = supportsImages,
        prompt = promptInput.trim(),
        proxy = proxyInput,
        maxTokensText = maxTokensInput.trim(),
        contextWindowText = contextWindowInput.trim(),
        headers = parsedHeaders,
        createdAt = 0L,
        updatedAt = 0L,
    )
}

private fun ConfigureUiState.resolvedEndpoint(): String {
    return LlmConfigSanitizer.sanitizeEndpoint(endpointInput).ifBlank { providerSpec.officialEndpoint }
}

private fun ConfigureUiState.toSettingsSnapshot(): ConfigureSnapshot {
    val headersResult = HeadersJsonCodec.parse(headersInput, validateHttpChars = true)
    return ConfigureSnapshot(
        configName = configNameInput.trim(),
        providerId = providerSpec.id,
        endpoint = resolvedEndpoint(),
        model = modelInput.trim(),
        apiKey = LlmConfigSanitizer.sanitizeApiKey(apiKeyInput),
        protocolWireId = protocolWireId,
        thinkingLevelWire = thinkingLevelWire,
        supportsImages = supportsImages,
        prompt = promptInput.trim(),
        proxy = proxyInput.trim(),
        maxTokens = maxTokensInput.trim(),
        contextWindow = contextWindowInput.trim(),
        headers = (headersResult as? HeadersParseResult.Success)?.headers,
        headersInputFallback = if (headersResult is HeadersParseResult.Success) "" else headersInput,
        availableModels = availableModels,
    )
}

private enum class ConfigureFieldTarget {
    Endpoint,
    Model,
    ApiKey,
    Proxy,
    MaxTokens,
    ContextWindow,
}

private fun ConfigureUiState.firstInvalidField(): ConfigureFieldTarget? {
    return when {
        !usesChatGpt && apiKeyInput.trim().isBlank() -> ConfigureFieldTarget.ApiKey
        modelInput.trim().isBlank() -> ConfigureFieldTarget.Model
        endpointOverrideEnabled && endpointInput.trim().isBlank() -> ConfigureFieldTarget.Endpoint
        isValidProxy(proxyInput).not() -> ConfigureFieldTarget.Proxy
        isValidMaxTokens(maxTokensInput).not() -> ConfigureFieldTarget.MaxTokens
        isValidContextWindow(contextWindowInput).not() -> ConfigureFieldTarget.ContextWindow
        else -> null
    }
}

private fun isValidContextWindow(value: String): Boolean {
    val trimmedValue = value.trim()
    if (trimmedValue.isBlank()) {
        return true
    }
    val parsed = TokenCountText.parse(trimmedValue) ?: return false
    return parsed >= MIN_CONTEXT_WINDOW
}

private const val MIN_CONTEXT_WINDOW = 1_000L

private fun isValidMaxTokens(value: String): Boolean {
    val trimmedValue = value.trim()
    if (trimmedValue.isBlank()) {
        return true
    }
    val parsed = TokenCountText.parse(trimmedValue) ?: return false
    return parsed >= MIN_MAX_TOKENS && parsed <= Int.MAX_VALUE
}

private const val MIN_MAX_TOKENS = 256

private fun isValidProxy(value: String): Boolean {
    val trimmedValue = value.trim()
    if (trimmedValue.isBlank()) {
        return true
    }
    return runCatching {
        val uri = URI(trimmedValue)
        !uri.scheme.isNullOrBlank() && !uri.host.isNullOrBlank()
    }.getOrDefault(false)
}
