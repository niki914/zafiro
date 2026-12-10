package com.niki914.okia

import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.RealConversation
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.error.CallbackException
import com.niki914.okia.event.StopCause
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.loop.LoopOptions
import com.niki914.okia.loop.LoopRequest
import com.niki914.okia.loop.TurnResult
import com.niki914.okia.mcp.McpDiscovery
import com.niki914.okia.mcp.McpDiscoverySnapshot
import com.niki914.okia.mcp.McpRefreshResult
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.tooling.ToolRegistry
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.okia.transport.OkHttpEngine
import com.niki914.okia.util.runCatchingCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@OptIn(ExperimentalUuidApi::class)
internal class RealOkia(
    private val dependencies: OkiaDependencies,
    restore: SessionSnapshot?,
    // WHY: named differently from the config property so by-lazy lambdas capture the mutable field rather than the constructor parameter.
    initialConfig: OkiaConfig,
    private val turnScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) : Okia {

    private val tree = RealConversation(
        id = restore?.id ?: Uuid.random().toString(),
        initialEntries = restore?.entries ?: emptyList(),
        initialLeafId = restore?.leafId
    )

    private val conversationFlow = MutableStateFlow(tree.toSnapshot())
    override val conversation: StateFlow<Conversation> = conversationFlow

    private val eventsFlow = MutableSharedFlow<TurnEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<TurnEvent> = eventsFlow

    @Volatile
    private var config: OkiaConfig = initialConfig

    @Volatile
    private var closed: Boolean = false

    // WHY: @Volatile immutable handle replaced atomically so lock-free readers observe a consistent turn snapshot.
    @Volatile
    private var activeTurn: ActiveTurn? = null

    // WHY: mutated only inside the active turn coroutine; cleared on commit before appearing in history.
    private var live: AssistantMessage? = null

    // WHY: OkHttpEngine relies on idle connection pool eviction with no explicit close; proxy updates apply per request in buildLoopRequest.
    private val defaultEngine by lazy { OkHttpEngine(proxyUrl = config.proxy) }

    private val defaultRegistry = DefaultToolRegistry()

    private fun effectiveRegistry(cfg: OkiaConfig): ToolRegistry =
        cfg.toolRegistry ?: defaultRegistry

    private val mcpDiscovery by lazy {
        McpDiscovery(
            client = dependencies.mcpClient,
            servers = { config.mcpServers },
            registry = { effectiveRegistry(config) },
            imageSaver = config.imageSaver,
            exposure = { config.mcpToolExposure }
        )
    }

    private val mutex = Mutex()

    override suspend fun send(
        text: String,
        images: List<ContentBlock.Image>,
        options: TurnOptions?,
        onEvent: suspend (TurnEvent) -> Unit
    ): TurnResult {
        // WHY: validate, append User message, launch loop, and set activeTurn inside one mutex lock so callers cannot interleave.
        val turnJob: Deferred<TurnResult>
        mutex.withLock {
            check(!closed) { "Okia is closed" }
            check(activeTurn == null) { "another turn is already active" }
            val userBlocks = buildList {
                if (text.isNotBlank()) add(ContentBlock.Text(text))
                addAll(images)
            }
            val turnStartEntry = tree.append(Message.User(userBlocks))
            publish()

            val request = buildLoopRequest(text, options)
            val job = turnScope.async {
                dependencies.agentLoop.run(request) { event -> handleEvent(event, onEvent) }
            }
            activeTurn = ActiveTurn(job = job, startEntryId = turnStartEntry.id)
            turnJob = job
        }

        return try {
            turnJob.await()
        } catch (e: CancellationException) {
            val cause = activeTurn?.stopCause
            if (cause == null) {
                // WHY: external cancellation mirrors stop() inside NonCancellable and awaits cancelAndJoin before finally clears activeTurn.
                withContext(NonCancellable) {
                    killDispatchedTools(activeTurn?.startEntryId)
                    turnJob.cancelAndJoin()
                }
                throw e
            }
            val message = lastAssistantMessage() ?: AssistantMessage(emptyList())
            handleEvent(TurnEvent.TurnAborted(message, cause), onEvent)
            TurnResult.Aborted(cause)
        } finally {
            // WHY: clear activeTurn only after terminal event dispatch so a new turn cannot start while live=null cleanup is still running.
            activeTurn = null
        }
    }

    override suspend fun stop() {
        // WHY: check job.isActive and set stopCause atomically so a stop() after natural completion does not leak stopCause.
        val turn = mutex.withLock {
            val t = activeTurn
            if (t == null || !t.job.isActive || t.stopCause != null) null
            else {
                activeTurn = t.copy(stopCause = StopCause.UserStop)
                t
            }
        } ?: return
        // WHY: kill tool resources before cancelling the job because blocking tools ignore coroutine cancellation.
        killDispatchedTools(turn.startEntryId)
        turn.job.cancelAndJoin()
    }

    override suspend fun append(message: Message): ConversationEntry = mutex.withLock {
        check(!closed) { "Okia is closed" }
        check(activeTurn == null) { "cannot append during active turn" }
        val entry = tree.append(message)
        publish()
        entry
    }

    override suspend fun rewind(entryId: String) {
        mutex.withLock {
            check(!closed) { "Okia is closed" }
            check(activeTurn == null) { "cannot rewind during active turn" }
            tree.rewind(entryId)
            publish()
        }
    }

    override suspend fun export(): SessionSnapshot {
        mutex.withLock {
            check(!closed) { "Okia is closed" }
            check(activeTurn == null) { "cannot export during active turn" }
            return SessionSnapshot(
                id = tree.id,
                leafId = tree.leafId,
                version = 1,
                entries = tree.entries
            )
        }
    }

    override suspend fun update(block: OkiaConfig.Builder.() -> Unit) {
        mutex.withLock {
            check(!closed) { "Okia is closed" }
            check(activeTurn == null) { "cannot update during active turn" }
            config = OkiaConfig.Builder().copyFrom(config).apply(block).build()
        }
    }

    override suspend fun config(): OkiaConfig = config

    override suspend fun refreshMcpTools(): McpRefreshResult {
        // WHY: intentionally bypasses facade mutex; McpDiscovery has its own synchronization and its state is independent of the conversation tree.
        check(!closed) { "Okia is closed" }
        return mcpDiscovery.refresh()
    }

    // WHY: read-only snapshot bypasses facade mutex because discovery state is independent of the conversation tree.
    override suspend fun getMcpDiscoverySnapshot(): McpDiscoverySnapshot {
        check(!closed) { "Okia is closed" }
        return mcpDiscovery.current()
    }

    override suspend fun close() {
        mutex.withLock {
            check(!closed) { "Okia is already closed" }
            check(activeTurn == null) { "cannot close during active turn" }
            closed = true
        }
        turnScope.cancel()
    }

    private fun buildLoopRequest(text: String, options: TurnOptions?): LoopRequest {
        val cfg = config
        val engine = cfg.httpEngine ?: defaultEngine.also { it.updateProxy(cfg.proxy) }
        val snapshot = RequestSnapshot(
            endpoint = cfg.endpoint,
            apiKey = cfg.apiKey,
            model = options?.model ?: cfg.model,
            systemPrompt = options?.systemPrompt,
            temperature = options?.temperature ?: cfg.temperature,
            maxTokens = options?.maxTokens ?: cfg.maxTokens,
            headers = cfg.headers,
            timeouts = HttpTimeouts(
                connectMs = cfg.connectTimeoutSeconds * 1000,
                readMs = cfg.readTimeoutSeconds * 1000,
                writeMs = cfg.writeTimeoutSeconds * 1000
            ),
            // WHY: initial tool snapshot only; RealAgentLoop refreshes tools from toolRegistry before each request.
            tools = effectiveRegistry(cfg).snapshot().map { it.descriptor },
            supportsImages = cfg.supportsImages,
            imageLoader = cfg.imageLoader,
            thinkingLevel = cfg.thinkingLevel
        )
        return LoopRequest(
            snapshot = snapshot,
            history = tree.history,
            input = text,
            options = options?.loopOptions ?: LoopOptions(),
            idleTimeoutSeconds = cfg.idleTimeoutSeconds,
            toolRegistry = effectiveRegistry(cfg),
            protocolMapper = dependencies.protocolMapper,
            hooks = cfg.hooks,
            httpEngine = engine,
            retryPolicy = cfg.retryPolicy,
            repetitionConfig = cfg.repetitionConfig,
            requestLogger = cfg.requestLogger,
            onCommit = { messages ->
                tree.appendAll(messages)
                live = null
                publish()
            }
        )
    }

    // WHY: update live, publish StateFlow, and invoke onEvent synchronously in order so conflated observers stay consistent with events.
    private suspend fun handleEvent(event: TurnEvent, onEvent: suspend (TurnEvent) -> Unit) {
        when (event) {
            is TurnEvent.TextStarted -> live = event.partial
            is TurnEvent.TextDelta -> live = event.partial
            is TurnEvent.TextEnded -> live = event.partial
            is TurnEvent.ThinkingStarted -> live = event.partial
            is TurnEvent.ThinkingDelta -> live = event.partial
            is TurnEvent.ThinkingEnded -> live = event.partial
            is TurnEvent.ToolCallStarted -> live = event.partial
            is TurnEvent.ToolCallDelta -> live = event.partial
            is TurnEvent.ToolCallReady -> live = event.partial
            is TurnEvent.ToolRunning -> live = event.partial
            is TurnEvent.ToolSucceeded -> live = event.partial
            is TurnEvent.ToolFailed -> live = event.partial
            is TurnEvent.TurnStarted -> Unit
            is TurnEvent.RetryScheduled -> Unit
            is TurnEvent.TurnCompleted,
            is TurnEvent.TurnFailed,
            is TurnEvent.TurnAborted,
            is TurnEvent.TurnIdleTimeout -> live = null
        }
        publish()
        runCatchingCancellable {
            onEvent(event)
        }.getOrElse { e ->
            // WHY: wrap caller callback failures in CallbackException so the loop treats them as non-retryable.
            throw CallbackException(e)
        }
        eventsFlow.emit(event)
    }

    private fun publish() {
        conversationFlow.value = tree.toSnapshot(live)
    }

    // WHY: catch all exceptions including CancellationException so every hook's beforeStop runs during kill.
    private suspend fun killDispatchedTools(startEntryId: String?) {
        val calls = startEntryId?.let { tree.assistantToolCallsSince(it) } ?: emptyList()
        for (hook in config.hooks) {
            try {
                hook.beforeStop(calls)
            } catch (e: Exception) { // githooks:ignore bare-catch
            }
        }
    }

    private fun lastAssistantMessage(): AssistantMessage? =
        tree.history.asReversed().filterIsInstance<Message.Assistant>().firstOrNull()?.message
}

private data class ActiveTurn(
    val job: Deferred<TurnResult>,
    val startEntryId: String?,
    val stopCause: StopCause? = null
)
