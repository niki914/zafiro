// githooks:ignore-file file-token-limit
package com.niki914.zafiro.business.agent

import com.niki914.logging.Logger
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.contextTokens
import com.niki914.xsettings.XSettings
import com.niki914.zafiro.api.Agent
import com.niki914.zafiro.api.Approver
import com.niki914.zafiro.api.TurnStart
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.ContextUsage
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.api.model.Draft
import com.niki914.zafiro.api.model.DraftImage
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.SteeringMessage
import com.niki914.zafiro.api.model.TurnBlock
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.api.model.isRunning
import com.niki914.zafiro.api.telemetry.Metrics
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.chat.AgentSessionEngine
import com.niki914.zafiro.chat.LlmErrorCode
import com.niki914.zafiro.chat.LlmStreamEvent
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import com.niki914.okia.conversation.Conversation as OkiaConversation

class AgentImpl(
    val engine: AgentSessionEngine = AgentSessionEngine(),
    val isPersistent: Boolean = true,
) : Agent {

    init {
        engine.conversationIdProvider = { conversationFlow.value.id?.value }
    }

    private val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Logger.e(LOG_TAG, "Uncaught exception in Agent scope: ${throwable.message}", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + coroutineExceptionHandler)

    private fun store(): ConversationStore = requireService()

    private companion object {
        const val LOG_TAG = "niki914_zafiro_AgentImpl"
        const val STATUS_TEXT_THROTTLE_MS = 250L
        const val USER_IMAGE_MIME = "image/jpeg"
    }

    private val draftFlow = MutableStateFlow(Draft())
    private val steeringFlow = MutableStateFlow<SteeringMessage?>(null)
    private val conversationFlow = MutableStateFlow(Conversation())
    @Volatile private var engineState: AgentState = AgentState.Idle()
    @Volatile private var pendingApproval: ApprovalRequest? = null
    private val combinedStatus = MutableStateFlow<AgentState>(AgentState.Idle())

    private val roundActive = MutableStateFlow(false)
    internal val isRoundActive: Boolean get() = roundActive.value
    private var streamJob: Job? = null
    private var roundToken = 0
    private var roundEndedReportedToken = 0
    private var isCompactRound = false
    private var turnToolCount = 0
    private var turnHasThinking = false
    private var turnHasUsage = false
    private var turnStartedAtMark: TimeMark? = null
    private var turnSourceForTelemetry = "chat"
    private var turnFirstTokenReported = false
    private var lastStatusEmitMark: TimeMark? = null

    private var reduced = Reduced(Conversation())
    private var reducedStatus = AgentStateReducer.reset()

    override val conversation: StateFlow<Conversation> = conversationFlow.asStateFlow()
    override val draft: StateFlow<Draft> = draftFlow.asStateFlow()
    override val steering: StateFlow<SteeringMessage?> = steeringFlow.asStateFlow()

    override val contextUsage: StateFlow<ContextUsage?> =
        combine(conversationFlow, engine.contextWindowTokens) { conversation, windowTokens ->
            conversation.contextTokens?.let { usedTokens ->
                ContextUsage(usedTokens = usedTokens, windowTokens = windowTokens)
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    override val status: StateFlow<AgentState> = combinedStatus.asStateFlow()

    // WHY: status must be synchronously readable immediately after stream()/stop() mutate it; a derived StateFlow (combine+stateIn) lags the mutation and stale reads race with consumers.
    private fun syncStatus() {
        combinedStatus.value =
            pendingApproval?.let { AgentState.WaitingApproval(it) } ?: engineState
    }

    private fun setEngineState(state: AgentState) {
        engineState = state
        syncStatus()
    }

    private val approvalMutex = Mutex()

    init {
        engine.agentControlProvider = { this }
        engine.steeringDrainProvider = { drainSteeringForLoop() }
        scope.launch {
            draftFlow.collect { draft ->
                for (pending in draft.images.filterIsInstance<DraftImage.Pending>()) ingest(pending)
            }
        }
        if (isPersistent) {
            findService<ConversationStore>()?.track(
                agentScope = scope,
                source = engine.currentConversation,
                status = status,
                conversationId = { conversation.value.id?.value },
            )
        }
    }

    override fun updateDraft(transform: (Draft) -> Draft) {
        draftFlow.value = transform(draftFlow.value)
    }

    override fun clearDraft() {
        draftFlow.value = Draft()
    }

    override fun enqueueSteering(): Boolean {
        if (!roundActive.value || isCompactRound || engineState is AgentState.Stopping) return false
        val draft = draftFlow.value
        if (draft.text.isBlank() && draft.images.isEmpty() && draft.files.isEmpty()) {
            return false
        }
        val images = draft.images.mapNotNull { image ->
            when (image) {
                is DraftImage.Pending -> null
                is DraftImage.Ready -> image.attachment
            }
        }
        val incoming = SteeringMessage(
            text = draft.text,
            images = images,
            files = draft.files,
        )
        if (incoming.isEmpty) return false
        steeringFlow.update { existing -> existing?.append(incoming) ?: incoming }
        draftFlow.value = Draft()
        // WHY: if the active round finished concurrently right before steeringFlow updated, drain and launch immediately so the message is not stranded.
        if (!roundActive.value && engineState !is AgentState.Stopping) {
            val stranded = steeringFlow.getAndUpdate { null }?.takeIf { it.isNotEmpty }
            if (stranded != null && roundActive.compareAndSet(expect = false, update = true)) {
                launchTurnInternal(
                    query = stranded.text,
                    images = stranded.images,
                    files = stranded.files,
                    source = turnSourceForTelemetry,
                )
            }
        }
        return true
    }

    override fun clearSteering(): SteeringMessage? =
        steeringFlow.getAndUpdate { null }?.takeIf { it.isNotEmpty }

    private fun drainSteeringForLoop(): SteeringMessage? {
        if (!roundActive.value || engineState is AgentState.Stopping) return null
        return steeringFlow.getAndUpdate { null }?.takeIf { it.isNotEmpty }
    }

    override fun warmup() {
        scope.launch {
            runCatchingCancellable {
                engine.warmup()
            }.onFailure { throwable ->
                Logger.d(LOG_TAG, "agent warmup skipped: ${throwable.message}")
            }
        }
    }

    override fun stream(): TurnStart = stream("chat")

    override fun stream(source: String): TurnStart {
        val draft = draftFlow.value
        if (draft.text.isBlank() && draft.images.isEmpty() && draft.files.isEmpty()) {
            return TurnStart.DraftEmpty
        }
        if (!roundActive.compareAndSet(expect = false, update = true)) return TurnStart.Busy

        val query = draft.text
        val isCompactCommand = draft.images.isEmpty() &&
            draft.files.isEmpty() &&
            query.trim().equals("/compact", ignoreCase = true)

        if (isCompactCommand) {
            isCompactRound = true
            draftFlow.value = Draft()
            val token = ++roundToken
            reducedStatus = AgentStateReducer.startRound()
            emitStatus(reducedStatus.status)
            val previousConversation = conversationFlow.value
            foldWith(ConversationReducer.addCompactingDivider(previousConversation))
            streamJob = scope.launch {
                try {
                    runCatchingCancellable {
                        ensureConversation(query, source)
                        val compacted = engine.compact(force = true)
                        if (compacted) {
                            Metrics.chatCompact("manual")
                            foldWith(ConversationReducer.markCompacted(conversationFlow.value))
                        } else {
                            foldWith(Reduced(previousConversation))
                        }
                    }.onFailure { throwable ->
                        foldWith(Reduced(previousConversation))
                        Logger.e(LOG_TAG, "compact round failed", throwable)
                    }
                } catch (e: CancellationException) {
                    foldWith(Reduced(previousConversation))
                    throw e
                } finally {
                    if (roundToken == token) {
                        isCompactRound = false
                    }
                    if (roundToken == token && engineState !is AgentState.Stopping) {
                        reducedStatus = AgentStateReducer.reset()
                        emitStatus(reducedStatus.status)
                        streamJob = null
                        roundActive.value = false
                    }
                }
            }
            return TurnStart.Started
        }

        val images = draft.images.mapNotNull { image ->
            when (image) {
                is DraftImage.Pending -> null
                is DraftImage.Ready -> image.attachment
            }
        }
        val files = draft.files
        val hadPendingImages = draft.images.isNotEmpty()
        draftFlow.value = Draft()
        launchTurnInternal(
            query = query,
            images = images,
            files = files,
            source = source,
            hadDraftImages = hadPendingImages,
        )
        return TurnStart.Started
    }

    private fun launchTurnInternal(
        query: String,
        images: List<Attachment>,
        files: List<FileRef>,
        source: String,
        hadDraftImages: Boolean = images.isNotEmpty(),
    ) {
        isCompactRound = false
        turnToolCount = 0
        turnHasThinking = false
        turnHasUsage = false
        turnFirstTokenReported = false
        turnStartedAtMark = null
        turnSourceForTelemetry = source

        val contentImages = images.map {
            ContentBlock.Image(it.path, it.mimeType ?: USER_IMAGE_MIME)
        }
        val hasText = query.isNotBlank()
        val hasImages = images.isNotEmpty() || hadDraftImages
        val hasFiles = files.isNotEmpty()
        val modality = when {
            listOf(hasText, hasImages, hasFiles).count { it } > 1 -> "mixed"
            hasImages -> "image"
            hasFiles -> "file"
            else -> "text"
        }
        reducedStatus = AgentStateReducer.startRound()
        emitStatus(reducedStatus.status)
        foldWith(ConversationReducer.startTurn(conversationFlow.value, query, images, files))
        Metrics.chatTurnStart(modality)

        val token = ++roundToken
        streamJob = scope.launch {
            try {
                runCatchingCancellable {
                    val conversationId = ensureConversation(query, source)
                    Logger.i(
                        LOG_TAG,
                        "round started conversationId=${conversationId.value} queryLength=${query.length}"
                    )
                    engine.stream(query = query, images = contentImages, files = files)
                        .collect { event ->
                            fold(event)
                        }
                }.onFailure { throwable ->
                    Logger.e(
                        LOG_TAG,
                        "round failed errorType=${throwable::class.simpleName} message=${throwable.message}"
                    )
                    val message = throwable.message?.trim()?.takeIf(String::isNotEmpty)
                    if (message != null) fold(LlmStreamEvent.Error(message = message))
                    else {
                        reducedStatus = AgentStateReducer.interrupt(reducedStatus)
                        emitStatus(reducedStatus.status)
                        notifyTurnEnd(token, "error_unknown")
                    }
                }
            } finally {
                onRoundFinished(token)
            }
        }
    }

    private fun onRoundFinished(token: Int) {
        if (roundToken != token || engineState is AgentState.Stopping) return
        if (reducedStatus.status.isRunning) {
            reducedStatus = AgentStateReducer.interrupt(reducedStatus)
            emitStatus(reducedStatus.status)
            streamJob = null
            roundActive.value = false
            return
        }
        val completedNormally =
            (reducedStatus.status as? AgentState.Idle)?.lastOutcome == TurnOutcome.Completed
        if (completedNormally) {
            val pending = steeringFlow.getAndUpdate { null }?.takeIf { it.isNotEmpty }
            if (pending != null) {
                launchTurnInternal(
                    query = pending.text,
                    images = pending.images,
                    files = pending.files,
                    source = turnSourceForTelemetry,
                )
                return
            }
        }
        if (engineState != reducedStatus.status) {
            emitStatus(reducedStatus.status)
        }
        streamJob = null
        roundActive.value = false
    }

    override fun stop() {
        if (!roundActive.value || engineState is AgentState.Stopping) return
        if (!isCompactRound) {
            notifyTurnEnd(roundToken, stopTurnStatus())
        }

        activeApproval?.result?.complete(ApprovalDecision.Deny)

        // WHY: must update reduced (not only conversationFlow) so subsequent fold() calls do not overwrite interrupted tool blocks with stale snapshots.
        foldWith(reduced.copy(conversation = ConversationReducer.interrupt(reduced.conversation)))
        reducedStatus = AgentStateReducer.stopping(reducedStatus)
        emitStatus(reducedStatus.status)

        val currentJob = streamJob
        val token = roundToken
        scope.launch {
            try {
                engine.stopCurrentRound()
                currentJob?.cancelAndJoin()
            } finally {
                if (roundToken == token) {
                    reducedStatus = AgentStateReducer.interrupt(reducedStatus)
                    emitStatus(reducedStatus.status)
                    streamJob = null
                    roundActive.value = false
                }
            }
        }
    }

    override fun discard() {
        releaseRound()
        engine.bindConfig("")
        reduced = Reduced(Conversation())
        conversationFlow.value = Conversation()
        draftFlow.value = Draft()
        steeringFlow.value = null
        reducedStatus = AgentStateReducer.reset()
        emitStatus(reducedStatus.status)
        scope.launch {
            runCatchingCancellable {
                engine.stopCurrentRound()
                engine.resetConversation()
            }.onFailure { t ->
                Logger.w(LOG_TAG, "discard cleanup failed: ${t.message}", t)
            }
        }
    }

    override fun release() {
        releaseRound()
        engine.bindConfig("")
        reduced = Reduced(Conversation())
        conversationFlow.value = Conversation()
        draftFlow.value = Draft()
        steeringFlow.value = null
        reducedStatus = AgentStateReducer.reset()
        emitStatus(reducedStatus.status)
        val cleanupScope = CoroutineScope(SupervisorJob() + agentIoDispatcher)
        cleanupScope.launch {
            runCatchingCancellable {
                engine.stopCurrentRound()
                engine.closeSession()
            }.onFailure { t ->
                Logger.w(LOG_TAG, "release session cleanup failed", t)
            }
        }
        scope.cancel()
    }

    override fun bindConfig(configId: String) {
        engine.bindConfig(configId)
    }

    override suspend fun load(id: ConversationId) {
        releaseRound()
        steeringFlow.value = null
        reducedStatus = AgentStateReducer.reset()
        emitStatus(reducedStatus.status)
        engine.stopCurrentRound()
        if (!isPersistent) return
        val stored = store().load(id)
        if (stored == null) {
            Logger.w(LOG_TAG, "load skipped notFound id=${id.value}")
            return
        }
        engine.bindConfig(stored.configId)
        engine.openSession(stored.snapshot)
        store().setLastOpened(id)
        reduced = Reduced(stored.conversation.copy(id = id))
        conversationFlow.value = stored.conversation.copy(id = id)
        Logger.i(LOG_TAG, "loaded id=${id.value} turns=${stored.conversation.turns.size}")
    }

    private val approversLock = AgentLock()
    private val approvers = mutableListOf<Approver>()

    private class ActiveApproval(
        val request: ApprovalRequest,
        val result: CompletableDeferred<ApprovalDecision>,
        val scope: CoroutineScope,
        private val onSettled: (ApprovalDecision) -> Unit,
    ) {
        private val lock = AgentLock()
        private val jobs = mutableMapOf<Approver, Job>()
        private val decisions = mutableMapOf<Approver, ApprovalDecision>()

        fun attach(approver: Approver) {
            val job = lock.withLock {
                if (jobs.containsKey(approver)) {
                    null
                } else {
                    scope.launch(start = CoroutineStart.LAZY) {
                        runCatchingCancellable {
                            val decision = approver.decide(request)
                            if (decision != ApprovalDecision.Abstain) {
                                lock.withLock { decisions[approver] = decision }
                                if (result.complete(decision)) {
                                    Metrics.approvalDecision(
                                        if (decision == ApprovalDecision.Allow) "allow" else "deny"
                                    )
                                    onSettled(decision)
                                }
                            } else {
                                val allAbstained = lock.withLock {
                                    decisions[approver] = ApprovalDecision.Abstain
                                    isAllAbstainedLocked()
                                }
                                if (allAbstained && result.complete(ApprovalDecision.Deny)) {
                                    Metrics.approvalDecision("abstain")
                                }
                            }
                        }.onFailure {
                            val allAbstained = lock.withLock {
                                decisions[approver] = ApprovalDecision.Abstain
                                isAllAbstainedLocked()
                            }
                            if (allAbstained && result.complete(ApprovalDecision.Deny)) {
                                Metrics.approvalDecision("abstain")
                            }
                        }
                    }.also { jobs[approver] = it }
                }
            } ?: return
            job.start()
        }

        fun detach(approver: Approver) {
            val removed = lock.withLock {
                decisions.remove(approver)
                jobs.remove(approver)
            }
            removed?.cancel()
        }

        fun cancelAll() {
            val snapshot = lock.withLock { jobs.values.toList() }
            snapshot.forEach { it.cancel() }
        }

        private fun isAllAbstainedLocked(): Boolean =
            jobs.isNotEmpty() && jobs.keys.all { decisions[it] == ApprovalDecision.Abstain } && !result.isCompleted
    }

    @Volatile
    private var activeApproval: ActiveApproval? = null

    override fun addApprover(approver: Approver) {
        approversLock.withLock {
            if (!approvers.contains(approver)) {
                approvers.add(approver)
            }
        }
        activeApproval?.attach(approver)
    }

    override fun removeApprover(approver: Approver) {
        approversLock.withLock {
            approvers.remove(approver)
        }
        activeApproval?.detach(approver)
    }

    // WHY: only stop the round on explicit ToolExecution denial when stopRoundOnCommandDeny is enabled; abstention-derived denials or missing config continue.
    private fun stopRoundAfterDeniedCommand(
        decision: ApprovalDecision,
        request: ApprovalRequest,
    ) {
        if (decision != ApprovalDecision.Deny) return
        if (request !is ApprovalRequest.ToolExecution) return
        if (findService<XSettings>()?.stopRoundOnCommandDeny?.value != true) return
        stop()
    }

    override suspend fun decideApproval(request: ApprovalRequest): ApprovalDecision =
        approvalMutex.withLock {
            coroutineScope {
                val deferred = CompletableDeferred<ApprovalDecision>()
                val approval = ActiveApproval(request, deferred, this) { decision ->
                    stopRoundAfterDeniedCommand(decision, request)
                }
                activeApproval = approval
                pendingApproval = request
                syncStatus()

                val snapshot = approversLock.withLock { approvers.toList() }
                snapshot.forEach { approval.attach(it) }

                try {
                    deferred.await()
                } finally {
                    pendingApproval = null
                    syncStatus()
                    activeApproval = null
                    approval.cancelAll()
                }
            }
        }

    internal fun clearForTest() {
        releaseRound()
        approversLock.withLock { approvers.clear() }
        activeApproval = null
        pendingApproval = null
        reduced = Reduced(Conversation())
        conversationFlow.value = Conversation()
        draftFlow.value = Draft()
        steeringFlow.value = null
        reducedStatus = AgentStateReducer.reset()
        setEngineState(reducedStatus.status)
        lastStatusEmitMark = null
        engine.bindConfig("")
    }

    // WHY: advancing roundToken invalidates the previous round's finally block so it cannot clobber the new round.
    private fun releaseRound() {
        if (roundActive.value && !isCompactRound) {
            notifyTurnEnd(roundToken, stopTurnStatus())
        }
        isCompactRound = false
        roundToken++
        roundActive.value = false
        activeApproval?.result?.complete(ApprovalDecision.Deny)
        streamJob?.cancel()
        streamJob = null
    }

    private suspend fun ensureConversation(firstUserInput: String, source: String): ConversationId {
        conversationFlow.value.id?.let { return it }
        val sessionId = ConversationId(engine.ensureSession())
        var created = false
        if (isPersistent) {
            if (store().exists(sessionId)) {
                Logger.i(LOG_TAG, "conversation reused id=${sessionId.value}")
            } else {
                store().create(sessionId, firstUserInput, engine.boundConfigId)
                Logger.i(LOG_TAG, "conversation created id=${sessionId.value}")
                created = true
            }
            store().setLastOpened(sessionId)
        } else {
            created = true
        }
        if (created) {
            Metrics.conversationCreate(source)
        }
        applySessionId(sessionId)
        return sessionId
    }

    internal fun applySessionId(sessionId: ConversationId) {
        reduced = reduced.copy(conversation = reduced.conversation.copy(id = sessionId))
        conversationFlow.value = reduced.conversation
    }

    private fun fold(event: LlmStreamEvent) {
        var next = ConversationReducer.reduce(reduced, event)
        // WHY: usage only changes when a segment commits, which is observable at tool events (commit precedes tool execution) and terminal events; gating on them mirrors the latest segment mid-turn without scanning history on every delta, and the equality check skips redundant copies within the same segment.
        if (
            event is LlmStreamEvent.ToolRunning ||
            event is LlmStreamEvent.ToolSucceeded ||
            event is LlmStreamEvent.ToolFailed ||
            event is LlmStreamEvent.Completed ||
            event is LlmStreamEvent.Error
        ) {
            val latestSegmentTokens = contextTokensOf(engine.currentConversation.value)
            if (latestSegmentTokens != null && latestSegmentTokens != next.conversation.contextTokens) {
                next = next.copy(
                    conversation = next.conversation.copy(contextTokens = latestSegmentTokens),
                )
            }
        }
        foldWith(next)
        reducedStatus = AgentStateReducer.reduce(reducedStatus, event)
        publishStatus(reducedStatus.status, event)

        when (event) {
            is LlmStreamEvent.RoundStarted -> {
                turnStartedAtMark = TimeSource.Monotonic.markNow()
            }
            is LlmStreamEvent.ThinkingStarted -> {
                turnHasThinking = true
                reportFirstContentForTelemetry()
            }
            is LlmStreamEvent.ThinkingEnded -> {
                turnHasThinking = true
            }
            is LlmStreamEvent.TextDelta, is LlmStreamEvent.ToolPending -> {
                reportFirstContentForTelemetry()
            }
            is LlmStreamEvent.Retrying -> {
                Metrics.llmRetry()
            }
            is LlmStreamEvent.ToolSucceeded -> {
                turnToolCount++
                Metrics.toolCall(engine.classifyToolForTelemetry(event.call.name))
            }
            is LlmStreamEvent.ToolFailed -> {
                if (engineState !is AgentState.Stopping) {
                    turnToolCount++
                    Metrics.toolFail(engine.classifyToolForTelemetry(event.call.name))
                }
            }
            LlmStreamEvent.Completed -> {
                turnHasUsage = true
                if (engineState !is AgentState.Stopping) {
                    notifyTurnEnd(roundToken, "success")
                }
            }
            is LlmStreamEvent.Error -> {
                if (event.code == LlmErrorCode.OutputTruncated) {
                    turnHasUsage = true
                }
                if (engineState !is AgentState.Stopping) {
                    notifyTurnEnd(roundToken, errorStatusOf(event.code))
                }
            }
            else -> Unit
        }
    }

    private fun reportFirstContentForTelemetry() {
        val started = turnStartedAtMark ?: return
        if (turnFirstTokenReported) return
        turnFirstTokenReported = true
        Metrics.llmFirstToken(
            turnSourceForTelemetry,
            started.elapsedNow().inWholeMilliseconds,
        )
    }

    private fun stopTurnStatus(): String {
        val hadTool = turnToolCount > 0 ||
            pendingApproval != null ||
            reduced.conversation.turns.lastOrNull()?.blocks?.any { it is TurnBlock.Tool } == true
        return if (hadTool) "stopped_tool" else "stopped_chat"
    }

    private fun errorStatusOf(code: LlmErrorCode?): String = when (code) {
        LlmErrorCode.ConfigRequired -> "error_config_required"
        LlmErrorCode.Auth -> "error_auth"
        LlmErrorCode.Quota -> "error_quota"
        LlmErrorCode.RateLimit -> "error_rate_limit"
        LlmErrorCode.Overloaded -> "error_overloaded"
        LlmErrorCode.Transport -> "error_transport"
        LlmErrorCode.Parse -> "error_parse"
        LlmErrorCode.RetryExhausted -> "error_retry_exhausted"
        LlmErrorCode.HookFailed -> "error_hook_failed"
        LlmErrorCode.ToolExecutionFailed -> "error_tool_execution_failed"
        LlmErrorCode.IdleTimeout -> "error_idle_timeout"
        LlmErrorCode.OutputTruncated -> "error_output_truncated"
        LlmErrorCode.Repetition -> "error_repetition"
        LlmErrorCode.TurnConflict -> "error_turn_conflict"
        null -> "error_unknown"
    }

    private fun notifyTurnEnd(token: Int, status: String) {
        if (roundEndedReportedToken == token) return
        roundEndedReportedToken = token
        Metrics.chatTurnEnd(status)
        engine.activeModel.value?.let { Metrics.modelTurn(it) }
        if (turnHasThinking) {
            Metrics.thinkingTurn()
        }
        val blockToolCount = reduced.conversation.turns.lastOrNull()?.blocks?.count {
            it is TurnBlock.Tool
        } ?: 0
        Metrics.turnDepth(maxOf(turnToolCount, blockToolCount))
        if (turnHasUsage || turnToolCount > 0) {
            contextTokensOf(engine.currentConversation.value)?.let { Metrics.contextBucket(it) }
        }
    }

    private fun contextTokensOf(conversation: OkiaConversation?): Long? {
        conversation?.live?.usage?.contextTokens?.let { return it }
        return conversation?.history?.asReversed()?.firstNotNullOfOrNull { entry ->
            (entry.message as? Message.Assistant)?.message?.usage?.contextTokens
        }
    }

    // WHY: throttling only drops intermediate text updates; state transitions and terminal events emit immediately so StateFlow converges losslessly.
    private fun publishStatus(state: AgentState, event: LlmStreamEvent) {
        // WHY: suppress transient Idle flash when Completed will immediately auto-drain pending steering in onRoundFinished.
        if (
            event is LlmStreamEvent.Completed &&
            steeringFlow.value?.isNotEmpty == true &&
            engineState !is AgentState.Stopping
        ) {
            return
        }
        val direct = when {
            state::class != engineState::class -> true
            event is LlmStreamEvent.Completed || event is LlmStreamEvent.Error -> true
            event is LlmStreamEvent.TextDelta && event.isSegmentStart -> true
            else -> false
        }
        if (direct) {
            setEngineState(state)
            lastStatusEmitMark = TimeSource.Monotonic.markNow()
            return
        }
        if (state is AgentState.Generating || state is AgentState.Thinking) {
            val last = lastStatusEmitMark
            if (last == null || last.elapsedNow().inWholeMilliseconds >= STATUS_TEXT_THROTTLE_MS) {
                setEngineState(state)
                lastStatusEmitMark = TimeSource.Monotonic.markNow()
            }
            return
        }
        setEngineState(state)
        lastStatusEmitMark = TimeSource.Monotonic.markNow()
    }

    private fun emitStatus(state: AgentState) {
        setEngineState(state)
        lastStatusEmitMark = TimeSource.Monotonic.markNow()
    }

    internal fun foldForTest(event: LlmStreamEvent) {
        fold(event)
    }

    private fun foldWith(reduced: Reduced) {
        this.reduced = reduced
        conversationFlow.value = reduced.conversation
    }

    private suspend fun ingest(pending: DraftImage.Pending) {
        val ingested = runCatchingCancellable { engine.ingestUserImage(pending.uri) }.getOrNull()
        updateDraft { current ->
            val rest =
                current.images.filterNot { it is DraftImage.Pending && it.uri == pending.uri }
            val images = if (ingested == null) {
                rest
            } else {
                rest + DraftImage.Ready(
                    Attachment(
                        path = ingested.path,
                        mimeType = USER_IMAGE_MIME
                    )
                )
            }
            current.copy(images = images)
        }
    }
}
