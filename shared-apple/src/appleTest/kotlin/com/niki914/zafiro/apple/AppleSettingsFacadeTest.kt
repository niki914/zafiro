// WHY: 保护：AppleFileSystem 真实落盘多 Provider 配置、损坏 JSON 自动回退 .good 快照与 activeId 切换分支
package com.niki914.zafiro.apple

import com.niki914.store.ConfigStore
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.store.platformFileSystem
import com.niki914.zafiro.repo.LocalSettingsDefaults
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.settings.model.RuntimeEnvContextConfig
import com.niki914.zafiro.settings.model.RuntimeMaskingRule
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@OptIn(ExperimentalForeignApi::class)
class AppleSettingsFacadeTest {

    private lateinit var tempDir: String

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-settings-${NSUUID().UUIDString}"
        NSFileManager.defaultManager.createDirectoryAtPath(tempDir, true, null, null)
    }

    @AfterTest
    fun tearDown() {
        NSFileManager.defaultManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun persistsMultiProviderConfigsAcrossColdRestart() = runTest {
        val writer = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        writer.upsertLlmConfig(
            sampleConfig(id = "openai-main", provider = "openai", model = "gpt-5", apiKey = "sk-openai"),
            activate = true,
        )
        writer.upsertLlmConfig(
            sampleConfig(id = "claude-alt", provider = "anthropic", model = "claude-sonnet-4", apiKey = "sk-ant"),
            activate = false,
        )

        val reader = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        val reloaded = reader.loadLlmConfigs()
        assertEquals("openai-main", reloaded.activeId)
        assertEquals(listOf("openai-main", "claude-alt"), reloaded.configs.map { it.id })
        assertEquals("sk-ant", reloaded.configs.last().apiKey)
    }

    @Test
    fun recoversFromCorruptedJsonUsingGoodSnapshotOnRealDisk() = runTest {
        val facade = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        facade.upsertLlmConfig(
            sampleConfig(id = "openai-main", provider = "openai", model = "gpt-5", apiKey = "sk-good"),
            activate = true,
        )

        val relPath = StoreDescriptorRegistry.require(StoreDescriptorRegistry.LLM_CONFIGS_ID).relativePath
        overwriteRawFile("$tempDir/$relPath", "{broken-json")

        val recovered = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir))).loadLlmConfigs()
        assertEquals("openai-main", recovered.activeId)
        assertEquals("sk-good", recovered.activeConfig()?.apiKey)
    }

    @Test
    fun deleteActiveConfigFallsBackToFirstRemaining() = runTest {
        val facade = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        facade.upsertLlmConfig(sampleConfig(id = "first", provider = "openai", model = "m1", apiKey = "k1"), activate = true)
        facade.upsertLlmConfig(sampleConfig(id = "second", provider = "anthropic", model = "m2", apiKey = "k2"))

        val afterFirstDelete = facade.deleteLlmConfig("first")
        assertEquals("second", afterFirstDelete.activeId)

        val afterSecondDelete = facade.deleteLlmConfig("second")
        assertNull(afterSecondDelete.activeId)
        assertEquals(emptyList(), afterSecondDelete.configs)
    }

    @Test
    fun setActiveRejectsUnknownConfigId() = runTest {
        val facade = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        facade.upsertLlmConfig(sampleConfig(id = "first", provider = "openai", model = "m1", apiKey = "k1"))

        assertFailsWith<IllegalArgumentException> {
            facade.setActiveLlmConfig("non-existent")
        }
    }

    @Test
    fun updateConfigModelAndThinkingLevelPersistAndIgnoreUnknownTarget() = runTest {
        val facade = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        facade.upsertLlmConfig(sampleConfig(id = "first", provider = "openai", model = "gpt-5", apiKey = "k1"), activate = true)

        facade.updateConfigModel(configId = "missing", modelId = "gpt-5-mini", nowMs = 10L)
        facade.updateConfigModel(configId = "first", modelId = "  ", nowMs = 10L)
        val afterModel = facade.updateConfigModel(configId = "first", modelId = "gpt-5.4", nowMs = 100L)
        val afterThinking = facade.updateThinkingLevel(configId = "first", wireValue = "high", nowMs = 200L)

        assertEquals("gpt-5.4", afterModel.activeConfig()?.model)
        assertEquals("high", afterThinking.activeConfig()?.thinkingLevel)
        val reloaded = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir))).loadLlmConfigs()
        assertEquals("gpt-5.4", reloaded.activeConfig()?.model)
        assertEquals("high", reloaded.activeConfig()?.thinkingLevel)
    }

    @Test
    fun setConversationPinnedDeduplicatesAndRemovesOnUnpin() = runTest {
        val facade = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        facade.setConversationPinned(conversationId = "conv-1", pinned = true, nowMs = 100L)
        facade.setConversationPinned(conversationId = "conv-2", pinned = true, nowMs = 200L)
        val repinned = facade.setConversationPinned(conversationId = "conv-1", pinned = true, nowMs = 300L)

        assertEquals(listOf("conv-2", "conv-1"), repinned.pinnedConversations.map { it.id })
        assertEquals(300L, repinned.pinnedConversations.last().pinnedAt)

        val unpinned = facade.setConversationPinned(conversationId = "conv-1", pinned = false)
        assertEquals(listOf("conv-2"), unpinned.pinnedConversations.map { it.id })
    }

    @Test
    fun appearanceUpdatesSanitizeInvalidValuesAndPreserveSiblings() = runTest {
        val facade = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        facade.updateDraftText("keep-me")

        facade.updateModelChooserStyle("invalid-style")
        facade.updateThemeMode("sepia")
        facade.updateMarkdownScale(Float.NaN)
        val sanitized = facade.loadAppState()
        assertEquals("detailed", sanitized.modelChooserStyle)
        assertEquals("light", sanitized.themeMode)
        assertEquals(1.0f, sanitized.markdownScale)

        facade.updateModelChooserStyle("compact")
        facade.updateThemeMode("DARK")
        val updated = facade.updateMarkdownScale(2.5f)
        assertEquals("compact", updated.modelChooserStyle)
        assertEquals("dark", updated.themeMode)
        assertEquals(1.4f, updated.markdownScale)
        assertEquals("keep-me", updated.draftText)
    }

    @Test
    fun runtimeControlClampsBoundsAndPreservesGeneralPreferences() = runTest {
        val facade = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        facade.updateGeneralPreferences(
            loadLastConversationOnStartup = false,
            alwaysShowMessageActions = false,
            alwaysShowDetailedToolOutput = true,
        )

        val updated = facade.updateRuntimeControl(
            idleTimeoutSeconds = 999L,
            retryMaxAttempts = -2,
            repetitionSensitivity = "unknown",
            compactionThresholdPercent = 10,
            keepScreenOn = false,
        )

        assertEquals(120L, updated.llmIdleTimeoutSeconds)
        assertEquals(0, updated.llmRetryMaxAttempts)
        assertEquals("loose", updated.repetitionSensitivity)
        assertEquals(30, updated.contextCompactionThresholdPercent)
        assertEquals(false, updated.keepScreenOn)
        assertEquals(false, updated.loadLastConversationOnStartup)
        assertEquals(true, updated.alwaysShowDetailedToolOutput)
    }

    @Test
    fun saveMemoriesTrimsDropsBlankAndRoundTripsAcrossReload() = runTest {
        val writer = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        val saved = writer.saveMemories(listOf("  prefers Swift  ", "", "   ", "uses dark mode"), nowMs = 500L)
        assertEquals(listOf("prefers Swift", "uses dark mode"), saved)

        val reloaded = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir))).loadMemories()
        assertEquals(listOf("prefers Swift", "uses dark mode"), reloaded)
    }

    @Test
    fun saveEnvContextPreservesLlmConfigsActiveIdAndPrompt() = runTest {
        val facade = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        val seeded = facade.upsertLlmConfig(
            sampleConfig(id = "primary", provider = "openai", model = "gpt-5", apiKey = "sk-1"),
            activate = true,
        )
        facade.saveLlmConfigs(seeded.copy(prompt = "system-prompt"))

        val nextEnv = RuntimeEnvContextConfig(
            enabled = true,
            keys = setOf(RuntimeEnvContextConfig.KEY_DATE, RuntimeEnvContextConfig.KEY_DEVICE),
            variables = mapOf("city" to "Shanghai"),
        )
        val updated = facade.saveEnvContext(nextEnv)
        assertEquals("primary", updated.activeId)
        assertEquals("system-prompt", updated.prompt)
        assertEquals(listOf("primary"), updated.configs.map { it.id })
        assertEquals(nextEnv, updated.envContext)
    }

    @Test
    fun freshStoreAndRuntimeGatewayReturnDefaultMaskingRule() = runTest {
        val store = ConfigStore(platformFileSystem(tempDir))
        val facade = AppleSettingsFacade(store)
        val gateway = AppleRuntimeSettingsGateway(store, facade)

        assertEquals(LocalSettingsDefaults.defaultMaskingRules, facade.loadMaskingRules())
        assertEquals(LocalSettingsDefaults.defaultMaskingRules, gateway.listMaskingRules())
    }

    @Test
    fun savingEmptyMaskingRulesPersistsExplicitEmptyAcrossReload() = runTest {
        val writer = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        assertEquals(emptyList(), writer.saveMaskingRules(emptyList()))

        val reloadedStore = ConfigStore(platformFileSystem(tempDir))
        val reloadedFacade = AppleSettingsFacade(reloadedStore)
        val reloadedGateway = AppleRuntimeSettingsGateway(reloadedStore, reloadedFacade)

        assertEquals(emptyList(), reloadedFacade.loadMaskingRules())
        assertEquals(emptyList(), reloadedGateway.listMaskingRules())
    }

    @Test
    fun saveMaskingRulesPersistsAndRoundTripsAcrossReload() = runTest {
        val writer = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir)))
        val rules = listOf(
            RuntimeMaskingRule(
                id = "r1",
                name = "API Keys",
                enabled = true,
                kind = "API_KEY",
                patterns = listOf("sk-[a-zA-Z0-9]+"),
            ),
            RuntimeMaskingRule(
                id = "r2",
                name = "Disabled Rule",
                enabled = false,
                kind = "TOKEN",
                patterns = listOf("tok_[0-9]+"),
            ),
        )
        writer.saveMaskingRules(rules)

        val reloaded = AppleSettingsFacade(ConfigStore(platformFileSystem(tempDir))).loadMaskingRules()
        assertEquals(rules, reloaded)
    }

    private fun sampleConfig(
        id: String,
        provider: String,
        model: String,
        apiKey: String,
    ): SavedLlmConfig {
        return SavedLlmConfig(
            id = id,
            name = id,
            provider = provider,
            endpoint = "https://api.example.com/v1",
            apiKey = apiKey,
            model = model,
            protocol = provider,
            proxy = "",
        )
    }

    private fun overwriteRawFile(path: String, text: String) {
        val fp = fopen(path, "w") ?: error("Unable to open $path")
        try {
            memScoped {
                val size = text.encodeToByteArray().size.toULong()
                fwrite(text.cstr, 1uL, size, fp)
            }
        } finally {
            fclose(fp)
        }
    }
}
