// WHY: 保护：AgentManagerImpl 会话复用、新建切换、销毁重建与持久化/非持久化任务 Agent 跟踪契约。
package com.niki914.zafiro.business.agent

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationId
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AgentManagerImplTest {

    private val createdScopes = mutableListOf<CoroutineScope>()

    private fun newManager(): AgentManagerImpl {
        val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        createdScopes.add(managerScope)
        return AgentManagerImpl(scope = managerScope)
    }

    @BeforeTest
    fun setUp() {
        Logger.install(object : Backend {
            override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
        })
        val fakeStore = object : ConversationStore {
            val sessions = mutableMapOf<String, StoredConversation>()
            override suspend fun load(id: ConversationId): StoredConversation? =
                sessions[id.value] ?: StoredConversation(
                    snapshot = SessionSnapshot(
                        id = id.value,
                        leafId = null,
                        version = 1,
                        entries = emptyList()
                    ),
                    conversation = Conversation(id = id),
                )

            override suspend fun exists(id: ConversationId): Boolean = true
            override suspend fun create(
                id: ConversationId,
                firstUserInput: String,
                configId: String
            ) {
            }

            override suspend fun setLastOpened(id: ConversationId?) {}
        }
        val fakeGateway = object : RuntimeSettingsGateway {
            override suspend fun readLlmConfig(
                agentId: String,
                configId: String?
            ): RuntimeLlmConfig =
                RuntimeLlmConfig(endpoint = "https://api.openai.com", model = "gpt-4o")

            override suspend fun listMcpServers(): List<RuntimeMcpServer> = emptyList()
            override suspend fun addMemory(value: String) = Unit
            override suspend fun removeMemory(oldText: String): MemoryMutationResult =
                MemoryMutationResult.Ok

            override suspend fun replaceMemory(
                oldText: String,
                content: String
            ): MemoryMutationResult = MemoryMutationResult.Ok

            override suspend fun listCustomPyTools(): List<RuntimeCustomPyTool> = emptyList()
            override suspend fun saveCustomPyTool(
                tool: RuntimeCustomPyTool,
                overwrite: Boolean
            ): RuntimeToolValidation? = null

            override suspend fun deleteCustomPyTool(name: String) = Unit
            override suspend fun setCustomPyToolEnabled(name: String, enabled: Boolean) = Unit
            override suspend fun listBuiltinToolSettings(): List<RuntimeBuiltinToolSetting> =
                emptyList()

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
        val fakeHost = object : RuntimeHostGateway {
            override suspend fun postNotification(
                title: String,
                content: String,
                uri: String?
            ): Boolean = true
        }
        installService<ConversationStore>(fakeStore)
        RuntimeEnvironment.install(RuntimeBridge(settings = fakeGateway, host = fakeHost))
    }

    @AfterTest
    fun tearDown() {
        createdScopes.forEach { it.cancel() }
        createdScopes.clear()
        RuntimeEnvironment.clearForTest()
        ServiceRegistry.clearForTest()
    }

    @Test
    fun switchTo_reusesExistingActiveAgentWithoutReloading() = runTest {
        val manager = newManager()
        val firstSwitch = manager.switchTo("conv-1")
        assertSame(firstSwitch, manager.main)
        assertEquals("conv-1", manager.main.conversation.value.id?.value)

        val secondSwitch = manager.switchTo("conv-1")
        assertSame(firstSwitch, secondSwitch)
    }

    @Test
    fun startNewConversation_switchesMainWithoutDiscardingActiveAgent() = runTest {
        val manager = newManager()
        val agent1 = manager.switchTo("conv-1")
        assertEquals(agent1, manager.main)

        val scratchAgent = manager.startNewConversation()
        assertSame(scratchAgent, manager.main)
        assertNotSame(agent1, scratchAgent)
        val switchedBack = manager.switchTo("conv-1")
        assertSame(agent1, switchedBack)
    }

    @Test
    fun startNewConversation_unconditionallyCreatesNewAgent_evenWhenScratchHasNoId() = runTest {
        val manager = newManager()
        val firstScratch = manager.main
        assertNull(firstScratch.conversation.value.id)

        val secondScratch = manager.startNewConversation()
        assertNotSame(firstScratch, secondScratch)
        assertSame(secondScratch, manager.main)
    }

    @Test
    fun activeStates_tracksActiveConversationsDynamically() = runTest {
        val manager = newManager()
        manager.switchTo("conv-1")
        awaitActiveState(manager, "conv-1")
        assertTrue(manager.activeStates.value.containsKey("conv-1"))
    }

    @Test
    fun destroy_removesAgentFromContainerAndForcesNewInstanceOnNextSwitch() = runTest {
        val manager = newManager()
        val agent1 = manager.switchTo("conv-1")
        assertSame(agent1, manager.main)

        manager.destroy("conv-1")
        assertFalse(manager.activeStates.value.containsKey("conv-1"))

        val agentAfterDestroy = manager.switchTo("conv-1")
        assertNotSame(agent1, agentAfterDestroy)
    }

    @Test
    fun createTaskAgent_persistentRegistersIntoActiveStatesAndCanBeSwitchedTo() = runTest {
        val manager = newManager()
        val taskAgent = manager.createTaskAgent(isPersistent = true)
        taskAgent.load(ConversationId("conv-task"))
        awaitActiveState(manager, "conv-task")
        assertTrue(manager.activeStates.value.containsKey("conv-task"))

        val switched = manager.switchTo("conv-task")
        assertSame(taskAgent, switched)
        assertSame(taskAgent, manager.main)
    }

    @Test
    fun createTaskAgent_nonPersistentDoesNotRegisterIntoActiveStates() = runTest {
        val manager = newManager()
        val taskAgent = manager.createTaskAgent(isPersistent = false)
        taskAgent.load(ConversationId("conv-transient"))
        withContext(Dispatchers.Default) {
            delay(50)
        }
        assertFalse(manager.activeStates.value.containsKey("conv-transient"))
    }

    private suspend fun awaitActiveState(manager: AgentManagerImpl, conversationId: String) {
        // WHY: status collection runs on AgentManagerImpl's Default scope outside runTest virtual time.
        withContext(Dispatchers.Default) {
            withTimeout(3_000) {
                manager.activeStates.first { it.containsKey(conversationId) }
            }
        }
    }
}
