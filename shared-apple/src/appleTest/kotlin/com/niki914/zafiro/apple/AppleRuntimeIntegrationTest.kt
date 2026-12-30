// WHY: 保护：ZafiroAppleRuntime 端到端闭环（未预建目录冷启建库、初始 mainAgent 持久化追踪挂载、重启恢复会话、Gateway 路由与 memoryMode 隔离）
package com.niki914.zafiro.apple

import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.message.ContentBlock
import com.niki914.xsettings.XSettings
import com.niki914.okia.message.Message
import com.niki914.zafiro.api.TurnStart
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.SteeringMessage
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolCallContext
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolKind
import com.niki914.zafiro.chat.LocalTool
import com.niki914.zafiro.chat.ResolvedTools
import com.niki914.zafiro.chat.RuntimePlatformHooks
import com.niki914.zafiro.chat.agentic.LocalToolExecutor
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRegistry
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec
import com.niki914.zafiro.chat.agentic.buildin.impl.CodeModeBuiltin
import com.niki914.zafiro.conversation.ConversationFormatter
import com.niki914.zafiro.conversation.ForkKind
import com.niki914.zafiro.envcontext.DeviceStateProvider
import com.niki914.zafiro.repo.SavedLlmConfig
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.settings.MemoryMutationResult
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
    fun gatewayDeduplicatesMemoryAndResolvesIdenticalDuplicates() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }
        val gateway = RuntimeEnvironment.requireSettingsGateway()

        gateway.addMemory("User likes tea")
        gateway.addMemory("User likes tea")
        assertEquals(listOf("User likes tea"), runtime.settings.loadMemories())

        runtime.settings.saveMemories(listOf("dup entry", "dup entry", "other"))
        assertEquals(
            MemoryMutationResult.Ok,
            gateway.replaceMemory("dup entry", "updated entry"),
        )
        assertEquals(listOf("updated entry", "updated entry", "other"), runtime.settings.loadMemories())

        assertEquals(
            MemoryMutationResult.Ok,
            gateway.removeMemory("updated entry"),
        )
        assertEquals(listOf("other"), runtime.settings.loadMemories())

        runtime.settings.saveMemories(listOf("match alpha", "match beta"))
        assertEquals(
            MemoryMutationResult.Ambiguous,
            gateway.removeMemory("match"),
        )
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

    @Test
    fun restoreSteeringToDraftMergesTextAndDeduplicatesAttachments() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }
        val agent = runtime.mainAgent
        runtime.chat.restoreDraft(
            agent = agent,
            text = "current draft",
            images = listOf(Attachment(path = "/img/a.jpg", mimeType = "image/jpeg")),
            files = listOf(FileRef(path = "/doc/1.txt")),
        )

        val merged = runtime.chat.restoreSteeringToDraft(
            agent = agent,
            steering = SteeringMessage(
                text = "queued note",
                images = listOf(
                    Attachment(path = "/img/a.jpg", mimeType = "image/jpeg"),
                    Attachment(path = "/img/b.jpg", mimeType = "image/jpeg"),
                ),
                files = listOf(FileRef(path = "/doc/1.txt"), FileRef(path = "/doc/2.txt")),
            ),
            currentInput = "current draft",
        )

        assertEquals("queued note\n\ncurrent draft", merged)
        assertEquals(2, agent.draft.value.images.size)
        assertEquals(listOf("/doc/1.txt", "/doc/2.txt"), agent.draft.value.files.map { it.path })
    }

    @Test
    fun resolveLatestBranchAndComputeTurnBranchesAfterRegenerateFork() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }
        val sourceId = runtime.conversations.createConversation(
            id = "conv-root",
            firstUserInput = "First prompt",
            now = 1_000L,
        )
        runtime.conversations.appendEntriesAtomically(
            conversationId = sourceId,
            entries = listOf(
                ConversationEntry(
                    id = "e1",
                    parentId = null,
                    timestamp = 1_001L,
                    message = Message.User(content = listOf(ContentBlock.Text("First prompt"))),
                ),
            ),
            leafId = "e1",
            lastMessagePreview = "First prompt",
            turnCount = 1,
        )

        val forked = runtime.conversations.forkAtTurn(
            sourceId = sourceId,
            turnIndex = 0,
            kind = ForkKind.Regenerate,
            now = 2_000L,
        )!!
        runtime.conversations.appendEntriesAtomically(
            conversationId = forked.newConversationId,
            entries = listOf(
                ConversationEntry(
                    id = "e2",
                    parentId = null,
                    timestamp = 2_001L,
                    message = Message.User(content = listOf(ContentBlock.Text("First prompt"))),
                ),
            ),
            leafId = "e2",
            lastMessagePreview = "First prompt",
            turnCount = 1,
        )

        assertEquals(forked.newConversationId, runtime.chat.resolveLatestBranchId(sourceId))
        val restored = ConversationFormatter.toConversation(
            runtime.conversations.getConversation(forked.newConversationId)!!.snapshot
        )
        val branches = runtime.chat.computeTurnBranches(forked.newConversationId, restored.turns)
        assertEquals(1, branches.size)
        assertEquals(2, branches.first().total)
        assertEquals(2, branches.first().current)
    }

    @Test
    fun draftAttachmentHelpersDeduplicatePendingRemoveByKeyAndClear() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }
        val agent = runtime.mainAgent

        runtime.chat.attachPendingImage(agent, "   ")
        runtime.chat.attachPendingImage(agent, "file:///tmp/photo-1.png")
        runtime.chat.attachPendingImage(agent, "file:///tmp/photo-1.png")
        val pendingSnapshot = runtime.chat.draftSnapshot(agent.draft.value)
        assertEquals(1, pendingSnapshot.images.size)
        assertTrue(pendingSnapshot.images.first().isPending)
        assertEquals("file:///tmp/photo-1.png", pendingSnapshot.images.first().uri)

        runtime.chat.removeDraftImage(agent, "file:///tmp/photo-1.png")
        assertEquals(0, runtime.chat.draftSnapshot(agent.draft.value).images.size)

        runtime.chat.restoreDraft(
            agent = agent,
            text = "hi",
            images = listOf(Attachment(path = "/cache/a.jpg", mimeType = "image/jpeg")),
            files = listOf(FileRef(path = "/doc/a.txt")),
        )
        runtime.chat.removeDraftImage(agent, "/cache/a.jpg")
        assertEquals(0, runtime.chat.draftSnapshot(agent.draft.value).images.size)

        runtime.chat.restoreDraft(
            agent = agent,
            text = "hi",
            images = listOf(Attachment(path = "/cache/b.jpg", mimeType = "image/jpeg")),
            files = listOf(FileRef(path = "/doc/b.txt")),
        )
        runtime.chat.clearDraftAttachments(agent)
        val cleared = runtime.chat.draftSnapshot(agent.draft.value)
        assertEquals("hi", cleared.text)
        assertTrue(cleared.images.isEmpty())
        assertTrue(cleared.files.isEmpty())
    }

    @Test
    fun runtimeUsesImageCacheDirAndPopulatesDeviceModel() = runTest {
        val paths = ZafiroApplePaths.under(tempDir)
        ZafiroAppleRuntime.start(paths = paths).also { activeRuntime = it }

        assertEquals("$tempDir/image_cache", paths.imageCacheDir)
        assertEquals("$tempDir/caches", paths.cachesDir)

        val hooks = findService<RuntimePlatformHooks>()
        val sandboxPaths = hooks?.sandboxPaths().orEmpty()
        assertTrue(sandboxPaths.contains(paths.imageCacheDir))
        assertTrue(sandboxPaths.contains(paths.workspaceDir))
        assertTrue(sandboxPaths.contains(paths.toolOutputDir))
        val deviceState = findService<DeviceStateProvider>()?.getDeviceState()
        assertTrue(!deviceState?.model.isNullOrBlank())
    }

    @Test
    fun runtimeSeedsSkillsAndWiresBuiltinToolsThroughGateway() = runTest {
        val paths = ZafiroApplePaths.under(tempDir)
        val seed = "---\nname: Skill Creator\ndescription: Helps create skills\n---\n# Body"
        val runtime = ZafiroAppleRuntime.start(
            paths = paths,
            seedSkills = mapOf("skill-creator" to seed),
        ).also { activeRuntime = it }

        assertEquals("$tempDir/skills", paths.skillsDir)
        assertTrue(
            BuiltinToolRegistry.defaultNames.containsAll(
                setOf("codemode", "memory", "load_skill", "view_image")
            )
        )
        val gateway = RuntimeEnvironment.requireSettingsGateway()
        val toolNames = gateway.listBuiltinToolSettings().map { it.name }
        assertTrue(toolNames.containsAll(listOf("codemode", "load_skill", "memory", "view_image")))
        assertEquals(listOf("skill-creator"), gateway.listEnabledSkills().map { it.id })
        assertEquals(seed, gateway.loadSkill("skill-creator")?.content)
        assertEquals(listOf("skill-creator"), runtime.settings.loadSkills().map { it.id })
    }

    @Test
    fun runtimeInstallsAppleXSettingsAndSyncsStopRoundOnCommandDenyAcrossRestart() = runTest {
        val paths = ZafiroApplePaths.under(tempDir)
        val first = ZafiroAppleRuntime.start(paths = paths).also { activeRuntime = it }
        val firstXSettings = findService<XSettings>()!!
        assertEquals(true, firstXSettings.stopRoundOnCommandDeny.value)

        first.settings.updateRuntimeControl(
            idleTimeoutSeconds = 60L,
            retryMaxAttempts = 3,
            repetitionSensitivity = "loose",
            compactionThresholdPercent = 70,
            keepScreenOn = true,
            stopRoundOnCommandDeny = false,
        )
        assertEquals(false, firstXSettings.stopRoundOnCommandDeny.value)
        first.close()
        activeRuntime = null

        ZafiroAppleRuntime.start(paths = paths).also { activeRuntime = it }
        assertEquals(false, findService<XSettings>()?.stopRoundOnCommandDeny?.value)
    }

    @Test
    fun appleCodeModeExecutesMemoryBridgePersistsStoreAndResets() = runTest {
        val runtime = ZafiroAppleRuntime.start(paths = ZafiroApplePaths.under(tempDir))
            .also { activeRuntime = it }
        val hooks = findService<RuntimePlatformHooks>()!!
        val session = hooks.createCodeModeSession()!!
        val builtins = ZafiroAppleRuntime.appleBuiltinTools().map { tool ->
            LocalTool.Builtin(name = tool.name, description = tool.description, tool = tool)
        }
        val resolved = ResolvedTools(builtinTools = builtins)
        val registry = DefaultToolRegistry()
        val executor = LocalToolExecutor(currentTools = { resolved })
        for (item in builtins) {
            registry.register(
                ToolDescriptor(
                    name = item.name,
                    description = item.description,
                    inputSchemaJson = item.tool.inputSchemaJson,
                    kind = ToolKind.Local,
                ),
                executor,
            )
        }
        val codeModeDescriptor = registry.snapshot().first { it.descriptor.name == CodeModeBuiltin.NAME }.descriptor
        val sessionElement = session.coroutineContextElement(registry, { false })

        val firstOutcome = withContext(sessionElement) {
            executor.execute(
                ToolCallContext(
                    id = "call-1",
                    name = codeModeDescriptor.wireName,
                    descriptor = codeModeDescriptor,
                    argumentsJson = """{"code":"const found = searchTools('memory'); await tools.memory({action:'add', content:'Apple CodeMode works'}); store('tag', 'v1'); return { count: found.length, saved: load('tag') };"}""",
                )
            )
        } as ToolCallOutcome.Success
        val firstDecoded = TextToolResultCodec.decode(firstOutcome.content)
        assertTrue(firstDecoded?.payload?.contains("\"saved\":\"v1\"") == true)
        assertEquals(listOf("Apple CodeMode works"), runtime.settings.loadMemories())

        session.reset()
        val afterReset = withContext(sessionElement) {
            executor.execute(
                ToolCallContext(
                    id = "call-2",
                    name = codeModeDescriptor.wireName,
                    descriptor = codeModeDescriptor,
                    argumentsJson = """{"code":"return load('tag') === undefined;"}""",
                )
            )
        } as ToolCallOutcome.Success
        assertEquals("true", TextToolResultCodec.decode(afterReset.content)?.payload)
    }
}
