// githooks:ignore-file file-token-limit
// WHY: 保护：AgentImpl 审批竞态与拒绝停轮、手动压缩回滚、回合中途 contextTokens 刷新以及会话加载配置绑定的核心契约。
package com.niki914.zafiro.business.agent

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.Usage
import com.niki914.xsettings.XSettings
import com.niki914.zafiro.api.Approver
import com.niki914.zafiro.api.TurnStart
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.api.model.Draft
import com.niki914.zafiro.api.model.DraftImage
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.chat.LlmStreamEvent
import com.niki914.zafiro.chat.ToolCallStatus
import com.niki914.zafiro.chat.compaction.Compactor
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.service.installService
import com.niki914.zafiro.settings.MemoryMutationResult
import com.niki914.zafiro.settings.RuntimeBridge
import com.niki914.zafiro.settings.RuntimeEnvironment
import com.niki914.zafiro.settings.RuntimeHostGateway
import com.niki914.zafiro.settings.RuntimeSettingsGateway
import com.niki914.zafiro.settings.model.RuntimeBuiltinToolSetting
import com.niki914.zafiro.settings.model.RuntimeCustomPyTool
import com.niki914.zafiro.settings.model.RuntimeExecutionRule
import com.niki914.zafiro.settings.model.RuntimeLlmConfig
import com.niki914.zafiro.settings.model.RuntimeMcpServer
import com.niki914.zafiro.settings.model.RuntimeToolValidation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentImplTest {

    private val agent = AgentImpl()

    @BeforeTest
    fun silenceLogger() {
        Logger.install(object : Backend {
            override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
        })
    }

    @AfterTest
    fun tearDown() {
        agent.clearForTest()
    }

    @Test
    fun stream_rejectsEmptyDraft() {
        assertEquals(TurnStart.DraftEmpty, agent.stream())
    }

    @Test
    fun stream_withCompactCommand_triggersCompactionAndAddsDividerTurn() = runTest {
        val fakeHost = object : RuntimeHostGateway {
            override suspend fun postNotification(
                title: String,
                content: String,
                uri: String?
            ): Boolean = true
        }
        RuntimeEnvironment.install(RuntimeBridge(settings = StubRuntimeSettingsGateway(), host = fakeHost))
        try {
            val nonPersistentAgent = AgentImpl(isPersistent = false)
            val snapshot = SessionSnapshot(
                id = "conv-1",
                leafId = "e1",
                version = 1,
                entries = listOf(
                    ConversationEntry(
                        id = "e1",
                        parentId = null,
                        timestamp = 1_000L,
                        message = Message.User(listOf(ContentBlock.Text("hello"))),
                    )
                )
            )
            nonPersistentAgent.engine.openSession(snapshot)
            nonPersistentAgent.applySessionId(ConversationId("conv-1"))

            nonPersistentAgent.engine.compactor = Compactor(
                summaryGenerator = { _, _ -> "## Goal\nMock summary" }
            )

            nonPersistentAgent.updateDraft { it.copy(text = "/compact") }
            val startResult = nonPersistentAgent.stream()

            assertEquals(TurnStart.Started, startResult)
            assertEquals("", nonPersistentAgent.draft.value.text)

            awaitRoundInactive(nonPersistentAgent)
            assertFalse(nonPersistentAgent.isRoundActive, "Round did not finish in time")

            val turns = nonPersistentAgent.conversation.value.turns
            assertTrue(turns.isNotEmpty())
            val lastTurn = turns.last()
            assertTrue(lastTurn.isCompactedDivider)
            assertFalse(lastTurn.isCompacting)
            assertEquals("", lastTurn.userText)
        } finally {
            RuntimeEnvironment.clearForTest()
        }
    }

    @Test
    fun stream_withCompactCommand_onFailure_restoresPreviousConversation() = runTest {
        val fakeHost = object : RuntimeHostGateway {
            override suspend fun postNotification(
                title: String,
                content: String,
                uri: String?
            ): Boolean = true
        }
        RuntimeEnvironment.install(RuntimeBridge(settings = StubRuntimeSettingsGateway(), host = fakeHost))
        try {
            val nonPersistentAgent = AgentImpl(isPersistent = false)
            val snapshot = SessionSnapshot(
                id = "conv-1",
                leafId = "e1",
                version = 1,
                entries = listOf(
                    ConversationEntry(
                        id = "e1",
                        parentId = null,
                        timestamp = 1_000L,
                        message = Message.User(listOf(ContentBlock.Text("hello"))),
                    )
                )
            )
            nonPersistentAgent.engine.openSession(snapshot)
            nonPersistentAgent.applySessionId(ConversationId("conv-1"))

            nonPersistentAgent.engine.compactor = Compactor(
                summaryGenerator = { _, _ -> throw RuntimeException("Network error during summary") }
            )

            val initialTurnsCount = nonPersistentAgent.conversation.value.turns.size

            nonPersistentAgent.updateDraft { it.copy(text = "/compact") }
            val startResult = nonPersistentAgent.stream()

            assertEquals(TurnStart.Started, startResult)

            awaitRoundInactive(nonPersistentAgent)
            assertFalse(nonPersistentAgent.isRoundActive, "Round did not finish in time")

            val turns = nonPersistentAgent.conversation.value.turns
            assertEquals(initialTurnsCount, turns.size)
            assertFalse(turns.any { it.isCompactedDivider })
        } finally {
            RuntimeEnvironment.clearForTest()
        }
    }

    @Test
    fun updateDraft_isPureTransformOnCurrentDraft() {
        agent.updateDraft { it.copy(text = "你") }
        agent.updateDraft { it.copy(text = it.text + "好") }
        assertEquals("你好", agent.draft.value.text)
    }

    @Test
    fun clearDraft_resetsTextAndImages() {
        agent.updateDraft {
            Draft(
                text = "带图",
                images = listOf(DraftImage.Ready(Attachment("/tmp/a.jpg"))),
            )
        }
        agent.clearDraft()
        assertEquals(Draft(), agent.draft.value)
        assertTrue(agent.draft.value.images.isEmpty())
    }

    @Test
    fun stop_whenIdle_isNoOp() {
        agent.stop()
        assertEquals(AgentState.Idle(), agent.status.value)
    }

    @Test
    fun decideApproval_whenAllApproversAbstain_returnsDeny() = runTest {
        agent.addApprover(approverOf(ApprovalDecision.Abstain))
        agent.addApprover(approverOf(ApprovalDecision.Abstain))

        val decision = agent.decideApproval(toolRequest("rm -rf /data"))

        assertEquals(ApprovalDecision.Deny, decision)
    }

    @Test
    fun decideApproval_firstNonAbstainWins() = runTest {
        agent.addApprover(approverOf(ApprovalDecision.Allow, delayMs = 50))
        agent.addApprover(approverOf(ApprovalDecision.Deny, delayMs = 10))

        val decision = agent.decideApproval(toolRequest("ls"))

        assertEquals(ApprovalDecision.Deny, decision)
    }

    @Test
    fun decideApproval_abstainDoesNotBlockLaterDecision() = runTest {
        agent.addApprover(approverOf(ApprovalDecision.Abstain))
        agent.addApprover(approverOf(ApprovalDecision.Allow, delayMs = 10))

        val decision = agent.decideApproval(toolRequest("ls"))

        assertEquals(ApprovalDecision.Allow, decision)
    }

    @Test
    fun removeApprover_removesRegisteredApprover() = runTest {
        val approver1 = approverOf(ApprovalDecision.Allow)
        val approver2 = approverOf(ApprovalDecision.Deny)
        agent.addApprover(approver1)
        agent.addApprover(approver2)
        agent.removeApprover(approver1)

        val decision = agent.decideApproval(toolRequest("pwd"))

        assertEquals(ApprovalDecision.Deny, decision)
    }

    @Test
    fun deniedToolCommandStopsRoundWhenSwitchOn() = runTest {
        val hung = openHungRound(
            stopOnDeny = true,
            request = toolRequest("rm -rf /data"),
            approverDecisions = listOf(ApprovalDecision.Deny),
        )
        try {
            val idle = awaitInterrupted(hung.agent)
            assertEquals(TurnOutcome.Interrupted, idle.lastOutcome)
            assertEquals("please run", hung.agent.conversation.value.turns.single().userText)
        } finally {
            hung.close()
        }
    }

    @Test
    fun deniedToolCommandLeavesRoundRunningWhenSwitchOff() = runTest {
        assertDeniedCommandLeavesRoundRunning(stopOnDeny = false)
    }

    @Test
    fun deniedToolCommandLeavesRoundRunningWhenSettingsMissing() = runTest {
        assertDeniedCommandLeavesRoundRunning(stopOnDeny = null)
    }

    @Test
    fun allowedToolCommandLeavesRoundRunningWhenSwitchOn() = runTest {
        val hung = openHungRound(
            stopOnDeny = true,
            request = toolRequest("ls"),
            approverDecisions = listOf(ApprovalDecision.Allow),
        )
        try {
            assertEquals(ApprovalDecision.Allow, hung.decision())
            assertRoundStillRunning(hung.agent)
        } finally {
            hung.close()
        }
    }

    @Test
    fun screenConsentDenyLeavesRoundRunningWhenSwitchOn() = runTest {
        val hung = openHungRound(
            stopOnDeny = true,
            request = ApprovalRequest.ScreenControlConsent,
            approverDecisions = listOf(ApprovalDecision.Deny),
        )
        try {
            assertEquals(ApprovalDecision.Deny, hung.decision())
            assertRoundStillRunning(hung.agent)
        } finally {
            hung.close()
        }
    }

    @Test
    fun abstainedApproversDoNotStopRoundWhenSwitchOn() = runTest {
        val hung = openHungRound(
            stopOnDeny = true,
            request = toolRequest("rm -rf /data"),
            approverDecisions = listOf(ApprovalDecision.Abstain, ApprovalDecision.Abstain),
        )
        try {
            assertEquals(ApprovalDecision.Deny, hung.decision())
            assertRoundStillRunning(hung.agent)
        } finally {
            hung.close()
        }
    }

    @Test
    fun decideApproval_whenNoApprover_waitsAndResolvesUponLateAttach() = runTest {
        val request = toolRequest("rm -rf /")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val deferred = scope.async {
                agent.decideApproval(request)
            }

            withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    while (agent.status.value !is AgentState.WaitingApproval) {
                        delay(10)
                    }
                }
            }
            assertTrue(deferred.isActive)
            assertTrue(agent.status.value is AgentState.WaitingApproval)

            agent.addApprover(approverOf(ApprovalDecision.Allow))

            val decision = withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    deferred.await()
                }
            }
            assertEquals(ApprovalDecision.Allow, decision)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun release_resetsStateAndEmitsIdle() = runTest {
        agent.updateDraft { it.copy(text = "draft") }
        agent.release()

        assertEquals("", agent.draft.value.text)
        assertTrue(agent.status.value is AgentState.Idle)
    }

    @Test
    fun fold_afterApplySessionId_preservesSessionIdAcrossEvents() {
        val sessionId = ConversationId("new-conv-uuid")
        agent.applySessionId(sessionId)
        assertEquals(sessionId, agent.conversation.value.id)

        agent.foldForTest(LlmStreamEvent.RoundStarted)
        assertEquals(sessionId, agent.conversation.value.id)

        agent.foldForTest(LlmStreamEvent.TextDelta(delta = "hello", fullText = "hello"))
        assertEquals(sessionId, agent.conversation.value.id)
    }

    @Test
    fun fold_midTurnEvent_refreshesContextTokensFromLatestSegmentUsage() = runTest {
        val fakeHost = object : RuntimeHostGateway {
            override suspend fun postNotification(
                title: String,
                content: String,
                uri: String?
            ): Boolean = true
        }
        RuntimeEnvironment.install(RuntimeBridge(settings = StubRuntimeSettingsGateway(), host = fakeHost))
        try {
            val nonPersistentAgent = AgentImpl(isPersistent = false)
            nonPersistentAgent.engine.openSession(
                SessionSnapshot(
                    id = "conv-ctx",
                    leafId = "e2",
                    version = 1,
                    entries = listOf(
                        ConversationEntry(
                            id = "e1",
                            parentId = null,
                            timestamp = 1L,
                            message = Message.User(listOf(ContentBlock.Text("hi"))),
                        ),
                        ConversationEntry(
                            id = "e2",
                            parentId = "e1",
                            timestamp = 2L,
                            message = Message.Assistant(
                                AssistantMessage(
                                    content = listOf(ContentBlock.Text("ok")),
                                    usage = Usage(inputTokens = 40_000, cacheReadTokens = 10_000),
                                )
                            ),
                        ),
                    ),
                )
            )
            withContext(Dispatchers.Default) {
                withTimeout(2_000) {
                    while (
                        nonPersistentAgent.engine.currentConversation.value
                            ?.history?.lastOrNull()?.message !is Message.Assistant
                    ) {
                        delay(10)
                    }
                }
            }

            nonPersistentAgent.foldForTest(
                LlmStreamEvent.ToolSucceeded(call = ToolCallStatus(name = "dummy"))
            )

            assertEquals(50_000L, nonPersistentAgent.conversation.value.contextTokens)
        } finally {
            RuntimeEnvironment.clearForTest()
        }
    }

    @Test
    fun discard_clearsEngineBoundConfig() {
        agent.engine.bindConfig("cfg-custom")
        agent.discard()
        assertEquals("", agent.engine.boundConfigId)
    }

    @Test
    fun load_bindsStoredConfigIdToEngine() = runTest {
        val fakeStore = object : ConversationStore {
            var stored: StoredConversation? = null
            override suspend fun load(id: ConversationId) = stored
            override suspend fun exists(id: ConversationId) = stored != null
            override suspend fun create(
                id: ConversationId,
                firstUserInput: String,
                configId: String
            ) {
            }

            override suspend fun setLastOpened(id: ConversationId?) {}
        }
        val fakeGateway = StubRuntimeSettingsGateway()
        val fakeHost = object : RuntimeHostGateway {
            override suspend fun postNotification(
                title: String,
                content: String,
                uri: String?
            ): Boolean = true
        }
        installService<ConversationStore>(fakeStore)
        RuntimeEnvironment.install(RuntimeBridge(settings = fakeGateway, host = fakeHost))
        try {
            fakeStore.stored = StoredConversation(
                snapshot = SessionSnapshot(
                    id = "conv-1",
                    leafId = null,
                    version = 1,
                    entries = emptyList()
                ),
                conversation = Conversation(),
                configId = "cfg-persisted",
            )
            agent.load(ConversationId("conv-1"))
            assertEquals("cfg-persisted", agent.engine.boundConfigId)
        } finally {
            RuntimeEnvironment.clearForTest()
            ServiceRegistry.clearForTest()
        }
    }

    private suspend fun assertDeniedCommandLeavesRoundRunning(stopOnDeny: Boolean?) {
        val hung = openHungRound(
            stopOnDeny = stopOnDeny,
            request = toolRequest("rm -rf /data"),
            approverDecisions = listOf(ApprovalDecision.Deny),
        )
        try {
            assertEquals(ApprovalDecision.Deny, hung.decision())
            assertRoundStillRunning(hung.agent)
        } finally {
            hung.close()
        }
    }

    // WHY: blocking readLlmConfig inside the round lets stop() on deny cancel its own round coroutine to catch self-join deadlocks.
    private suspend fun openHungRound(
        stopOnDeny: Boolean?,
        request: ApprovalRequest,
        approverDecisions: List<ApprovalDecision>,
    ): HungRound {
        val settled = CompletableDeferred<ApprovalDecision>()
        lateinit var local: AgentImpl
        val gateway = object : RuntimeSettingsGateway by StubRuntimeSettingsGateway() {
            override suspend fun readLlmConfig(
                agentId: String,
                configId: String?,
            ): RuntimeLlmConfig {
                val result = local.decideApproval(request)
                settled.complete(result)
                return suspendCancellableCoroutine { }
            }
        }
        RuntimeEnvironment.install(
            RuntimeBridge(
                settings = gateway,
                host = object : RuntimeHostGateway {
                    override suspend fun postNotification(
                        title: String,
                        content: String,
                        uri: String?,
                    ): Boolean = true
                },
            ),
        )
        if (stopOnDeny != null) {
            installService<XSettings>(object : XSettings {
                override val floatingBallAutoExpand = MutableStateFlow(true)
                override val appLanguageTag = MutableStateFlow("")
                override val stopRoundOnCommandDeny = MutableStateFlow(stopOnDeny)
            })
        }
        local = AgentImpl(isPersistent = false)
        try {
            approverDecisions.forEach { decision -> local.addApprover(approverOf(decision)) }
            local.updateDraft { it.copy(text = "please run") }
            check(local.stream() == TurnStart.Started)
            return HungRound(local, settled)
        } catch (throwable: Throwable) { // githooks:ignore bare-catch clean up test globals and agent before rethrowing setup error
            local.release()
            RuntimeEnvironment.clearForTest()
            ServiceRegistry.clearForTest()
            throw throwable
        }
    }

    private suspend fun awaitRoundInactive(local: AgentImpl) {
        // WHY: AgentImpl runs rounds on Dispatchers.Default outside runTest virtual time.
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (local.isRoundActive) {
                    delay(20)
                }
            }
        }
    }

    private suspend fun awaitInterrupted(local: AgentImpl): AgentState.Idle {
        return withContext(Dispatchers.Default) {
            withTimeout(2_000) {
                while (true) {
                    val status = local.status.value
                    if (!local.isRoundActive && status is AgentState.Idle &&
                        status.lastOutcome == TurnOutcome.Interrupted
                    ) {
                        return@withTimeout status
                    }
                    delay(20)
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }
        }
    }

    private suspend fun assertRoundStillRunning(local: AgentImpl) {
        withContext(Dispatchers.Default) {
            repeat(4) {
                delay(50)
                assertTrue(local.isRoundActive)
            }
        }
    }

    private fun toolRequest(command: String) = ApprovalRequest.ToolExecution(
        toolName = "terminal",
        command = command,
        ruleName = "RULE",
        matchedPattern = command,
    )

    private fun approverOf(
        decision: ApprovalDecision,
        delayMs: Long = 0,
    ) = object : Approver {
        override suspend fun decide(request: ApprovalRequest): ApprovalDecision {
            if (delayMs > 0) delay(delayMs)
            return decision
        }
    }
}

