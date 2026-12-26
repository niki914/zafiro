// WHY: 保护：未授权的 ChatGPT 草稿不得用 API Key 绕过授权或发起模型目录请求。
package com.niki914.zafiro.app.ui.model

import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.util.SilentLoggerRule
import com.niki914.zafiro.repo.LlmConfigsDocument
import com.niki914.zafiro.repo.ModelCatalog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatGptConfigureTest {
    @get:Rule
    val silentLogger = SilentLoggerRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun unsignedChatGptDraftCannotSaveOrUseApiKeyCatalog() = runTest {
        var fetches = 0
        var saves = 0
        val viewModel = ConfigureViewModel(
            ConfigureViewModelDependencies(
                loadDocument = { LlmConfigsDocument() },
                upsertConfig = { saves++; null },
                deleteConfig = {},
                setActiveConfig = {},
                fetchModelCatalog = { _, _, _, _ -> fetches++; ModelCatalog(emptyList()) },
                saveModelFacts = { _, _ -> },
            )
        )
        viewModel.sendIntent(ConfigureIntent.Initialize(ConfigureScene.SettingsNew, providerId = "chatgpt"))
        viewModel.sendIntent(ConfigureIntent.UpdateModel("model"))
        viewModel.sendIntent(ConfigureIntent.UpdateApiKey("fixture"))
        viewModel.sendIntent(ConfigureIntent.RefreshModelCatalog)
        viewModel.sendIntent(ConfigureIntent.Save)
        advanceUntilIdle()
        assertEquals(0, fetches)
        assertEquals(0, saves)
        assertEquals(R.string.chatgpt_sign_in, viewModel.uiStateFlow.value.apiKeyErrorResId)
    }
}
