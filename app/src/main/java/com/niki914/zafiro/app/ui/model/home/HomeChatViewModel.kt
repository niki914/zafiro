// githooks:ignore-file file-token-limit
package com.niki914.zafiro.app.ui.model.home

import androidx.lifecycle.viewModelScope
import com.niki914.logging.Logger
import com.niki914.uikit.base.ComposeMVIViewModel
import com.niki914.zafiro.api.Agent
import com.niki914.zafiro.api.AgentManager
import com.niki914.zafiro.api.Approver
import com.niki914.zafiro.api.TurnStart
import com.niki914.zafiro.api.model.AgentState
import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.Conversation
import com.niki914.zafiro.api.model.DraftImage
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.SteeringMessage
import com.niki914.zafiro.api.model.TurnOutcome
import com.niki914.zafiro.api.model.isRunning
import com.niki914.zafiro.api.screen.Screens
import com.niki914.zafiro.api.telemetry.Metrics
import com.niki914.zafiro.app.screen.AppScreens
import com.niki914.zafiro.app.screen.VirtualDisplayCard
import com.niki914.zafiro.app.screen.VirtualDisplayStage
import com.niki914.zafiro.app.conversation.ConversationBranchTree
import com.niki914.zafiro.app.conversation.ConversationFormatter
import com.niki914.zafiro.app.conversation.ForkKind
import com.niki914.zafiro.app.ui.home.composer.suggestion.BuiltinSlashCommand
import com.niki914.zafiro.app.ui.home.composer.suggestion.SlashCategory
import com.niki914.zafiro.app.ui.home.composer.suggestion.SlashSuggestion
import com.niki914.zafiro.app.ui.home.composer.suggestion.SuggestionAction
import com.niki914.zafiro.app.ui.home.composer.suggestion.SuggestionScope
import com.niki914.zafiro.app.ui.home.composer.suggestion.isCjkOrPunctuation
import com.niki914.zafiro.app.ui.model.TextPacer
import com.niki914.zafiro.app.ui.model.summariesOf
import com.niki914.zafiro.business.files.FileAttachResult
import com.niki914.zafiro.business.files.FilesService
import com.niki914.zafiro.repo.LlmConfigsDocument
import com.niki914.zafiro.repo.RuntimeQuickPrompt
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.findService
import com.niki914.zafiro.service.requireService
import com.niki914.zafiro.settings.model.RuntimeSkillMetadata
import kotlinx.coroutines.CancellableContinuation
import com.niki914.zafiro.api.util.Debouncer
import com.niki914.zafiro.api.util.debouncer
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.api.util.tryOrDefault
import com.niki914.zafiro.api.util.tryIgnore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

internal data class HomeChatConfigDependencies(
    val loadConfigs: suspend () -> LlmConfigsDocument,
    val setActiveConfig: suspend (String) -> Unit = { XRepo.llmConfigs.setActive(it) },
    val updateConfigModel: suspend (configId: String, modelId: String) -> Unit = { configId, modelId ->
        XRepo.llmConfigs.updateModel(configId, modelId)
    },
    val updateThinkingLevel: suspend (configId: String, wireValue: String) -> Unit = { configId, wireValue ->
        XRepo.llmConfigs.updateThinkingLevel(configId, wireValue)
    },
    val configsRevisions: Flow<Long> = emptyFlow(),
    val loadSkills: suspend () -> List<RuntimeSkillMetadata> = { emptyList() },
    val skillsRevisions: Flow<Long> = emptyFlow(),
    val loadQuickPrompts: suspend () -> List<RuntimeQuickPrompt> = { emptyList() },
    val quickPromptsRevisions: Flow<Long> = emptyFlow(),
) {
    companion object {
        val Default = HomeChatConfigDependencies(
            loadConfigs = { XRepo.llmConfigs.document() },
            setActiveConfig = { XRepo.llmConfigs.setActive(it) },
            updateConfigModel = { configId, modelId -> XRepo.llmConfigs.updateModel(configId, modelId) },
            updateThinkingLevel = { configId, wireValue -> XRepo.llmConfigs.updateThinkingLevel(configId, wireValue) },
            configsRevisions = XRepo.llmConfigs.revision,
            loadSkills = { XRepo.skills.listEnabled() },
            skillsRevisions = XRepo.skills.revision,
            loadQuickPrompts = { XRepo.quickPrompts.list() },
            quickPromptsRevisions = XRepo.quickPrompts.revision,
        )
    }
}

