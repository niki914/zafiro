package com.niki914.zafiro.business.agent

import com.niki914.logging.Logger
import com.niki914.zafiro.api.Agent
import com.niki914.zafiro.api.AgentControl
import com.niki914.zafiro.api.AgentManager
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.chat.AgentSessionEngine
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

class AgentManagerImpl(
    private val scope: CoroutineScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, throwable ->
            Logger.e(
                "niki914_zafiro_AgentManagerImpl",
                "Uncaught exception in AgentManager scope: ${throwable.message}",
                throwable
            )
        }
    ),
) : AgentManager {

    private companion object {
        const val LOG_TAG = "niki914_zafiro_AgentManagerImpl"
        const val MAX_IDLE_BACKGROUND_AGENTS = 3
    }

    private val stateLock = AgentLock()
    private val activeAgents = mutableMapOf<String, Agent>()
    private val trackedAgentIds = mutableSetOf<String>()
    private val statusTrackingJobs = mutableMapOf<String, Job>()
    private val lastAccessed = mutableMapOf<String, ComparableTimeMark>()
    private var scratchRegistrationJob: Job? = null
    private var scratchAgent: Agent = createPersistentAgent { scratchRegistrationJob = it }

    private val _mainFlow = MutableStateFlow(scratchAgent)
    override val mainFlow: StateFlow<Agent> = _mainFlow.asStateFlow()

    override val main: Agent get() = _mainFlow.value

    private val _activeStates = MutableStateFlow<Map<String, AgentState>>(emptyMap())
    override val activeStates: StateFlow<Map<String, AgentState>> = _activeStates.asStateFlow()

    private val coordinator = CoordinatedAgentControl(mainFlow, scope)

    override val control: AgentControl get() = coordinator

    override suspend fun switchTo(conversationId: String): Agent {
        val existing = stateLock.withLock { activeAgents[conversationId] }
        val target = if (existing != null) {
            Logger.i(LOG_TAG, "reusing active agent id=$conversationId")
            existing
        } else {
            Logger.i(LOG_TAG, "loading new agent into container id=$conversationId")
            val newAgent = createPersistentAgent()
            try {
                newAgent.load(ConversationId(conversationId))
            } catch (t: Throwable) { // githooks:ignore bare-catch must release newly created agent on both cancellation and failure before rethrowing
                newAgent.release()
                throw t
            }
            registerActiveAgent(conversationId, newAgent)
            newAgent
        }
        stateLock.withLock { lastAccessed[conversationId] = TimeSource.Monotonic.markNow() }
        _mainFlow.value = target
        trimIdleBackgroundAgents()
        return target
    }

    override fun startNewConversation(): Agent {
        val prev = scratchAgent
        if (prev.conversation.value.id == null) {
            scratchRegistrationJob?.cancel()
            prev.stop()
            prev.release()
        }
        val next = createPersistentAgent { scratchRegistrationJob = it }
        scratchAgent = next
        _mainFlow.value = next
        return next
    }

    override fun createTaskAgent(isPersistent: Boolean): Agent {
        return if (isPersistent) {
            createPersistentAgent()
        } else {
            AgentImpl(
                engine = AgentSessionEngine(),
                isPersistent = false,
            )
        }
    }

    override fun destroy(conversationId: String) {
        Logger.i(LOG_TAG, "destroy conversation agent id=$conversationId")
        val (agent, statusJob) = stateLock.withLock {
            val removedAgent = activeAgents.remove(conversationId)
            val removedJob = statusTrackingJobs.remove(conversationId)
            trackedAgentIds.remove(conversationId)
            lastAccessed.remove(conversationId)
            removedAgent to removedJob
        }
        statusJob?.cancel()
        _activeStates.update { current -> current - conversationId }

        agent?.let {
            it.stop()
            it.release()
        }

        if (_mainFlow.value === agent) {
            startNewConversation()
        }
    }

    private val trimMutex = Mutex()

    private suspend fun trimIdleBackgroundAgents() {
        trimMutex.withLock {
            val currentMainId = _mainFlow.value.conversation.value.id?.value
            val evicted = stateLock.withLock {
                val idleBackgroundCandidates = activeAgents.entries
                    .filter { (id, agent) ->
                        id != currentMainId && agent.status.value is AgentState.Idle
                    }
                    .sortedWith(compareBy { (id, _) -> lastAccessed[id] })

                val excessCount = idleBackgroundCandidates.size - MAX_IDLE_BACKGROUND_AGENTS
                if (excessCount <= 0) {
                    emptyList()
                } else {
                    idleBackgroundCandidates.take(excessCount).map { (id, agent) ->
                        activeAgents.remove(id)
                        val statusJob = statusTrackingJobs.remove(id)
                        trackedAgentIds.remove(id)
                        lastAccessed.remove(id)
                        Triple(id, agent, statusJob)
                    }
                }
            }
            evicted.forEach { (id, agent, statusJob) ->
                Logger.i(LOG_TAG, "evicting idle background agent id=$id")
                statusJob?.cancel()
                _activeStates.update { it - id }
                agent.release()
            }
        }
    }

    private fun registerActiveAgent(id: String, agent: Agent) {
        val job = stateLock.withLock {
            activeAgents[id] = agent
            lastAccessed[id] = TimeSource.Monotonic.markNow()
            if (!trackedAgentIds.add(id)) {
                null
            } else {
                scope.launch(start = CoroutineStart.LAZY) {
                    agent.status.collect { state ->
                        _activeStates.update { current ->
                            current + (id to state)
                        }
                        if (state is AgentState.Idle) {
                            trimIdleBackgroundAgents()
                        }
                    }
                }.also { statusTrackingJobs[id] = it }
            }
        } ?: return
        job.start()
    }

    private fun createPersistentAgent(onJobCreated: ((Job) -> Unit)? = null): Agent {
        val agent = AgentImpl(
            engine = AgentSessionEngine(),
            isPersistent = true,
        )
        val job = scope.launch {
            val conv = agent.conversation.first { !it.id?.value.isNullOrBlank() }
            val id = conv.id?.value
            if (!id.isNullOrBlank()) {
                registerActiveAgent(id, agent)
            }
        }
        onJobCreated?.invoke(job)
        return agent
    }
}
