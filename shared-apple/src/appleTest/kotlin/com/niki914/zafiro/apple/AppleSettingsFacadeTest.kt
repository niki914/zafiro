// WHY: 保护：AppleFileSystem 真实落盘多 Provider 配置、损坏 JSON 自动回退 .good 快照与 activeId 切换分支
package com.niki914.zafiro.apple

import com.niki914.store.ConfigStore
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.store.platformFileSystem
import com.niki914.zafiro.repo.LocalSettingsDefaults
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.repo.ToolSettingsCodec
import com.niki914.zafiro.settings.model.RuntimeEnvContextConfig
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeExecutionRuleEnabledMode
import com.niki914.zafiro.settings.model.RuntimeMaskingRule
import com.niki914.zafiro.settings.model.RuntimeMcpServer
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

    private fun newFacade(
        store: ConfigStore = ConfigStore(platformFileSystem(tempDir)),
    ): AppleSettingsFacade = AppleSettingsFacade(
        configStore = store,
        skillRepository = AppleSkillRepository("$tempDir/skills"),
        builtinTools = ZafiroAppleRuntime.appleBuiltinTools(),
    )

    @Test
    fun persistsMultiProviderConfigsAcrossColdRestart() = runTest {
        val writer = newFacade()
        writer.upsertLlmConfig(
            sampleConfig(id = "openai-main", provider = "openai", model = "gpt-5", apiKey = "sk-openai"),
            activate = true,
        )
        writer.upsertLlmConfig(
            sampleConfig(id = "claude-alt", provider = "anthropic", model = "claude-sonnet-4", apiKey = "sk-ant"),
            activate = false,
        )

        val reader = newFacade()
        val reloaded = reader.loadLlmConfigs()
        assertEquals("openai-main", reloaded.activeId)
        assertEquals(listOf("openai-main", "claude-alt"), reloaded.configs.map { it.id })
        assertEquals("sk-ant", reloaded.configs.last().apiKey)
    }

    @Test
    fun recoversFromCorruptedJsonUsingGoodSnapshotOnRealDisk() = runTest {
        val facade = newFacade()
        facade.upsertLlmConfig(
            sampleConfig(id = "openai-main", provider = "openai", model = "gpt-5", apiKey = "sk-good"),
            activate = true,
        )

        val relPath = StoreDescriptorRegistry.require(StoreDescriptorRegistry.LLM_CONFIGS_ID).relativePath
        overwriteRawFile("$tempDir/$relPath", "{broken-json")

        val recovered = newFacade().loadLlmConfigs()
        assertEquals("openai-main", recovered.activeId)
        assertEquals("sk-good", recovered.activeConfig()?.apiKey)
    }

    @Test
    fun deleteActiveConfigFallsBackToFirstRemaining() = runTest {
        val facade = newFacade()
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
        val facade = newFacade()
        facade.upsertLlmConfig(sampleConfig(id = "first", provider = "openai", model = "m1", apiKey = "k1"))

        assertFailsWith<IllegalArgumentException> {
            facade.setActiveLlmConfig("non-existent")
        }
    }

    @Test
    fun updateConfigModelAndThinkingLevelPersistAndIgnoreUnknownTarget() = runTest {
        val facade = newFacade()
        facade.upsertLlmConfig(sampleConfig(id = "first", provider = "openai", model = "gpt-5", apiKey = "k1"), activate = true)

        facade.updateConfigModel(configId = "missing", modelId = "gpt-5-mini", nowMs = 10L)
        facade.updateConfigModel(configId = "first", modelId = "  ", nowMs = 10L)
        val afterModel = facade.updateConfigModel(configId = "first", modelId = "gpt-5.4", nowMs = 100L)
        val afterThinking = facade.updateThinkingLevel(configId = "first", wireValue = "high", nowMs = 200L)

        assertEquals("gpt-5.4", afterModel.activeConfig()?.model)
        assertEquals("high", afterThinking.activeConfig()?.thinkingLevel)
        val reloaded = newFacade().loadLlmConfigs()
        assertEquals("gpt-5.4", reloaded.activeConfig()?.model)
        assertEquals("high", reloaded.activeConfig()?.thinkingLevel)
    }

    @Test
    fun setConversationPinnedDeduplicatesAndRemovesOnUnpin() = runTest {
        val facade = newFacade()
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
        val facade = newFacade()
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
        val facade = newFacade()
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
            stopRoundOnCommandDeny = true,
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
        val writer = newFacade()
        val saved = writer.saveMemories(listOf("  prefers Swift  ", "", "   ", "uses dark mode"), nowMs = 500L)
        assertEquals(listOf("prefers Swift", "uses dark mode"), saved)

        val reloaded = newFacade().loadMemories()
        assertEquals(listOf("prefers Swift", "uses dark mode"), reloaded)
    }

    @Test
    fun saveEnvContextPreservesLlmConfigsActiveIdAndPrompt() = runTest {
        val facade = newFacade()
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
        val facade = newFacade(store)
        val gateway = AppleRuntimeSettingsGateway(store, facade)

        assertEquals(LocalSettingsDefaults.defaultMaskingRules, facade.loadMaskingRules())
        assertEquals(LocalSettingsDefaults.defaultMaskingRules, gateway.listMaskingRules())
    }

    @Test
    fun savingEmptyMaskingRulesPersistsExplicitEmptyAcrossReload() = runTest {
        val writer = newFacade()
        assertEquals(emptyList(), writer.saveMaskingRules(emptyList()))

        val reloadedStore = ConfigStore(platformFileSystem(tempDir))
        val reloadedFacade = newFacade(reloadedStore)
        val reloadedGateway = AppleRuntimeSettingsGateway(reloadedStore, reloadedFacade)

        assertEquals(emptyList(), reloadedFacade.loadMaskingRules())
        assertEquals(emptyList(), reloadedGateway.listMaskingRules())
    }

    @Test
    fun saveMaskingRulesPersistsAndRoundTripsAcrossReload() = runTest {
        val writer = newFacade()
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

        val reloaded = newFacade().loadMaskingRules()
        assertEquals(rules, reloaded)
    }

    @Test
    fun builtinToolsDefaultSortedPruneStaleKeysAndRejectUnknown() = runTest {
        val store = ConfigStore(platformFileSystem(tempDir))
        store.writeJson(
            StoreDescriptorRegistry.TOOLS_BUILTIN_ID,
            ToolSettingsCodec.encodeBuiltinEnabled(mapOf("shell" to false, "memory" to true)),
        )
        val facade = newFacade(store)
        assertEquals(
            listOf("codemode", "load_skill", "memory", "view_image"),
            facade.loadBuiltinTools().map { it.name },
        )

        val updated = facade.setBuiltinToolEnabled("memory", false)
        assertEquals(false, updated.first { it.name == "memory" }.enabled)
        assertEquals(
            setOf("memory"),
            ToolSettingsCodec.parseBuiltinEnabled(
                store.readJson(StoreDescriptorRegistry.TOOLS_BUILTIN_ID)
            ).keys,
        )
        assertFailsWith<IllegalArgumentException> {
            facade.setBuiltinToolEnabled("shell", true)
        }
    }

    @Test
    fun upsertMcpServerValidatesBlankDuplicatesAndReplacesInPlace() = runTest {
        val facade = newFacade()
        assertFailsWith<IllegalArgumentException> {
            facade.upsertMcpServer(null, RuntimeMcpServer(name = "  ", url = "https://a.test"))
        }
        assertFailsWith<IllegalArgumentException> {
            facade.upsertMcpServer(null, RuntimeMcpServer(name = "alpha", url = "  "))
        }

        facade.upsertMcpServer(
            null,
            RuntimeMcpServer(name = "  alpha ", url = " https://a.test/mcp ", headers = mapOf("X-Key" to "1", "" to "drop")),
        )
        facade.upsertMcpServer(null, RuntimeMcpServer(name = "beta", url = "https://b.test/mcp"))
        assertFailsWith<IllegalArgumentException> {
            facade.upsertMcpServer(null, RuntimeMcpServer(name = "alpha", url = "https://dup.test"))
        }
        assertFailsWith<IllegalArgumentException> {
            facade.upsertMcpServer("alpha", RuntimeMcpServer(name = "beta", url = "https://dup.test"))
        }

        val renamed = facade.upsertMcpServer(
            "alpha",
            RuntimeMcpServer(name = "alpha-2", url = "https://a2.test/mcp", enabled = false),
        )
        assertEquals(listOf("alpha-2", "beta"), renamed.map { it.name })
        assertEquals(false, renamed.first().enabled)
    }

    @Test
    fun mcpToggleAndDeletePersistAcrossReload() = runTest {
        val writer = newFacade()
        writer.saveMcpServers(
            listOf(
                RuntimeMcpServer(name = "one", url = "https://1.test/mcp", enabled = true),
                RuntimeMcpServer(name = "two", url = "https://2.test/mcp", enabled = true),
            )
        )
        writer.setMcpServerEnabled("one", false)
        writer.deleteMcpServer("two")

        val reloaded = newFacade().loadMcpServers()
        assertEquals(1, reloaded.size)
        assertEquals("one", reloaded.first().name)
        assertEquals(false, reloaded.first().enabled)
    }

    @Test
    fun freshStoreAndRuntimeGatewayReturnDefaultAppleExecutionRules() = runTest {
        val store = ConfigStore(platformFileSystem(tempDir))
        val facade = newFacade(store)
        val gateway = AppleRuntimeSettingsGateway(store, facade)

        assertEquals(LocalSettingsDefaults.defaultAppleExecutionRules, facade.loadExecutionRules())
        assertEquals(LocalSettingsDefaults.defaultAppleExecutionRules, gateway.listExecutionRules())
    }

    @Test
    fun savingEmptyExecutionRulesPersistsExplicitEmptyAcrossReload() = runTest {
        val writer = newFacade()
        assertEquals(emptyList(), writer.saveExecutionRules(emptyList()))

        val reloadedStore = ConfigStore(platformFileSystem(tempDir))
        val reloadedFacade = newFacade(reloadedStore)
        val reloadedGateway = AppleRuntimeSettingsGateway(reloadedStore, reloadedFacade)

        assertEquals(emptyList(), reloadedFacade.loadExecutionRules())
        assertEquals(emptyList(), reloadedGateway.listExecutionRules())
    }

    @Test
    fun saveExecutionRulesPersistsAndRoundTripsAcrossReload() = runTest {
        val writer = newFacade()
        val rules = listOf(
            RuntimeExecutionRule(
                id = "exec-1",
                name = "Block fetch",
                enabledMode = RuntimeExecutionRuleEnabledMode.ALWAYS,
                patterns = listOf("\\bfetch\\b"),
            ),
            RuntimeExecutionRule(
                id = "exec-2",
                name = "Confirm rm",
                enabledMode = RuntimeExecutionRuleEnabledMode.CONFIRM,
                patterns = listOf("\\bfs\\.rm\\b"),
            ),
        )
        writer.saveExecutionRules(rules)

        val reloaded = newFacade().loadExecutionRules()
        assertEquals(rules, reloaded)
    }

    @Test
    fun updateRuntimeControlPersistsStopRoundOnCommandDenyAndNotifiesCallback() = runTest {
        val observed = mutableListOf<Boolean>()
        val facade = AppleSettingsFacade(
            configStore = ConfigStore(platformFileSystem(tempDir)),
            skillRepository = AppleSkillRepository("$tempDir/skills"),
            builtinTools = ZafiroAppleRuntime.appleBuiltinTools(),
            onAppStateChanged = { observed.add(it.stopRoundOnCommandDeny) },
        )

        val disabled = facade.updateRuntimeControl(
            idleTimeoutSeconds = 60L,
            retryMaxAttempts = 3,
            repetitionSensitivity = "loose",
            compactionThresholdPercent = 70,
            keepScreenOn = true,
            stopRoundOnCommandDeny = false,
        )
        assertEquals(false, disabled.stopRoundOnCommandDeny)
        assertEquals(false, observed.last())
        assertEquals(false, newFacade().loadAppState().stopRoundOnCommandDeny)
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