// WHY: input text is owned by the VM and pushed one-way to Agent.draft to avoid IME reordering; pending images are async-ingested so they are read back from draft.
class HomeChatViewModel internal constructor(
    private val conversations: HomeConversationStore = DefaultHomeConversationStore,
    private val textPacer: TextPacer = TextPacer(),
    // WHY: thinking and text interleave in the stream, so each needs an independent pacer coordinate space.
    private val thinkingPacer: TextPacer = TextPacer(),
    private val configDependencies: HomeChatConfigDependencies = HomeChatConfigDependencies.Default,
) : ComposeMVIViewModel<HomeChatIntent, HomeChatUiState, HomeChatEffect>() {
    private val agentManager: AgentManager get() = requireService()
    private val agent: Agent get() = agentManager.main
    private val files: FilesService get() = requireService()
    private val draftDebouncer: Debouncer = viewModelScope.debouncer(DRAFT_SAVE_DEBOUNCE_MS)
    private var startupRestoreAttempted = false
    private var agentObserveJob: Job? = null
    private var currentBoundAgent: Agent? = null

    private val approvalApprover = ForegroundDialogApprover { pending ->
        updateState { copy(pendingApproval = pending) }
    }

    private var pacedTextBlockId: String? = null
    private var pacedThinkingBlockId: String? = null
    private var conversationBeingLoaded: String? = null
    private var hadLiveSteering: Boolean = false

    init {
        observeAgent()
        restoreStartupState()
        viewModelScope.launch {
            refreshSavedConfigs()
        }
        viewModelScope.launch {
            configDependencies.skillsRevisions.collect {
                refreshSlashSuggestions()
            }
        }
        viewModelScope.launch {
            configDependencies.quickPromptsRevisions.collect {
                refreshSlashSuggestions()
            }
        }
        viewModelScope.launch {
            configDependencies.configsRevisions.collect {
                refreshSavedConfigs()
            }
        }
        observeVirtualDisplay()
    }

    override fun initUiState(): HomeChatUiState = HomeChatUiState()

    override suspend fun handleIntent(intent: HomeChatIntent) {
        when (intent) {
            is HomeChatIntent.InputChanged -> onInputChanged(intent.value)
            HomeChatIntent.Send -> sendCurrentInput()
            HomeChatIntent.Warmup -> agent.warmup()
            is HomeChatIntent.ImageAttached -> attachImage(intent.uri)
            is HomeChatIntent.ImageRemoved -> removeImage(intent.id)
            is HomeChatIntent.FileAttached -> attachFile(intent.uri)
            is HomeChatIntent.FileRemoved -> removeFile(intent.id)
            is HomeChatIntent.CameraCaptured -> attachCameraImage(intent.uri, intent.path)
            HomeChatIntent.StopGenerating -> stopGenerating()
            HomeChatIntent.UndoSteering -> undoSteering()
            HomeChatIntent.DismissSteering -> dismissSteering()
            HomeChatIntent.NewConversation -> startNewConversation()
            is HomeChatIntent.LoadConversation ->
                loadConversation(intent.id, preferLatestBranch = true)
            is HomeChatIntent.ClearUnread -> clearUnread(intent.conversationId)
            is HomeChatIntent.DeleteConversation -> deleteConversationNow(intent.id)
            is HomeChatIntent.ToggleActionKey -> toggleActionKey(intent.key, intent.isExpanded)
            is HomeChatIntent.ToggleActionRow -> toggleActionRow(intent.turnId, intent.source)
            is HomeChatIntent.ReGenerateAt -> reGenerateAt(intent.turnId)
            is HomeChatIntent.SwitchTurnBranch -> switchTurnBranch(intent.turnId, intent.delta)
            is HomeChatIntent.ForkAt -> forkAt(intent.turnId)
            is HomeChatIntent.RewindAt -> rewindAt(intent.turnId)
            is HomeChatIntent.ResolveApproval -> {
                if (intent.decision == ApprovalDecision.Allow &&
                    uiStateFlow.value.pendingApproval is ApprovalRequest.ScreenControlConsent
                ) {
                    viewModelScope.launch { XRepo.setPhoneUseConsentGranted(true) }
                }
                approvalApprover.settle(intent.decision)
            }
            HomeChatIntent.OpenConfigMenu -> {
                refreshSavedConfigs()
                updateState { copy(isConfigMenuVisible = true) }
            }

            HomeChatIntent.DismissConfigMenu -> {
                updateState { copy(isConfigMenuVisible = false) }
            }

            is HomeChatIntent.SelectConfig -> {
                updateState {
                    copy(
                        boundConfigId = intent.id,
                    )
                }
                currentBoundAgent?.bindConfig(intent.id)
                val currentId = currentState.currentConversationId
                if (!currentId.isNullOrBlank()) {
                    viewModelScope.launch {
                        runCatchingCancellable {
                            conversations.updateConfigId(currentId, intent.id)
                        }.onFailure { throwable ->
                            Logger.w(
                                LOG_TAG,
                                "updateConfigId failed id=$currentId: ${throwable.message}"
                            )
                        }
                    }
                } else {
                    viewModelScope.launch {
                        runCatchingCancellable {
                            configDependencies.setActiveConfig(intent.id)
                        }.onFailure { throwable ->
                            Logger.w(LOG_TAG, "setActiveConfig failed: ${throwable.message}")
                        }
                    }
                }
            }

            is HomeChatIntent.SelectModel -> {
                val targetConfigId = intent.configId.trim()
                val targetModelId = intent.modelId.trim()
                if (targetConfigId.isNotBlank() && targetModelId.isNotBlank()) {
                    updateState {
                        val updatedConfigs = savedConfigs.map { config ->
                            if (config.id == targetConfigId) {
                                config.copy(modelId = targetModelId)
                            } else {
                                config
                            }
                        }
                        copy(savedConfigs = updatedConfigs)
                    }
                    viewModelScope.launch {
                        runCatchingCancellable {
                            configDependencies.updateConfigModel(targetConfigId, targetModelId)
                        }.onFailure { throwable ->
                            Logger.w(LOG_TAG, "updateConfigModel failed: ${throwable.message}")
                        }
                    }
                }
            }

            is HomeChatIntent.UpdateThinkingLevel -> {
                val targetConfigId = intent.configId.trim()
                val targetWire = intent.wireValue.trim()
                if (targetConfigId.isNotBlank()) {
                    updateState {
                        val updatedConfigs = savedConfigs.map { config ->
                            if (config.id == targetConfigId) {
                                config.copy(thinkingLevel = targetWire)
                            } else {
                                config
                            }
                        }
                        copy(savedConfigs = updatedConfigs)
                    }
                    viewModelScope.launch {
                        runCatchingCancellable {
                            configDependencies.updateThinkingLevel(targetConfigId, targetWire)
                        }.onFailure { throwable ->
                            Logger.w(LOG_TAG, "updateThinkingLevel failed: ${throwable.message}")
                        }
                    }
                }
            }

            HomeChatIntent.RefreshConfigs -> {
                refreshSavedConfigs()
                refreshSlashSuggestions()
            }

            HomeChatIntent.OpenVirtualDisplay -> handleOpenVirtualDisplay()

            HomeChatIntent.RequestTerminateVirtualDisplay -> {
                updateState { copy(showTerminateVirtualDisplayDialog = true) }
            }

            HomeChatIntent.DismissTerminateVirtualDisplay -> {
                updateState { copy(showTerminateVirtualDisplayDialog = false) }
            }

            HomeChatIntent.ConfirmTerminateVirtualDisplay -> confirmTerminateVirtualDisplay()
        }
    }

    private fun observeVirtualDisplay() {
        viewModelScope.launch {
            combine(AppScreens.foregroundState, VirtualDisplayCard.isExpanded) { fg, expanded ->
                fg to expanded
            }.collectLatest { (fg, expanded) ->
                if (fg == null) {
                    updateState { copy(virtualDisplay = null) }
                } else {
                    fg.stage.collect { stage ->
                        val uiStage = when (stage) {
                            is VirtualDisplayStage.AppPicker -> HomeVirtualDisplayStage.AppPicker
                            is VirtualDisplayStage.Launching -> HomeVirtualDisplayStage.Launching(
                                packageName = stage.packageName,
                                appName = stage.appName,
                            )
                            is VirtualDisplayStage.Running -> HomeVirtualDisplayStage.Running(
                                packageName = stage.packageName,
                                appName = stage.appName,
                            )
                        }
                        updateState {
                            copy(
                                virtualDisplay = HomeVirtualDisplayUiState(
                                    stage = uiStage,
                                    isOverlayExpanded = expanded,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun handleOpenVirtualDisplay() {
        val conversationId = currentState.currentConversationId?.takeIf { it.isNotBlank() }
        if (conversationId == null) {
            sendEffect(HomeChatEffect.VirtualDisplayRequiresConversation)
            return
        }
        val screens = findService<Screens>()
        if (screens != null && screens.hasVirtualScreen(conversationId)) {
            if (screens.isOverlayShowing(conversationId)) {
                screens.expandOverlay(conversationId)
            } else {
                screens.reopenOverlay(conversationId)
            }
            return
        }
        sendEffect(HomeChatEffect.OpenVirtualDisplayPage(conversationId))
    }

    private suspend fun confirmTerminateVirtualDisplay() {
        updateState { copy(showTerminateVirtualDisplayDialog = false) }
        val conversationId = currentState.currentConversationId?.takeIf { it.isNotBlank() } ?: return
        findService<Screens>()?.closeForConversation(conversationId)
    }

    private suspend fun refreshSlashSuggestions() {
        runCatchingCancellable {
            val builtinSuggestions = BuiltinSlashCommand.ALL.map { it.toSuggestion() }
            val skills = configDependencies.loadSkills()
            val skillSuggestions = skills.map { skill ->
                SlashSuggestion(
                    id = skill.id,
                    category = SlashCategory.SKILL,
                    displayText = "/skill:${skill.id}",
                    replaceToken = "/skill:${skill.id} ",
                    scope = SuggestionScope.ANYWHERE,
                    searchKeys = listOf(skill.name, skill.id),
                )
            }
            val quickPrompts = configDependencies.loadQuickPrompts().filter { it.enabled }
            val quickPromptSuggestions = quickPrompts.map { prompt ->
                SlashSuggestion(
                    id = prompt.name,
                    category = SlashCategory.PROMPT,
                    displayText = "/${prompt.name}",
                    replaceToken = "${prompt.prompt} ",
                    scope = SuggestionScope.ANYWHERE,
                    action = SuggestionAction.Insert("${prompt.prompt} "),
                    searchKeys = listOf(prompt.name, prompt.prompt),
                )
            }
            updateState {
                copy(slashSuggestions = builtinSuggestions + skillSuggestions + quickPromptSuggestions)
            }
        }.onFailure { throwable ->
            Logger.w(LOG_TAG, "refreshSlashSuggestions failed: ${throwable.message}")
        }
    }

    private suspend fun refreshSavedConfigs() {
        runCatchingCancellable {
            val document = configDependencies.loadConfigs()
            updateState {
                copy(
                    savedConfigs = summariesOf(document),
                    globalActiveConfigId = document.activeId.orEmpty(),
                )
            }
        }.onFailure { throwable ->
            Logger.w(LOG_TAG, "refreshSavedConfigs failed: ${throwable.message}")
        }
    }

    private fun detachBoundAgent() {
        agentObserveJob?.cancel()
        agentObserveJob = null
        currentBoundAgent?.removeApprover(approvalApprover)
        currentBoundAgent = null
    }

    private fun attachBoundAgent(newAgent: Agent) {
        if (currentBoundAgent === newAgent) return
        detachBoundAgent()
        newAgent.addApprover(approvalApprover)
        currentBoundAgent = newAgent
        bindAgent(newAgent)
    }

    private fun observeAgent() {
        viewModelScope.launch {
            agentManager.mainFlow.collect { newAgent ->
                attachBoundAgent(newAgent)
            }
        }
    }

    private fun bindAgent(targetAgent: Agent) {
        agentObserveJob?.cancel()
        hadLiveSteering = targetAgent.steering.value?.isNotEmpty == true
        agentObserveJob = viewModelScope.launch {
            launch {
                var wasRunning = targetAgent.status.value.isRunning
                targetAgent.status.collect { status ->
                    val nowRunning = status.isRunning
                    updateState { copy(isGenerating = nowRunning) }
                    if (wasRunning && !nowRunning) {
                        val outcome = (status as? AgentState.Idle)?.lastOutcome
                        if (outcome == TurnOutcome.Failed || outcome == TurnOutcome.Interrupted) {
                            hadLiveSteering = false
                            val stranded = targetAgent.clearSteering()
                            if (stranded != null) {
                                restoreSteeringToDraft(stranded)
                            }
                        }
                    }
                    wasRunning = nowRunning
                }
            }
            launch {
                targetAgent.steering.collect { steeringMsg ->
                    if (!currentState.isLoadingConversation) {
                        val active = steeringMsg?.takeIf { it.isNotEmpty }
                        if (active != null) {
                            hadLiveSteering = true
                        }
                        updateState {
                            copy(pendingSteering = active?.toHomePendingSteering())
                        }
                    }
                }
            }
            launch {
                targetAgent.conversation.collectLatest { conversation ->
                    if (!currentState.isLoadingConversation) {
                        applyConversation(conversation, animateTail = true)
                    }
                }
            }
            launch {
                targetAgent.contextUsage.collect { usage ->
                    updateState { copy(contextProgress = usage?.progress) }
                }
            }
            launch {
                targetAgent.draft.collect { draft ->
                    if (!currentState.isLoadingConversation) {
                        val pendingImages = draft.images.mapNotNull { it.toHomeImage() }
                        val pendingFiles = draft.files.map { it.toHomeFile() }
                        updateState {
                            copy(pendingImages = pendingImages, pendingFiles = pendingFiles)
                        }
                    }
                }
            }
        }
    }

    // WHY: Agent.conversation holds full text while TextPacer throttles display by block ID; StateFlow conflation converges to the latest full text.
    private suspend fun applyConversation(conversation: Conversation, animateTail: Boolean = true) {
        if (conversationBeingLoaded != null && conversation.id?.value != conversationBeingLoaded) return
        val isLoadedConversation = conversation.id?.value == conversationBeingLoaded
        val target = conversation.toHomeTurns().toMutableList()
        val loaded = !animateTail || isLoadedConversation
        if (isLoadedConversation) conversationBeingLoaded = null

        val last = target.lastOrNull()
        var paceBlockIndex = -1
        var paceKind: String? = null
        if (last != null && !loaded) {
            val index = last.blocks.lastIndex
            when (val block = last.blocks.lastOrNull()) {
                is HomeChatBlock.Text -> {
                    val id = "${last.id}:$index"
                    if (id != pacedTextBlockId) {
                        textPacer.reset()
                        pacedTextBlockId = id
                    }
                    paceBlockIndex = index
                    paceKind = "text"
                    target[target.lastIndex] = last.copy(blocks = last.blocks.toMutableList().also {
                        it[index] = block.copy(text = block.text.take(textPacer.released))
                    })
                }

                is HomeChatBlock.Thinking -> {
                    val id = "${last.id}:$index"
                    if (id != pacedThinkingBlockId) {
                        thinkingPacer.reset()
                        pacedThinkingBlockId = id
                    }
                    paceBlockIndex = index
                    paceKind = "thinking"
                    target[target.lastIndex] = last.copy(blocks = last.blocks.toMutableList().also {
                        it[index] = block.copy(text = block.text.take(thinkingPacer.released))
                    })
                }

                else -> Unit
            }
        } else if (loaded) {
            last?.blocks?.lastIndex?.let { index ->
                when (last.blocks.getOrNull(index)) {
                    is HomeChatBlock.Text -> {
                        textPacer.syncReleased((last.blocks[index] as HomeChatBlock.Text).text.length)
                        pacedTextBlockId = "${last.id}:$index"
                    }

                    is HomeChatBlock.Thinking -> {
                        thinkingPacer.syncReleased((last.blocks[index] as HomeChatBlock.Thinking).text.length)
                        pacedThinkingBlockId = "${last.id}:$index"
                    }

                    else -> Unit
                }
            }
        }

        val id = conversation.id?.value
        val title = when {
            id == null -> null
            isLoadedConversation -> currentState.currentConversationTitle
            id != currentState.currentConversationId -> conversation.turns.firstOrNull()?.userText
                ?.let(ConversationFormatter::titleFromFirstInput)?.takeIf { it.isNotBlank() }

            else -> currentState.currentConversationTitle
        }
        val isFirstConversationAssignment = currentState.currentConversationId == null && id != null
        val family = if (!id.isNullOrBlank()) {
            tryOrDefault(emptyList()) { conversations.branchGroup(id) }
        } else {
            emptyList()
        }
        val turnBranches = if (!id.isNullOrBlank()) {
            ConversationBranchTree.computeTurnBranches(
                currentConversationId = id,
                turns = conversation.turns,
                family = family,
            )
        } else {
            emptyMap()
        }
        val isSteeringPromotion = hadLiveSteering &&
            !loaded &&
            target.size > currentState.turns.size &&
            agent.steering.value == null
        if (isSteeringPromotion) {
            hadLiveSteering = false
        }
        val nextPromotedTurnId = when {
            id != currentState.currentConversationId -> null
            isSteeringPromotion -> target.lastOrNull()?.id
            else -> currentState.lastPromotedSteeringTurnId
        }
        updateState {
            copy(
                turns = target,
                currentConversationId = id,
                currentConversationTitle = title,
                turnBranches = turnBranches,
                conversationVersion = conversationVersion + 1,
                userToggledKeys = if (id != currentConversationId) emptyMap() else userToggledKeys,
                lastPromotedSteeringTurnId = nextPromotedTurnId,
            )
        }
        notifyForegroundConversation(id)
        Logger.i(LOG_TAG, "applyConversation done id=$id turnsCount=${target.size}")
        if (isFirstConversationAssignment && !currentState.boundConfigId.isNullOrBlank()) {
            val assignedId = id!!
            val boundConfig = currentState.boundConfigId!!
            viewModelScope.launch {
                tryIgnore {
                    conversations.updateConfigId(assignedId, boundConfig)
                }
            }
        }
        refreshAutoExpandedThinking()

        if (last != null && paceBlockIndex >= 0) {
            val block = last.blocks.getOrNull(paceBlockIndex)
            val fullText = when (paceKind) {
                "text" -> (block as? HomeChatBlock.Text)?.text
                else -> (block as? HomeChatBlock.Thinking)?.text
            }
            if (fullText != null) {
                val pacer = if (paceKind == "text") textPacer else thinkingPacer
                pacer.pace(fullText.length) { _, to ->
                    updateTailBlock(last.id, paceBlockIndex, paceKind == "text") { currentBlock ->
                        when (currentBlock) {
                            is HomeChatBlock.Text -> currentBlock.copy(text = fullText.take(to))
                            is HomeChatBlock.Thinking -> currentBlock.copy(text = fullText.take(to))
                            else -> currentBlock
                        }
                    }
                }
            }
        }
    }

    private fun updateTailBlock(
        turnId: Long,
        blockIndex: Int,
        isText: Boolean,
        transform: (HomeChatBlock) -> HomeChatBlock,
    ) {
        updateState {
            val turnIndex = turns.indexOfLast { it.id == turnId }
            if (turnIndex < 0) return@updateState this
            val turn = turns[turnIndex]
            if (turn.blocks.getOrNull(blockIndex)
                    ?.let { (it is HomeChatBlock.Text) == isText } != true
            ) {
                return@updateState this
            }
            copy(
                turns = turns.toMutableList().also { list ->
                    list[turnIndex] = turn.copy(blocks = turn.blocks.toMutableList().also {
                        it[blockIndex] = transform(it[blockIndex])
                    })
                },
                conversationVersion = conversationVersion + 1,
            )
        }
    }

    private fun refreshAutoExpandedThinking() {
        val activeKeys = currentState.turns.flatMap { turn ->
            turn.blocks.mapIndexedNotNull { index, block ->
                if (block is HomeChatBlock.Thinking && !block.isComplete) "${turn.id}_$index" else null
            }
        }
        updateState {
            copy(
                activeThinkingKey = activeKeys.lastOrNull(),
            )
        }
    }

    private fun onInputChanged(value: String) {
        updateState { copy(input = value) }
        agent.updateDraft { it.copy(text = value) }
        draftDebouncer.debounce {
            runCatchingCancellable {
                conversations.setDraftText(value)
            }.onFailure { t ->
                Logger.w(LOG_TAG, "save draft failed: ${t.message}")
            }
        }
    }

    private fun attachImage(uri: String) {
        agent.updateDraft { draft ->
            if (draft.images.any { it is DraftImage.Pending && it.uri == uri }) draft
            else draft.copy(images = draft.images + DraftImage.Pending(uri))
        }
    }

    private fun removeImage(id: String) {
        agent.updateDraft { draft ->
            draft.copy(images = draft.images.filterNot { image ->
                when (image) {
                    is DraftImage.Pending -> image.uri == id
                    is DraftImage.Ready -> image.attachment.path.hashCode().toString() == id
                }
            })
        }
    }

    // WHY: files.attach() may suspend while the user grants storage permission in Settings, so it runs here rather than in Compose.
    private suspend fun attachFile(uri: String) {
        val startedAt = System.currentTimeMillis()
        val result = runCatchingCancellable {
            files.attach(uri)
        }.getOrElse { throwable ->
            Logger.w(LOG_TAG, "attach file failed uri=$uri reason=${throwable.message}")
            FileAttachResult.Unreadable
        }
        Logger.i(
            LOG_TAG,
            "attach file result=${result::class.simpleName} ms=${System.currentTimeMillis() - startedAt} uri=$uri",
        )
        when (result) {
            is FileAttachResult.Ok -> addFile(result.file)
            FileAttachResult.Unresolvable ->
                sendEffect(HomeChatEffect.FileAttachFailed(FileAttachReason.Unresolvable))

            FileAttachResult.NoPermission ->
                sendEffect(HomeChatEffect.FileAttachFailed(FileAttachReason.NoPermission))

            FileAttachResult.Unreadable ->
                sendEffect(HomeChatEffect.FileAttachFailed(FileAttachReason.Unreadable))
        }
    }

    private fun addFile(file: FileRef) {
        agent.updateDraft { draft ->
            if (draft.files.any { it.path == file.path }) draft
            else draft.copy(files = draft.files + file)
        }
    }

    private fun removeFile(id: String) {
        agent.updateDraft { draft ->
            draft.copy(files = draft.files.filterNot { it.path.hashCode().toString() == id })
        }
    }

    // WHY: delete the camera temp file only after Agent.draft ingest settles, because the cache file is the source until copied into sandbox.
    private suspend fun attachCameraImage(uri: String, path: String) {
        val before = agent.draft.value.images.count { it is DraftImage.Ready }
        attachImage(uri)
        val settled = agent.draft.first { draft ->
            draft.images.none { it is DraftImage.Pending && it.uri == uri }
        }
        if (settled.images.count { it is DraftImage.Ready } == before) {
            Logger.w(LOG_TAG, "camera ingest failed uri=$uri")
        }
        runCatchingCancellable { File(path).delete() }
            .onFailure { Logger.w(LOG_TAG, "camera temp file delete failed path=$path") }
    }

    private fun clearInputDraft() {
        draftDebouncer.cancel()
        agent.updateDraft { it.copy(text = "") }
        viewModelScope.launch {
            runCatchingCancellable {
                conversations.setDraftText("")
            }.onFailure { t ->
                Logger.w(LOG_TAG, "clear draft failed: ${t.message}")
            }
        }
        updateState { copy(input = "") }
    }

    private suspend fun sendCurrentInput() {
        val trimmedInput = currentState.input.trim()
        val hasAttachments =
            currentState.pendingImages.isNotEmpty() || currentState.pendingFiles.isNotEmpty()
        if (trimmedInput.isEmpty() && !hasAttachments) {
            sendEffect(HomeChatEffect.EmptyInputAttempted)
            return
        }

        if (!hasAttachments) {
            when (BuiltinSlashCommand.find(trimmedInput)) {
                BuiltinSlashCommand.NewSession -> {
                    clearInputDraft()
                    startNewConversation()
                    return
                }
                BuiltinSlashCommand.Compact -> {
                    if (agent.status.value.isRunning) {
                        sendEffect(HomeChatEffect.AgentBusy)
                        return
                    }
                    val hasCompactableHistory = currentState.turns.any {
                        !it.isCompactedDivider && it.userText.isNotBlank()
                    }
                    if (!hasCompactableHistory) {
                        sendEffect(HomeChatEffect.NoCompactableHistory)
                        return
                    }
                }
                BuiltinSlashCommand.VirtualDisplay -> {
                    clearInputDraft()
                    handleOpenVirtualDisplay()
                    return
                }
                null -> Unit
            }
        }

        val expandedInput = expandQuickPrompts(trimmedInput, configDependencies.loadQuickPrompts())
        if (expandedInput != trimmedInput) {
            Metrics.featureUse("quick_prompt")
        }
        agent.updateDraft { it.copy(text = expandedInput) }
        // WHY: wait for all Pending images to finish ingest before synchronous agent.stream()/enqueueSteering() consumes the draft.
        agent.draft.first { draft -> draft.images.none { it is DraftImage.Pending } }
        if (agent.status.value.isRunning) {
            if (agent.enqueueSteering()) {
                hadLiveSteering = true
                clearInputDraft()
                updateState {
                    copy(
                        pendingImages = emptyList(),
                        pendingFiles = emptyList(),
                    )
                }
                return
            }
        }
        hadLiveSteering = false
        updateState {
            copy(
                isGenerating = true,
                unreadTurnId = null,
                lastPromotedSteeringTurnId = null,
            )
        }
        val result = agent.stream()
        Logger.i(LOG_TAG, "send result=$result")
        if (result != TurnStart.Started) {
            if (result == TurnStart.Busy) {
                sendEffect(HomeChatEffect.AgentBusy)
            }
            updateState {
                copy(isGenerating = agent.status.value.isRunning)
            }
            return
        }
        clearInputDraft()
        updateState {
            copy(
                pendingImages = emptyList(),
                pendingFiles = emptyList(),
                activeThinkingKey = null,
                // WHY: clear expandedActionTurnId on send because canToggleUserAction is false for non-last turns and the row would stay stuck open.
                expandedActionTurnId = null,
                expandedActionSource = null,
            )
        }
    }

    private fun undoSteering() {
        hadLiveSteering = false
        val removed = agent.clearSteering() ?: return
        restoreSteeringToDraft(removed)
    }

    private fun dismissSteering() {
        hadLiveSteering = false
        agent.clearSteering()
        updateState { copy(pendingSteering = null) }
    }

    private fun SteeringMessage.toHomePendingSteering(): HomePendingSteering =
        HomePendingSteering(
            text = text,
            images = images.map { it.toHomeImage() },
            files = files.map { it.toHomeFile() },
        )

    private fun restoreSteeringToDraft(steering: SteeringMessage) {
        val currentText = currentState.input
        val mergedText = when {
            steering.text.isBlank() -> currentText
            currentText.isBlank() -> steering.text
            else -> "${steering.text}\n\n$currentText"
        }
        val currentDraft = agent.draft.value
        val currentReadyImages = currentDraft.images
            .filterIsInstance<DraftImage.Ready>()
            .map { it.attachment }
        val mergedImages = (steering.images + currentReadyImages).distinctBy { it.path }
        val mergedFiles = (steering.files + currentDraft.files).distinctBy { it.path }
        agent.updateDraft { current ->
            val pending = current.images.filterIsInstance<DraftImage.Pending>()
            current.copy(
                text = mergedText,
                images = mergedImages.map { DraftImage.Ready(it) } + pending,
                files = mergedFiles,
            )
        }
        updateState {
            copy(
                input = mergedText,
                pendingImages = mergedImages.map { it.toHomeImage() },
                pendingFiles = mergedFiles.map { it.toHomeFile() },
                pendingSteering = null,
            )
        }
        draftDebouncer.cancel()
        viewModelScope.launch {
            runCatchingCancellable {
                conversations.setDraftText(mergedText)
            }.onFailure { t ->
                Logger.w(LOG_TAG, "save restored steering draft failed: ${t.message}")
            }
        }
    }

    private suspend fun stopGenerating() {
        if (!currentState.isGenerating) return
        agent.stop()
        updateState {
            copy(
                isGenerating = agent.status.value.isRunning,
                activeThinkingKey = null,
            )
        }
        applyConversation(agent.conversation.value, animateTail = false)
    }

    private suspend fun startNewConversation() {
        Logger.d(LOG_TAG, "start new conversation")
        notifyForegroundConversation(null)
        val leavingId = agent.conversation.value.id?.value
        detachBoundAgent()
        hadLiveSteering = false
        draftDebouncer.cancel()
        resetPacers()
        conversationBeingLoaded = null
        val currentInput = currentState.input
        updateState {
            HomeChatUiState(
                input = currentInput,
                savedConfigs = currentState.savedConfigs,
                globalActiveConfigId = currentState.globalActiveConfigId,
                slashSuggestions = currentState.slashSuggestions,
                boundConfigId = null,
                isLoadingConversation = true,
            )
        }
        val startedAtMs = System.currentTimeMillis()
        try {
            refreshSavedConfigs()
            runCatchingCancellable {
                if (!leavingId.isNullOrBlank()) {
                    runCatchingCancellable { conversations.bindConfig(leavingId) }
                        .onFailure { throwable ->
                            Logger.w(LOG_TAG, "bindConfig failed leavingId=$leavingId", throwable)
                        }
                }
                val newAgent = agentManager.startNewConversation()
                attachBoundAgent(newAgent)
                if (currentInput.isNotEmpty()) {
                    newAgent.updateDraft { it.copy(text = currentInput) }
                }
                conversations.setLastOpenedConversationId("")
                Logger.i(
                    LOG_TAG,
                    "new conversation done elapsedMs=${System.currentTimeMillis() - startedAtMs}",
                )
            }.onFailure { throwable ->
                Logger.e(LOG_TAG, "new conversation failed", throwable)
            }
        } finally {
            updateState { copy(isLoadingConversation = false) }
        }
    }

    private fun restoreStartupState() {
        if (startupRestoreAttempted) return
        startupRestoreAttempted = true
        viewModelScope.launch {
            val draft = tryOrDefault("") { conversations.draftText() }
            if (draft.isNotEmpty()) {
                updateState { copy(input = draft) }
                agent.updateDraft { it.copy(text = draft) }
            }
            val shouldRestore = tryOrDefault(true) { conversations.loadLastConversationOnStartup() }
            if (!shouldRestore) {
                Logger.d(LOG_TAG, "restore skipped loadLastConversationOff")
                return@launch
            }
            val conversationId = conversations.lastOpenedConversationId()
            if (conversationId.isBlank()) {
                Logger.d(LOG_TAG, "restore skipped lastOpenedConversationBlank")
                return@launch
            }
            runCatchingCancellable {
                loadConversation(conversationId, preferLatestBranch = true)
            }.onFailure { t ->
                Logger.e(
                    LOG_TAG,
                    "restoreStartupState failed for id=$conversationId, falling back to clean state: ${t.message}",
                    t,
                )
                tryIgnore { conversations.setLastOpenedConversationId("") }
                updateState {
                    HomeChatUiState(
                        input = currentState.input,
                        savedConfigs = currentState.savedConfigs,
                        globalActiveConfigId = currentState.globalActiveConfigId,
                        slashSuggestions = currentState.slashSuggestions,
                    ).withClearedTransient()
                }
            }
        }
    }

    // WHY: preferLatestBranch=true resolves to the newest branch on list/cold-start open, while false targets an explicit variant.
    private suspend fun loadConversation(id: String, preferLatestBranch: Boolean = false) {
        val target = if (preferLatestBranch) {
            tryOrDefault(id) {
                val record = conversations.getConversation(id)
                val rootId = record?.summary?.rootId
                if (rootId.isNullOrBlank()) id else conversations.latestBranchId(rootId) ?: id
            }
        } else {
            id
        }
        if (target != id) {
            Logger.i(LOG_TAG, "load conversation id=$id resolved to latest branch=$target")
        }
        val startedAtMs = System.currentTimeMillis()
        Logger.i(LOG_TAG, "load conversation id=$target started")
        val leavingId = agent.conversation.value.id?.value
        if (leavingId != target) {
            detachBoundAgent()
            if (!leavingId.isNullOrBlank()) {
                runCatchingCancellable { conversations.bindConfig(leavingId) }
                    .onFailure { throwable ->
                        Logger.w(LOG_TAG, "bindConfig failed leavingId=$leavingId", throwable)
                    }
            }
        }
        draftDebouncer.cancel()
        resetPacers()
        conversationBeingLoaded = target
        updateState { copy(isLoadingConversation = true) }
        try {
            val record = conversations.getConversation(target)
            if (record == null) {
                conversationBeingLoaded = null
                Logger.w(
                    LOG_TAG,
                    "load conversation id=$target notFound " +
                            "elapsedMs=${System.currentTimeMillis() - startedAtMs}",
                )
                return
            }
            val title = record.summary.title.takeIf { it.isNotBlank() }
            conversationBeingLoaded = target
            val targetAgent = agentManager.switchTo(target)
            attachBoundAgent(targetAgent)
            val hadUnread = record.summary.hasUnread
            val unreadTurnId = if (hadUnread) {
                targetAgent.conversation.value.turns.indices.lastOrNull()?.toLong()
            } else {
                null
            }
            val liveSteering = if (targetAgent.status.value.isRunning) {
                targetAgent.steering.value?.takeIf { it.isNotEmpty }
            } else {
                null
            }
            hadLiveSteering = liveSteering != null
            updateState {
                copy(
                    currentConversationId = target,
                    currentConversationTitle = title,
                    boundConfigId = record.configId,
                    unreadTurnId = unreadTurnId,
                ).withClearedTransient(liveSteering?.toHomePendingSteering())
            }
            if (!targetAgent.status.value.isRunning) {
                val stranded = targetAgent.clearSteering()
                if (stranded != null) {
                    restoreSteeringToDraft(stranded)
                }
            }
            applyConversation(targetAgent.conversation.value, animateTail = false)
            conversations.setLastOpenedConversationId(target)
            conversations.clearUnread(target)
            Logger.i(
                LOG_TAG,
                "load conversation done id=$target elapsedMs=${System.currentTimeMillis() - startedAtMs}",
            )
        } catch (throwable: Throwable) {
            conversationBeingLoaded = null
            throw throwable
        } finally {
            updateState { copy(isLoadingConversation = false) }
            if (agent.conversation.value.id?.value != target) conversationBeingLoaded = null
        }
    }

    private suspend fun clearUnread(id: String) {
        conversations.clearUnread(id)
        updateState { copy(unreadTurnId = null) }
    }

    private suspend fun reGenerateAt(turnId: Long) {
        if (currentState.isGenerating) return
        val currentId = agent.conversation.value.id?.value ?: return
        val result = conversations.forkAtTurn(currentId, turnId.toInt(), ForkKind.Regenerate)
            ?: return
        Metrics.conversationCreate("regenerate")
        Logger.i(
            LOG_TAG,
            "regenerate fork sourceId=$currentId turnId=$turnId newId=${result.newConversationId}"
        )
        transferVirtualDisplay(currentId, result.newConversationId)
        val preservedKeys = currentState.userToggledKeys.filterKeys { k ->
            val id = k.substringBefore('_').toLongOrNull() ?: 0L
            id < turnId
        }
        loadConversation(result.newConversationId)
        updateState { copy(userToggledKeys = preservedKeys) }
        agent.updateDraft { draft ->
            draft.copy(
                text = result.promptText,
                images = result.images.map { DraftImage.Ready(it) },
                files = result.files,
            )
        }
        if (agent.stream() == TurnStart.Started) {
            updateState { copy(input = "") }
        }
    }

    private suspend fun switchTurnBranch(turnId: Long, delta: Int) {
        if (currentState.isGenerating) return
        val branchState = currentState.turnBranches[turnId] ?: return
        if (branchState.total <= 1) return
        val currentIndex = branchState.current - 1
        val targetIndex = currentIndex + delta
        if (targetIndex !in branchState.variantConversationIds.indices) return
        val targetId = branchState.variantConversationIds[targetIndex]
        if (targetId == currentState.currentConversationId) return
        Logger.i(
            LOG_TAG,
            "switch turn branch turnId=$turnId from=${currentIndex + 1} to=${targetIndex + 1} " +
                    "total=${branchState.total} target=$targetId"
        )
        loadConversation(targetId)
    }

    private suspend fun forkAt(turnId: Long) {
        if (currentState.isGenerating) return
        val currentId = agent.conversation.value.id?.value ?: return
        val result = conversations.forkAtTurn(currentId, turnId.toInt(), ForkKind.Fork)
            ?: return
        Metrics.conversationCreate("fork")
        Logger.i(
            LOG_TAG,
            "fork sourceId=$currentId turnId=$turnId newId=${result.newConversationId}"
        )
        transferVirtualDisplay(currentId, result.newConversationId)
        val preservedKeys = currentState.userToggledKeys.filterKeys { k ->
            val id = k.substringBefore('_').toLongOrNull() ?: 0L
            id < turnId
        }
        loadConversation(result.newConversationId)
        updateState { copy(userToggledKeys = preservedKeys) }
    }

    private suspend fun rewindAt(turnId: Long) {
        if (currentState.isGenerating) return
        val currentId = agent.conversation.value.id?.value ?: return
        val result = conversations.forkAtTurn(currentId, turnId.toInt(), ForkKind.Rewind)
            ?: return
        Metrics.conversationCreate("rewind")
        Logger.i(
            LOG_TAG,
            "rewind sourceId=$currentId turnId=$turnId newId=${result.newConversationId}"
        )
        transferVirtualDisplay(currentId, result.newConversationId)
        val preservedKeys = currentState.userToggledKeys.filterKeys { k ->
            val id = k.substringBefore('_').toLongOrNull() ?: 0L
            id < turnId
        }
        loadConversation(result.newConversationId)
        agent.updateDraft { draft ->
            draft.copy(
                text = result.promptText,
                images = result.images.map { DraftImage.Ready(it) },
                files = result.files,
            )
        }
        updateState {
            copy(
                input = result.promptText,
                pendingImages = result.images.map { it.toHomeImage() },
                pendingFiles = result.files.map { it.toHomeFile() },
                expandedActionTurnId = null,
                expandedActionSource = null,
                userToggledKeys = preservedKeys,
            )
        }
    }

    internal suspend fun deleteConversationNow(id: String) {
        val startedAtMs = System.currentTimeMillis()
        Logger.i(LOG_TAG, "delete conversation id=$id started")
        val groupIds = conversations.branchGroupIds(id)
        val currentOpenId = agent.conversation.value.id?.value
        val deletingCurrent = id == currentOpenId || groupIds.contains(currentOpenId)
        if (deletingCurrent) {
            startNewConversation()
        }
        groupIds.forEach { branchId ->
            tryIgnore { agentManager.destroy(branchId) }
            findService<Screens>()?.onConversationDestroyed(branchId)
        }
        conversations.deleteConversation(id)
        if (!deletingCurrent) {
            Logger.d(LOG_TAG, "delete conversation id=$id notCurrent skipped")
            return
        }
        Logger.i(
            LOG_TAG,
            "delete conversation done id=$id elapsedMs=${System.currentTimeMillis() - startedAtMs}",
        )
    }

    private fun toggleActionKey(key: String, isExpanded: Boolean) {
        updateState {
            copy(userToggledKeys = userToggledKeys + (key to isExpanded))
        }
    }

    private fun toggleActionRow(turnId: Long, source: ActionSource) {
        updateState {
            val currentTurnId = expandedActionTurnId
            val currentSource = expandedActionSource
            if (currentTurnId == turnId && currentSource == source) {
                copy(expandedActionTurnId = null, expandedActionSource = null)
            } else {
                copy(expandedActionTurnId = turnId, expandedActionSource = source)
            }
        }
    }

    private fun resetPacers() {
        textPacer.reset()
        thinkingPacer.reset()
        pacedTextBlockId = null
        pacedThinkingBlockId = null
    }

    override fun onCleared() {
        draftDebouncer.cancel()
        // WHY: detach cancels any pending approval continuation so the agent falls back to other approvers or denies.
        approvalApprover.detach()
        detachBoundAgent()
        notifyForegroundConversation(null)
        super.onCleared()
    }

    private fun notifyForegroundConversation(conversationId: String?) {
        findService<Screens>()?.bindForegroundConversation(conversationId)
    }

    private suspend fun transferVirtualDisplay(fromConversationId: String, toConversationId: String) {
        findService<Screens>()?.transferVirtualScreen(fromConversationId, toConversationId)
    }

    companion object {
        private const val LOG_TAG = "niki914_zafiro_HomeChatState"
        private const val DRAFT_SAVE_DEBOUNCE_MS = 350L
    }
}

private class ForegroundDialogApprover(
    private val onPendingChanged: (ApprovalRequest?) -> Unit,
) : Approver {
    private var cont: CancellableContinuation<ApprovalDecision>? = null

    override suspend fun decide(request: ApprovalRequest): ApprovalDecision =
        suspendCancellableCoroutine { current ->
            cont = current
            onPendingChanged(request)
            current.invokeOnCancellation {
                if (cont === current) cont = null
                onPendingChanged(null)
            }
        }

    fun settle(decision: ApprovalDecision) {
        val current = cont
        cont = null
        onPendingChanged(null)
        current?.resume(decision)
    }

    fun detach() {
        val current = cont
        cont = null
        onPendingChanged(null)
        current?.cancel()
    }
}

internal fun isQuickPromptBoundary(char: Char): Boolean {
    return char.isWhitespace() ||
            char in "!\"#\$%&'()*+,-./:;<=>?@[\\]^_`{|}~" ||
            isCjkOrPunctuation(char)
}

internal fun expandQuickPrompts(
    input: String,
    prompts: List<RuntimeQuickPrompt>,
): String {
    if (prompts.isEmpty() || !input.contains('/')) return input
    val enabledPrompts = prompts.filter { it.enabled && it.name.isNotBlank() }
    if (enabledPrompts.isEmpty()) return input

    val sortedPrompts = enabledPrompts.sortedByDescending { it.name.length }
    val sb = StringBuilder(input.length)
    var i = 0
    while (i < input.length) {
        if (input[i] == '/') {
            val isStartBoundary = (i == 0 || isQuickPromptBoundary(input[i - 1]))
            if (isStartBoundary) {
                var matchedPrompt: RuntimeQuickPrompt? = null
                for (prompt in sortedPrompts) {
                    val nameLen = prompt.name.length
                    if (input.regionMatches(i + 1, prompt.name, 0, nameLen, ignoreCase = true)) {
                        val endIdx = i + 1 + nameLen
                        val isEndBoundary = (endIdx == input.length || isQuickPromptBoundary(input[endIdx]))
                        if (isEndBoundary) {
                            matchedPrompt = prompt
                            break
                        }
                    }
                }
                if (matchedPrompt != null) {
                    sb.append(matchedPrompt.prompt)
                    i += 1 + matchedPrompt.name.length
                    continue
                }
            }
        }
        sb.append(input[i])
        i++
    }
    return sb.toString()
}
