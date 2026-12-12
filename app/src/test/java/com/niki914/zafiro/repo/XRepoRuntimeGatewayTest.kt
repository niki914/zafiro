package com.niki914.zafiro.repo

import android.content.Context
import android.content.ContextWrapper
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.zafiro.api.AppPatchService
import com.niki914.zafiro.api.PatchBuildResult
import com.niki914.zafiro.api.PatchOpResult
import com.niki914.zafiro.api.PatchPaths
import com.niki914.zafiro.api.PatchSuiteSummary
import com.niki914.zafiro.api.PatchTarget
import com.niki914.zafiro.app.util.SilentLoggerRule
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.service.installService
import com.niki914.zafiro.settings.model.DEFAULT_CONTEXT_WINDOW_TOKENS
import com.niki914.zafiro.settings.model.DEFAULT_MAX_TOKENS
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class XRepoRuntimeGatewayTest {

    @get:Rule
    val silentLoggerRule = SilentLoggerRule()

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context: Context by lazy {
        val filesDir = temporaryFolder.newFolder()
        object : ContextWrapper(null) {
            override fun getFilesDir(): File = filesDir
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "com.niki914.zafiro"
        }
    }

    @After
    fun tearDown() {
        ServiceRegistry.clearForTest()
        XRepo.resetForTest()
    }

    @Test
    fun readLlmConfig_includesMemoriesFromMemoryStore() = runTest {
        val store = FakeDomainSettingsStore()
        XRepo.installStoreForTest(store)
        XRepo.init(context)

        XRepo.llmConfigs.upsert(
            SavedLlmConfig(
                id = "cfg-1",
                name = "OpenAI",
                provider = "openai",
                endpoint = "https://api.openai.com",
                apiKey = "secret",
                model = "gpt-4",
                protocol = "openai-chat-completions",
                proxy = "",
            )
        )
        XRepo.llmConfigs.savePrompt("Hello")

        XRepo.memory.replaceAll(listOf("Fact 1", "Fact 2"))

        val gateway = XRepoRuntimeGateway(XRepo)
        val config = gateway.readLlmConfig()

        assertEquals("openai", config.provider)
        assertEquals(listOf("Fact 1", "Fact 2"), config.memories)
    }

    @Test
    fun readLlmConfig_withConfigId_usesTargetOrFallsBackToActive() = runTest {
        val store = FakeDomainSettingsStore()
        XRepo.installStoreForTest(store)
        XRepo.init(context)

        XRepo.llmConfigs.upsert(
            SavedLlmConfig(
                id = "cfg-active",
                name = "ActiveModel",
                provider = "openai",
                endpoint = "https://api.openai.com",
                apiKey = "secret1",
                model = "gpt-active",
                protocol = "openai-chat-completions",
                proxy = "",
            )
        )
        XRepo.llmConfigs.upsert(
            SavedLlmConfig(
                id = "cfg-other",
                name = "OtherModel",
                provider = "anthropic",
                endpoint = "https://api.anthropic.com",
                apiKey = "secret2",
                model = "claude-other",
                protocol = "anthropic",
                proxy = "",
            )
        )
        XRepo.llmConfigs.setActive("cfg-active")

        val gateway = XRepoRuntimeGateway(XRepo)

        val targetConfig = gateway.readLlmConfig(configId = "cfg-other")
        assertEquals("claude-other", targetConfig.model)
        assertEquals("anthropic", targetConfig.provider)

        val fallbackConfig = gateway.readLlmConfig(configId = "cfg-deleted")
        assertEquals("gpt-active", fallbackConfig.model)
        assertEquals("openai", fallbackConfig.provider)

        val defaultConfig = gateway.readLlmConfig(configId = "")
        assertEquals("gpt-active", defaultConfig.model)
    }

    @Test
    fun readLlmConfig_resolvesPromptWithFallbackHierarchy() = runTest {
        val store = FakeDomainSettingsStore()
        XRepo.installStoreForTest(store)
        XRepo.init(context)

        XRepo.llmConfigs.savePrompt("Global System Prompt")
        XRepo.llmConfigs.upsert(
            SavedLlmConfig(
                id = "cfg-custom-prompt",
                name = "Custom",
                provider = "openai",
                endpoint = "https://api.openai.com",
                apiKey = "k1",
                model = "gpt-custom",
                protocol = "openai-chat-completions",
                prompt = "Independent Prompt",
                proxy = "",
            )
        )
        XRepo.llmConfigs.upsert(
            SavedLlmConfig(
                id = "cfg-empty-prompt",
                name = "Empty",
                provider = "openai",
                endpoint = "https://api.openai.com",
                apiKey = "k2",
                model = "gpt-empty",
                protocol = "openai-chat-completions",
                prompt = "",
                proxy = "",
            )
        )
        XRepo.llmConfigs.upsert(
            SavedLlmConfig(
                id = "cfg-whitespace-prompt",
                name = "Whitespace",
                provider = "openai",
                endpoint = "https://api.openai.com",
                apiKey = "k3",
                model = "gpt-whitespace",
                protocol = "openai-chat-completions",
                prompt = "   \n\t  ",
                proxy = "",
            )
        )

        val gateway = XRepoRuntimeGateway(XRepo)

        val customConfig = gateway.readLlmConfig(configId = "cfg-custom-prompt")
        assertEquals("Independent Prompt", customConfig.prompt)

        val emptyConfig = gateway.readLlmConfig(configId = "cfg-empty-prompt")
        assertEquals("Global System Prompt", emptyConfig.prompt)

        val whitespaceConfig = gateway.readLlmConfig(configId = "cfg-whitespace-prompt")
        assertEquals("Global System Prompt", whitespaceConfig.prompt)

        XRepo.llmConfigs.savePrompt("")
        val noGlobalConfig = gateway.readLlmConfig(configId = "cfg-empty-prompt")
        assertEquals("", noGlobalConfig.prompt)
    }

    @Test
    fun skillMethods_proxyEnabledListAndDetailFromXRepoSkills() = runTest {
        XRepo.installStoreForTest(FakeDomainSettingsStore())
        XRepo.init(context)
        writeSkill("skill-a", skillContent(name = "Skill A", description = "Enabled skill"))
        writeSkill("skill-b", skillContent(name = "Skill B", description = "Disabled skill"))
        XRepo.skills.setEnabled("skill-b", false)

        val gateway = XRepoRuntimeGateway(XRepo)
        val enabledSkills = gateway.listEnabledSkills()
        val loadedSkill = gateway.loadSkill("skill-a")

        assertEquals(listOf("skill-a"), enabledSkills.map { it.id })
        assertEquals("Skill A", enabledSkills.single().name)
        assertEquals("Enabled skill", loadedSkill?.description)
        assertEquals("skill-a", loadedSkill?.id)
        assertEquals(
            skillContent(name = "Skill A", description = "Enabled skill"),
            loadedSkill?.content
        )
        assertNull(gateway.loadSkill("missing"))
    }

    // WHY: 只有成功加载 app-patch 才该拉起 :compiler 预热——触发条件被改坏会让普通 Skill 无谓占用编译器进程，或让 app-patch 首建套件吃满冷启等待。
    @Test
    fun loadSkill_appPatchSkill_triggersCompilerWarmUpOtherSkillsDoNot() = runTest {
        XRepo.installStoreForTest(FakeDomainSettingsStore())
        XRepo.init(context)
        writeSkill("skill-a", skillContent(name = "Skill A", description = "Other skill"))
        writeSkill("app-patch", skillContent(name = "App Patch", description = "Patch skill"))
        var warmUpCount = 0
        installService<AppPatchService>(
            object : AppPatchService {
                override fun paths(): PatchPaths = PatchPaths("", "")
                override fun listSuites(): List<PatchSuiteSummary> = emptyList()
                override suspend fun createSuite(
                    name: String,
                    targets: List<PatchTarget>,
                    description: String,
                    enabled: Boolean,
                ): PatchOpResult = PatchOpResult.Failure("UNUSED", "unused")
                override suspend fun buildSuite(name: String, force: Boolean): PatchBuildResult =
                    PatchBuildResult.Failure("UNUSED", "unused")
                override suspend fun moveSuite(fromName: String, toName: String): PatchOpResult =
                    PatchOpResult.Failure("UNUSED", "unused")
                override suspend fun deleteSuite(name: String): PatchOpResult =
                    PatchOpResult.Failure("UNUSED", "unused")
                override suspend fun setEnabled(name: String, enabled: Boolean): PatchOpResult =
                    PatchOpResult.Failure("UNUSED", "unused")
                override fun setStage(name: String, stage: String): PatchOpResult =
                    PatchOpResult.Failure("UNUSED", "unused")
                override fun resetTrip(
                    name: String,
                    packageName: String?,
                    processName: String?,
                ): PatchOpResult = PatchOpResult.Failure("UNUSED", "unused")
                override fun warmUpCompiler() {
                    warmUpCount++
                }
            }
        )

        val gateway = XRepoRuntimeGateway(XRepo)

        gateway.loadSkill("skill-a")
        assertEquals(0, warmUpCount)

        gateway.loadSkill("app-patch")
        assertEquals(1, warmUpCount)
    }

    @Test
    fun readLlmConfig_resolvesTokenLimitsThroughFourLevelChain() = runTest {
        val store = FakeDomainSettingsStore()
        XRepo.installStoreForTest(store)
        XRepo.init(context)

        val gateway = XRepoRuntimeGateway(XRepo)

        suspend fun upsertActive(maxTokensText: String, contextWindowText: String) {
            XRepo.llmConfigs.upsert(
                SavedLlmConfig(
                    id = "cfg-1",
                    name = "DeepSeek",
                    provider = "deepseek",
                    endpoint = "https://api.deepseek.com/responses",
                    apiKey = "secret",
                    model = "deepseek-chat",
                    protocol = "openai-responses",
                    proxy = "",
                    maxTokensText = maxTokensText,
                    contextWindowText = contextWindowText,
                )
            )
        }

        upsertActive(maxTokensText = "32k", contextWindowText = "200k")
        store.readIds.clear()
        with(gateway.readLlmConfig()) {
            assertEquals(32_000, maxTokens)
            assertEquals(200_000L, contextWindowTokens)
        }
        assertFalse(
            "用户填满时不应读云端缓存",
            store.readIds.any {
                it == StoreDescriptorRegistry.LLM_MODEL_FACTS_ID ||
                        it == StoreDescriptorRegistry.OPENROUTER_CATALOG_ID
            }
        )

        XRepo.cloudFacts.saveProviderFacts(
            endpoint = "https://api.deepseek.com/responses",
            factsByModel = mapOf(
                "deepseek-chat" to CloudModelFacts(
                    windowTokens = 1_048_576L,
                    maxOutputTokens = 393_216L,
                )
            ),
        )
        XRepo.cloudFacts.saveOpenRouter(
            OpenRouterCatalogDocument(
                fetchedAtMillis = 1L,
                models = mapOf(
                    "deepseekdeepseekchat" to CloudModelFacts(
                        windowTokens = 128_000L,
                        maxOutputTokens = 8_192L,
                    )
                ),
            )
        )

        upsertActive(maxTokensText = "", contextWindowText = "")
        with(gateway.readLlmConfig()) {
            assertEquals(393_216, maxTokens)
            assertEquals(1_048_576L, contextWindowTokens)
        }

        upsertActiveOnOtherEndpoint(model = "deepseek-chat")
        with(gateway.readLlmConfig()) {
            assertEquals(8_192, maxTokens)
            assertEquals(128_000L, contextWindowTokens)
        }

        upsertActiveOnOtherEndpoint(model = "unknown-model")
        with(gateway.readLlmConfig()) {
            assertEquals(DEFAULT_MAX_TOKENS, maxTokens)
            assertEquals(DEFAULT_CONTEXT_WINDOW_TOKENS, contextWindowTokens)
        }

        upsertActive(maxTokensText = "0", contextWindowText = "garbage")
        with(gateway.readLlmConfig()) {
            assertEquals(393_216, maxTokens)
            assertEquals(1_048_576L, contextWindowTokens)
        }
    }

    private suspend fun upsertActiveOnOtherEndpoint(model: String) {
        XRepo.llmConfigs.upsert(
            SavedLlmConfig(
                id = "cfg-1",
                name = "DeepSeek",
                provider = "deepseek",
                endpoint = "https://other.example.com",
                apiKey = "secret",
                model = model,
                protocol = "openai-responses",
                proxy = "",
            )
        )
    }

    private fun writeSkill(id: String, content: String): File {
        val file = File(context.filesDir, "skills/$id/SKILL.md")
        file.parentFile?.mkdirs()
        file.writeText(content)
        return file
    }

    private fun skillContent(
        name: String,
        description: String,
    ): String {
        return """
            ---
            name: $name
            description: $description
            ---

            Body for $name
        """.trimIndent()
    }
}
