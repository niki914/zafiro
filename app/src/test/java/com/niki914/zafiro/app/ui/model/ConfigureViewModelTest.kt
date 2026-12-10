package com.niki914.zafiro.app.ui.model

import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.util.SilentLoggerRule
import com.niki914.zafiro.repo.CloudModelFacts
import com.niki914.zafiro.repo.LlmConfigsDocument
import com.niki914.zafiro.repo.ModelCatalog
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.settings.model.LlmProtocol
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConfigureViewModelTest {

    @get:Rule
    val silentLoggerRule = SilentLoggerRule()

    @get:Rule
    val mainDispatcherRule =
        MainDispatcherRule()

    private class RecordingDeps {
        var document = LlmConfigsDocument()
        val upserted = mutableListOf<SavedLlmConfig>()
        val fetchedHeaders = mutableListOf<Map<String, String>>()
        val deletedIds = mutableListOf<String>()
        val activatedIds = mutableListOf<String>()
        var catalogResult: ModelCatalog = ModelCatalog(emptyList())
        var catalogError: Throwable? = null
        val savedFacts = mutableListOf<Pair<String, Map<String, CloudModelFacts>>>()

        fun toDependencies(): ConfigureViewModelDependencies =
            ConfigureViewModelDependencies(
                loadDocument = { document },
                upsertConfig = { config ->
                    upserted += config
                    document = document.copy(
                        configs = document.configs.filterNot { it.id == config.id } + config,
                        activeId = when {
                            document.configs.none { it.id == config.id } -> config.id
                            document.configs.none { it.id == document.activeId } -> config.id
                            else -> document.activeId
                        },
                    )
                    null
                },
                deleteConfig = { id ->
                    deletedIds += id
                    val remaining = document.configs.filterNot { it.id == id }
                    document = document.copy(
                        configs = remaining,
                        activeId = when {
                            remaining.isEmpty() -> null
                            document.activeId == id -> remaining.first().id
                            else -> document.activeId
                        },
                    )
                },
                setActiveConfig = { id ->
                    activatedIds += id
                    document = document.copy(activeId = id)
                },
                fetchModelCatalog = { _, _, _, headers ->
                    fetchedHeaders += headers
                    catalogError?.let { throw it }
                    catalogResult
                },
                saveModelFacts = { endpoint, factsByModel ->
                    savedFacts += endpoint to factsByModel
                },
            )
    }

    private fun savedLlmConfig(
        id: String,
        model: String = "test-model",
    ): SavedLlmConfig = SavedLlmConfig(
        id = id,
        name = id,
        provider = "deepseek",
        endpoint = "https://api.deepseek.com/responses",
        apiKey = "secret",
        model = model,
        protocol = LlmProtocol.OpenAiResponses.wireId,
        proxy = "",
    )

    @Test
    fun initializeSettingsEdit_loadsActiveConfig() = runTest {
        val deps = RecordingDeps()
        deps.document = LlmConfigsDocument(
            activeId = "cfg-a",
            prompt = "global",
            configs = listOf(savedLlmConfig("cfg-a", model = "deepseek-v4-pro")),
        )
        val viewModel = ConfigureViewModel(deps.toDependencies())

        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsEdit))
        advanceUntilIdle()

        val state = viewModel.uiStateFlow.value
        assertEquals(ConfigureScene.SettingsEdit, state.scene)
        assertEquals("cfg-a", state.editingConfigId)
        assertEquals("deepseek-v4-pro", state.modelInput)
        assertEquals(LlmProtocol.OpenAiResponses.wireId, state.protocolWireId)
        assertTrue(state.savedConfigs.first().isActive)
    }

    @Test
    fun initializeSettingsEdit_withoutExistingConfig_fallsBackToNewDraft() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())

        viewModel.sendIntent(
            ConfigureIntent.Initialize(
                ConfigureScene.SettingsEdit,
                configId = "ghost"
            )
        )
        advanceUntilIdle()

        assertNull(viewModel.uiStateFlow.value.editingConfigId)
        assertEquals(ConfigureScene.SettingsNew, viewModel.uiStateFlow.value.scene)
    }

    @Test
    fun initializeVolcengineCodingPlan_prefillsStableModelAlias() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())

        viewModel.sendIntent(
            ConfigureIntent.Initialize(
                ConfigureScene.SettingsNew,
                providerId = "volcengine",
            )
        )
        advanceUntilIdle()

        val state = viewModel.uiStateFlow.value
        assertEquals("火山引擎", state.configNameInput)
        assertEquals("ark-code-latest", state.modelInput)
        assertEquals(
            "https://ark.cn-beijing.volces.com/api/coding/v3/responses",
            state.endpointInput,
        )
        assertEquals(LlmProtocol.OpenAiResponses.wireId, state.protocolWireId)
    }

    @Test
    fun volcengineCodingPlan_savesReloadsAndAllowsCustomModel() = runTest {
        val deps = RecordingDeps()
        val createViewModel = ConfigureViewModel(deps.toDependencies())
        createViewModel.sendIntent(
            ConfigureIntent.Initialize(
                ConfigureScene.SettingsNew,
                providerId = "volcengine",
            )
        )
        createViewModel.sendIntent(ConfigureIntent.UpdateApiKey("test-key"))
        createViewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        val saved = deps.upserted.single()
        assertEquals("volcengine", saved.provider)
        assertEquals("ark-code-latest", saved.model)

        val reloadViewModel = ConfigureViewModel(deps.toDependencies())
        reloadViewModel.sendIntent(
            ConfigureIntent.Initialize(
                ConfigureScene.SettingsEdit,
                configId = saved.id,
            )
        )
        advanceUntilIdle()
        assertEquals("ark-code-latest", reloadViewModel.uiStateFlow.value.modelInput)

        reloadViewModel.sendIntent(ConfigureIntent.UpdateModel("custom-coding-model"))
        reloadViewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()
        assertEquals("custom-coding-model", deps.upserted.last().model)
    }

    @Test
    fun saveOnNewConfig_activatesIt() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsNew))
        advanceUntilIdle()
        val effectDeferred = async { viewModel.uiEffect.first() }

        viewModel.sendIntent(ConfigureIntent.UpdateName("主力"))
        viewModel.sendIntent(ConfigureIntent.UpdateModel("gpt-5"))
        viewModel.sendIntent(ConfigureIntent.UpdateApiKey("sk"))
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        assertEquals(1, deps.upserted.size)
        assertTrue(deps.upserted.first().id.isNotBlank())
        assertTrue(deps.activatedIds.isEmpty())
        assertEquals(deps.upserted.first().id, viewModel.uiStateFlow.value.activeConfigId)
        assertEquals(ConfigureEffect.SettingsSaveSucceeded, effectDeferred.await())
    }

    @Test
    fun saveEditedNonActiveConfig_doesNotChangeActiveBelonging() = runTest {
        val deps = RecordingDeps()
        deps.document = LlmConfigsDocument(
            activeId = "cfg-a",
            configs = listOf(
                savedLlmConfig("cfg-a"),
                savedLlmConfig("cfg-b"),
            ),
        )
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(
            ConfigureIntent.Initialize(
                ConfigureScene.SettingsEdit,
                configId = "cfg-b"
            )
        )
        advanceUntilIdle()

        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        // WHY: edit save only upserts; activeId ownership resolution belongs to the repo layer.
        assertEquals(1, deps.upserted.size)
        assertTrue(deps.activatedIds.isEmpty())
    }

    @Test
    fun save_withBlankModel_sendsFocusEffectWithoutWriting() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsNew))
        advanceUntilIdle()
        val effectDeferred = async { viewModel.uiEffect.first() }

        viewModel.sendIntent(ConfigureIntent.UpdateApiKey("sk"))
        viewModel.sendIntent(ConfigureIntent.UpdateModel(""))
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        assertTrue(deps.upserted.isEmpty())
        assertEquals(ConfigureEffect.FocusModel, effectDeferred.await())
    }


    @Test
    fun initializeOnboarding_leavesTokenFieldsEmptyForCloudResolution() = runTest {
        // WHY: leaving token fields blank lets cloud/default limits apply instead of pinning a preset.
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.Onboarding))
        advanceUntilIdle()

        val state = viewModel.uiStateFlow.value
        assertEquals("", state.maxTokensInput)
        assertEquals("", state.contextWindowInput)
    }

    @Test
    fun save_looseTokenInputs_persistAsRawText() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.Onboarding))
        advanceUntilIdle()
        viewModel.sendIntent(ConfigureIntent.UpdateApiKey("sk-1"))
        viewModel.sendIntent(ConfigureIntent.UpdateModel("m-1"))
        viewModel.sendIntent(ConfigureIntent.UpdateMaxTokens("1M"))
        viewModel.sendIntent(ConfigureIntent.UpdateContextWindow("200k"))

        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        val saved = deps.upserted.single()
        assertEquals("1M", saved.maxTokensText)
        assertEquals("200k", saved.contextWindowText)
    }

    @Test
    fun save_invalidLooseTokenInputs_rejectsWithoutWriting() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.Onboarding))
        advanceUntilIdle()
        viewModel.sendIntent(ConfigureIntent.UpdateApiKey("sk-1"))
        viewModel.sendIntent(ConfigureIntent.UpdateModel("m-1"))
        viewModel.sendIntent(ConfigureIntent.UpdateMaxTokens("1.5k"))

        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        assertTrue(deps.upserted.isEmpty())
        assertEquals(
            R.string.ui_settings_configure_error_max_tokens_invalid,
            viewModel.uiStateFlow.value.maxTokensErrorResId,
        )
    }

    @Test
    fun save_withBlankApiKey_sendsFocusEffectWithoutWriting() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsNew))
        advanceUntilIdle()
        val effectDeferred = async { viewModel.uiEffect.first() }

        viewModel.sendIntent(ConfigureIntent.UpdateApiKey(""))
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        assertTrue(deps.upserted.isEmpty())
        assertEquals(ConfigureEffect.FocusApiKey, effectDeferred.await())
    }


    @Test
    fun initializeSettingsEdit_withoutChanges_isNotDirty() = runTest {
        val deps = RecordingDeps()
        deps.document = LlmConfigsDocument(
            activeId = "cfg-a",
            prompt = "global",
            configs = listOf(savedLlmConfig("cfg-a")),
        )
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsEdit))
        advanceUntilIdle()

        assertFalse(viewModel.uiStateFlow.value.hasUnsavedChanges)
    }

    @Test
    fun editingField_marksDirtyAndRevertingClearsIt() = runTest {
        val deps = RecordingDeps()
        deps.document = LlmConfigsDocument(
            activeId = "cfg-a",
            configs = listOf(savedLlmConfig("cfg-a")),
        )
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsEdit))
        advanceUntilIdle()

        viewModel.sendIntent(ConfigureIntent.UpdateModel("changed"))
        advanceUntilIdle()
        assertTrue(viewModel.uiStateFlow.value.hasUnsavedChanges)

        viewModel.sendIntent(ConfigureIntent.UpdateModel("test-model"))
        advanceUntilIdle()
        assertFalse(viewModel.uiStateFlow.value.hasUnsavedChanges)
    }

    @Test
    fun editingName_marksDirty() = runTest {
        val deps = RecordingDeps()
        deps.document = LlmConfigsDocument(
            activeId = "cfg-a",
            configs = listOf(savedLlmConfig("cfg-a")),
        )
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsEdit))
        advanceUntilIdle()

        viewModel.sendIntent(ConfigureIntent.UpdateName("new name"))
        advanceUntilIdle()
        assertTrue(viewModel.uiStateFlow.value.hasUnsavedChanges)
    }

    @Test
    fun editingPrompt_marksDirtyAndSavesWithConfig() = runTest {
        val deps = RecordingDeps()
        deps.document = LlmConfigsDocument(
            activeId = "cfg-a",
            configs = listOf(savedLlmConfig("cfg-a")),
        )
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsEdit))
        advanceUntilIdle()

        viewModel.sendIntent(ConfigureIntent.UpdatePrompt("my custom prompt"))
        advanceUntilIdle()
        assertTrue(viewModel.uiStateFlow.value.hasUnsavedChanges)

        viewModel.sendIntent(ConfigureIntent.UpdatePrompt(""))
        advanceUntilIdle()
        assertFalse(viewModel.uiStateFlow.value.hasUnsavedChanges)

        viewModel.sendIntent(ConfigureIntent.UpdatePrompt("final custom prompt"))
        advanceUntilIdle()
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        assertEquals("final custom prompt", deps.upserted.first().prompt)
    }


    @Test
    fun revisions_updatesSavedConfigsAndActiveConfigId() = runTest {
        val revisionFlow = MutableSharedFlow<Long>()
        val deps = RecordingDeps()
        deps.document = LlmConfigsDocument(
            activeId = "cfg-a",
            configs = listOf(savedLlmConfig("cfg-a")),
        )
        val baseDeps = deps.toDependencies()
        val depsWithRevisions = baseDeps.copy(revisions = revisionFlow)
        val viewModel = ConfigureViewModel(depsWithRevisions)
        viewModel.sendIntent(
            ConfigureIntent.Initialize(
                ConfigureScene.SettingsEdit,
                configId = "cfg-a"
            )
        )
        advanceUntilIdle()

        assertEquals(1, viewModel.uiStateFlow.value.savedConfigs.size)

        deps.document = LlmConfigsDocument(
            activeId = "cfg-b",
            configs = listOf(savedLlmConfig("cfg-a"), savedLlmConfig("cfg-b")),
        )
        revisionFlow.emit(1L)
        advanceUntilIdle()

        assertEquals(2, viewModel.uiStateFlow.value.savedConfigs.size)
        assertEquals("cfg-b", viewModel.uiStateFlow.value.activeConfigId)
    }

    @Test
    fun reenteringPage_keepsOnboardingDraftAndStillSaves() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(
            ConfigureIntent.Initialize(
                ConfigureScene.Onboarding,
                providerId = "volcengine",
            )
        )
        advanceUntilIdle()
        viewModel.sendIntent(ConfigureIntent.UpdateApiKey("sk-onboarding"))
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()
        val savedId = deps.upserted.single().id

        // WHY: re-entering the page re-dispatches Initialize with the same params, so draft and saved config ID must survive.
        viewModel.sendIntent(
            ConfigureIntent.Initialize(
                ConfigureScene.Onboarding,
                providerId = "volcengine",
            )
        )
        advanceUntilIdle()
        val effectDeferred = async { viewModel.uiEffect.first() }
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        assertEquals("sk-onboarding", viewModel.uiStateFlow.value.apiKeyInput)
        assertEquals(savedId, viewModel.uiStateFlow.value.editingConfigId)
        assertEquals(ConfigureEffect.OnboardingSaveSucceeded, effectDeferred.await())
    }

    @Test
    fun invalidHeadersInputBlocksSaveAndEmitsFocusHeaders() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsNew, providerId = "volcengine"))
        advanceUntilIdle()
        viewModel.sendIntent(ConfigureIntent.UpdateApiKey("sk-valid"))
        viewModel.sendIntent(ConfigureIntent.UpdateHeaders("""{"Bad Header": "v"}"""))

        val effectDeferred = async { viewModel.uiEffect.first() }
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        assertTrue(deps.upserted.isEmpty())
        assertEquals(
            com.niki914.zafiro.app.R.string.ui_settings_configure_error_headers_invalid_chars,
            viewModel.uiStateFlow.value.headersErrorResId,
        )
        assertEquals(ConfigureEffect.FocusHeaders, effectDeferred.await())
    }

    @Test
    fun validHeadersSaveNormalizedAndForwardToModelCatalog() = runTest {
        val deps = RecordingDeps()
        val viewModel = ConfigureViewModel(deps.toDependencies())
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsNew, providerId = "volcengine"))
        advanceUntilIdle()
        viewModel.sendIntent(ConfigureIntent.SetEndpointOverride(true))
        viewModel.sendIntent(ConfigureIntent.UpdateApiKey("  sk-1\n "))
        viewModel.sendIntent(ConfigureIntent.UpdateEndpoint("https://ark.cn-beijing.volces.com/api/coding/v3/responses/\n"))
        viewModel.sendIntent(ConfigureIntent.UpdateHeaders("""{"x-opencode-session": "sess-9"}"""))
        viewModel.sendIntent(ConfigureIntent.RefreshModelCatalog)
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()

        val saved = deps.upserted.single()
        assertEquals("sk-1", saved.apiKey)
        assertEquals("https://ark.cn-beijing.volces.com/api/coding/v3/responses", saved.endpoint)
        assertEquals(mapOf("x-opencode-session" to "sess-9"), saved.headers)
        assertEquals(mapOf("x-opencode-session" to "sess-9"), deps.fetchedHeaders.last())
    }
}
