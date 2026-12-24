// WHY: 保护：ZafiroAppleRuntime 端到端闭环（未预建目录冷启建库、初始 mainAgent 持久化追踪挂载、重启恢复会话、Gateway 路由与 memoryMode 隔离）
package com.niki914.zafiro.apple

import com.niki914.zafiro.api.TurnStart
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.settings.RuntimeEnvironment
import com.niki914.zafiro.settings.model.RuntimeAgentMemoryMode
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class AppleRuntimeIntegrationTest {

    private lateinit var tempDir: String
    private var activeRuntime: ZafiroAppleRuntime? = null

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-runtime-${NSUUID().UUIDString}"
        NSFileManager.defaultManager.createDirectoryAtPath(tempDir, true, null, null)
    }

    @AfterTest
    fun tearDown() {
        activeRuntime?.close()
        activeRuntime = null
        NSFileManager.defaultManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun persistsConversationAndLastOpenedAcrossRuntimeRestart() = runTest {
        val paths = ZafiroApplePaths.under(tempDir)
        val first = ZafiroAppleRuntime.start(paths = paths).also { activeRuntime = it }
        val convId = "conv-apple-1"
        first.conversations.createConversation(id = convId, firstUserInput = "Hello Apple KMP")
        first.agentManager.switchTo(convId)
        first.close()
        activeRuntime = null

        val second = ZafiroAppleRuntime.start(paths = paths).also { activeRuntime = it }
        val list = second.conversations.observeConversations().first()
        val appState = second.settings.loadAppState()
        assertTrue(list.any { it.id == convId })
        assertEquals(convId, appState.lastOpenedConversationId)
    }

    @Test
    fun gatewayResolvesConfigIdFallbackAndTokenSuffixes() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }
        runtime.settings.upsertLlmConfig(
            SavedLlmConfig(
                id = "primary",
                name = "Primary",
                provider = "openai",
                endpoint = "https://api.openai.com/v1/",
                apiKey = " sk-live \n",
                model = "gpt-5",
                protocol = "openai_responses",
                proxy = "",
                maxTokensText = "64k",
                contextWindowText = "2m",
            ),
            activate = true,
        )

        val resolved = RuntimeEnvironment.requireSettingsGateway()
            .readLlmConfig(agentId = "main", configId = "missing-id")
        assertEquals("https://api.openai.com/v1", resolved.endpoint)
        assertEquals("sk-live", resolved.apiKey)
        assertEquals(64_000, resolved.maxTokens)
        assertEquals(2_000_000L, resolved.contextWindowTokens)
    }

    @Test
    fun gatewayHidesMemoriesWhenAgentProfileDisablesMemory() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }
        val gateway = RuntimeEnvironment.requireSettingsGateway()
        gateway.addMemory("User prefers concise answers")

        val profiles = runtime.settings.loadAgentProfiles()
        val disabled = profiles.map { profile ->
            if (profile.id == "main") profile.copy(memoryMode = RuntimeAgentMemoryMode.Disabled) else profile
        }
        runtime.settings.saveAgentProfiles(disabled)

        val resolved = gateway.readLlmConfig(agentId = "main")
        assertEquals(emptyList(), resolved.memories)
    }

    @Test
    fun createsMissingDatabaseParentDirectoryOnFreshStart() = runTest {
        val freshPaths = ZafiroApplePaths.under("$tempDir/fresh/nested")
        val runtime = ZafiroAppleRuntime.start(paths = freshPaths).also { activeRuntime = it }
        runtime.conversations.createConversation(id = "conv-fresh-1", firstUserInput = "First run")

        val list = runtime.conversations.observeConversations().first()
        assertTrue(list.any { it.id == "conv-fresh-1" })
    }

    @Test
    fun initialMainAgentAttachesConversationTrackingOnStartup() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }
        runtime.settings.upsertLlmConfig(
            SavedLlmConfig(
                id = "invalid-endpoint",
                name = "Invalid",
                provider = "openai",
                endpoint = "not-a-valid-url",
                apiKey = "sk-test",
                model = "gpt-5",
                protocol = "openai_chat_completions",
                proxy = "",
            ),
            activate = true,
        )
        runtime.mainAgent.updateDraft { it.copy(text = "Hello initial agent") }
        assertEquals(TurnStart.Started, runtime.mainAgent.stream())

        val trackedSummary = withContext(Dispatchers.Default) {
            withTimeout(5_000L) {
                val convId = runtime.mainAgent.conversation.first { it.id != null }.id!!.value
                runtime.conversations.observeConversations()
                    .first { summaries -> summaries.any { it.id == convId && it.hasUnread } }
                    .first { it.id == convId }
            }
        }
        assertTrue(trackedSummary.hasUnread)
    }
}
