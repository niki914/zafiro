// WHY: 保护：AppleFileSystem 真实落盘多 Provider 配置、损坏 JSON 自动回退 .good 快照与 activeId 切换分支
package com.niki914.zafiro.apple

import com.niki914.store.ConfigStore
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.store.platformFileSystem
import com.niki914.zafiro.repo.SavedLlmConfig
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