private class HungRound(
    val agent: AgentImpl,
    private val settled: CompletableDeferred<ApprovalDecision>,
) {
    suspend fun decision(): ApprovalDecision = withContext(Dispatchers.Default) {
        withTimeout(2_000) { settled.await() }
    }

    fun close() {
        agent.release()
        RuntimeEnvironment.clearForTest()
        ServiceRegistry.clearForTest()
    }
}

private class StubRuntimeSettingsGateway : RuntimeSettingsGateway {
    override suspend fun readLlmConfig(agentId: String, configId: String?): RuntimeLlmConfig =
        RuntimeLlmConfig(endpoint = "https://api.openai.com", model = "gpt-4o")

    override suspend fun listMcpServers(): List<RuntimeMcpServer> = emptyList()
    override suspend fun addMemory(value: String) = Unit
    override suspend fun removeMemory(oldText: String): MemoryMutationResult =
        MemoryMutationResult.Ok

    override suspend fun replaceMemory(oldText: String, content: String): MemoryMutationResult =
        MemoryMutationResult.Ok

    override suspend fun listCustomPyTools(): List<RuntimeCustomPyTool> = emptyList()
    override suspend fun saveCustomPyTool(
        tool: RuntimeCustomPyTool,
        overwrite: Boolean
    ): RuntimeToolValidation? = null

    override suspend fun deleteCustomPyTool(name: String) = Unit
    override suspend fun setCustomPyToolEnabled(name: String, enabled: Boolean) = Unit
    override suspend fun listBuiltinToolSettings(): List<RuntimeBuiltinToolSetting> = emptyList()
    override suspend fun setBuiltinToolEnabled(
        name: String,
        enabled: Boolean
    ): RuntimeToolValidation? = null

    override suspend fun setBuiltinToolGroupEnabled(
        groupId: String,
        enabled: Boolean
    ): RuntimeToolValidation? = null

    override suspend fun listExecutionRules(): List<RuntimeExecutionRule> = emptyList()
}
