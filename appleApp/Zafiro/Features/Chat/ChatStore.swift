import CoreGraphics
import Foundation
import Observation
@preconcurrency import ZafiroCore
#if os(iOS)
import UIKit
#elseif os(macOS)
import AppKit
#endif

@MainActor
@Observable
final class ChatStore {
    struct State: Equatable {
        var input: String = ""
        var turns: [ChatTurn] = []
        var isGenerating: Bool = false
        var isLoadingConversation: Bool = false
        var currentConversationId: String? = nil
        var currentConversationTitle: String? = nil
        var turnBranches: [Int: ChatTurnBranch] = [:]
        var userToggledKeys: [String: Bool] = [:]
        var expandedActionTurnId: Int? = nil
        var expandedActionSource: ChatActionSource? = nil
        var activeThinkingKey: String? = nil
        var lastPromotedSteeringTurnId: Int? = nil
        var alwaysShowMessageActions: Bool = true
        var alwaysShowDetailedToolOutput: Bool = false
        var savedConfigs: [ChatConfigOption] = []
        var globalActiveConfigId: String = ""
        var boundConfigId: String? = nil
        var isModelSwitchSheetPresented: Bool = false
        var contextProgress: Double? = nil
        var pendingSteering: ChatPendingSteering? = nil
        var draftImages: [ChatDraftImage] = []
        var draftFiles: [ChatFileAttachment] = []
        var previewImage: ChatImageAttachment? = nil
        var previewTarget: ChatTextPreviewTarget? = nil
        var alertTitleKey: String? = nil
        var alertMessageKey: String? = nil

        var hasPendingDraftImages: Bool {
            draftImages.contains(where: \.isPending)
        }

        var hasSendableAttachments: Bool {
            draftImages.contains(where: { !$0.isPending }) || !draftFiles.isEmpty
        }

        var hasSendableContent: Bool {
            !input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || hasSendableAttachments
        }

        var displayConfig: ChatConfigOption? {
            if let bound = boundConfigId?.trimmingCharacters(in: .whitespacesAndNewlines),
               !bound.isEmpty,
               let match = savedConfigs.first(where: { $0.id == bound }) {
                return match
            }
            return savedConfigs.first(where: { $0.id == globalActiveConfigId }) ?? savedConfigs.first
        }

        var activeConfigId: String? {
            displayConfig?.id
        }

        var sendButtonMode: ChatComposerSendMode {
            if !isGenerating {
                return .send
            }
            if !hasSendableContent && !hasPendingDraftImages {
                return .stop
            }
            return .steer
        }
    }

    enum Intent {
        case onAppear
        case refreshConfigs
        case refreshDisplayPreferences
        case inputChanged(String)
        case attachImageData(Data, fileExtension: String)
        case removeDraftImage(String)
        case clearDraftAttachments
        case warmup
        case send
        case stopGenerating
        case undoSteering
        case dismissSteering
        case newConversation
        case loadConversation(String)
        case deleteConversation(String)
        case toggleActionKey(key: String, isExpanded: Bool)
        case toggleActionRow(turnId: Int, source: ChatActionSource)
        case regenerateAt(turnId: Int)
        case forkAt(turnId: Int)
        case rewindAt(turnId: Int)
        case switchTurnBranch(turnId: Int, delta: Int)
        case openModelSwitchSheet
        case dismissModelSwitchSheet
        case selectConfig(String)
        case selectModel(configId: String, modelId: String)
        case updateThinkingLevel(configId: String, wireValue: String)
        case copyText(String)
        case openPreview(titleKey: String, content: String)
        case dismissPreview
        case openImagePreview(ChatImageAttachment)
        case dismissImagePreview
        case dismissAlert
        case consumeViewportAnchor(Int)
    }

    // MARK: - Scoped Observable State (prevents cross-subtree invalidation)

    private(set) var input: String = ""
    private(set) var turns: [ChatTurn] = []
    private(set) var turnSlots: [ChatTurnSlot] = []
    private(set) var isGenerating: Bool = false
    private(set) var isLoadingConversation: Bool = false
    private(set) var currentConversationId: String? = nil
    private(set) var currentConversationTitle: String? = nil
    private(set) var turnBranches: [Int: ChatTurnBranch] = [:]
    private(set) var userToggledKeys: [String: Bool] = [:]
    private(set) var expandedActionTurnId: Int? = nil
    private(set) var expandedActionSource: ChatActionSource? = nil
    private(set) var activeThinkingKey: String? = nil
    private(set) var lastPromotedSteeringTurnId: Int? = nil
    private(set) var alwaysShowMessageActions: Bool = true
    private(set) var alwaysShowDetailedToolOutput: Bool = false
    private(set) var savedConfigs: [ChatConfigOption] = []
    private(set) var globalActiveConfigId: String = ""
    private(set) var boundConfigId: String? = nil
    private(set) var isModelSwitchSheetPresented: Bool = false
    private(set) var contextProgress: Double? = nil
    private(set) var pendingSteering: ChatPendingSteering? = nil
    private(set) var draftImages: [ChatDraftImage] = []
    private(set) var draftFiles: [ChatFileAttachment] = []
    private(set) var previewImage: ChatImageAttachment? = nil
    private(set) var previewTarget: ChatTextPreviewTarget? = nil
    private(set) var alertTitleKey: String? = nil
    private(set) var alertMessageKey: String? = nil
    private(set) var pendingViewportAnchor: ChatViewportAnchor? = nil
    private(set) var scrollToBottomToken: Int = 0

    var hasPendingDraftImages: Bool {
        draftImages.contains(where: \.isPending)
    }

    var hasSendableAttachments: Bool {
        draftImages.contains(where: { !$0.isPending }) || !draftFiles.isEmpty
    }

    var hasSendableContent: Bool {
        !input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || hasSendableAttachments
    }

    var displayConfig: ChatConfigOption? {
        if let bound = boundConfigId?.trimmingCharacters(in: .whitespacesAndNewlines),
           !bound.isEmpty,
           let match = savedConfigs.first(where: { $0.id == bound }) {
            return match
        }
        return savedConfigs.first(where: { $0.id == globalActiveConfigId }) ?? savedConfigs.first
    }

    var activeConfigId: String? {
        displayConfig?.id
    }

    var sendButtonMode: ChatComposerSendMode {
        if !isGenerating {
            return .send
        }
        if !hasSendableContent && !hasPendingDraftImages {
            return .stop
        }
        return .steer
    }

    var state: State {
        State(
            input: input,
            turns: turns,
            isGenerating: isGenerating,
            isLoadingConversation: isLoadingConversation,
            currentConversationId: currentConversationId,
            currentConversationTitle: currentConversationTitle,
            turnBranches: turnBranches,
            userToggledKeys: userToggledKeys,
            expandedActionTurnId: expandedActionTurnId,
            expandedActionSource: expandedActionSource,
            activeThinkingKey: activeThinkingKey,
            lastPromotedSteeringTurnId: lastPromotedSteeringTurnId,
            alwaysShowMessageActions: alwaysShowMessageActions,
            alwaysShowDetailedToolOutput: alwaysShowDetailedToolOutput,
            savedConfigs: savedConfigs,
            globalActiveConfigId: globalActiveConfigId,
            boundConfigId: boundConfigId,
            isModelSwitchSheetPresented: isModelSwitchSheetPresented,
            contextProgress: contextProgress,
            pendingSteering: pendingSteering,
            draftImages: draftImages,
            draftFiles: draftFiles,
            previewImage: previewImage,
            previewTarget: previewTarget,
            alertTitleKey: alertTitleKey,
            alertMessageKey: alertMessageKey
        )
    }

    // MARK: - Private Runtime State

    @ObservationIgnored private let runtime: ZafiroAppleRuntime
    @ObservationIgnored private let onConfigsMutated: () -> Void
    @ObservationIgnored private var hasStartedObserving = false
    @ObservationIgnored private var startupRestoreAttempted = false
    @ObservationIgnored private var isShutDown = false
    @ObservationIgnored private var mainFlowTask: Task<Void, Never>?
    @ObservationIgnored private var agentObserveTasks: [Task<Void, Never>] = []
    @ObservationIgnored private var draftSaveTask: Task<Void, Never>?
    @ObservationIgnored private var currentBoundAgent: (any Agent)?
    @ObservationIgnored private var currentBoundAgentId: ObjectIdentifier?
    @ObservationIgnored private var conversationBeingLoaded: String?
    @ObservationIgnored private var hadLiveSteering: Bool = false
    @ObservationIgnored private var anchorTokenCounter: Int = 0
    private struct StagedTempFile {
        let url: URL
        let agentId: ObjectIdentifier
    }

    private static let maxAttachmentBytes = 12 * 1024 * 1024

    private enum StagingResult: Sendable {
        case staged(URL)
        case tooLarge
        case invalidImage
        case writeFailed
    }

    @ObservationIgnored private var stagedTempFiles: [String: StagedTempFile] = [:]
    @ObservationIgnored private var observedPendingURIs: [ObjectIdentifier: Set<String>] = [:]
    #if DEBUG
    @ObservationIgnored private var isDemoMode: Bool = false
    @ObservationIgnored private var demoStreamTask: Task<Void, Never>?
    @ObservationIgnored private var demoBranchVariant: Int = 1
    #endif

    private var activeAgent: any Agent {
        currentBoundAgent ?? runtime.agentManager.main
    }

    private var tempAttachmentsDir: URL {
        URL(fileURLWithPath: runtime.paths.cachesDir, isDirectory: true)
            .appendingPathComponent("tmp-attachments", isDirectory: true)
    }

    init(
        runtime: ZafiroAppleRuntime,
        onConfigsMutated: @escaping () -> Void
    ) {
        self.runtime = runtime
        self.onConfigsMutated = onConfigsMutated
    }

    func shutdown() {
        isShutDown = true
        #if DEBUG
        demoStreamTask?.cancel()
        demoStreamTask = nil
        isDemoMode = false
        #endif
        mainFlowTask?.cancel()
        mainFlowTask = nil
        cancelAgentObservations()
        draftSaveTask?.cancel()
        draftSaveTask = nil
        cleanupAllStagedTempFiles()
        currentBoundAgent = nil
        currentBoundAgentId = nil
    }

    func send(_ intent: Intent) {
        switch intent {
        case .onAppear:
            startIfNeeded()
        case .refreshConfigs:
            Task { [weak self] in
                await self?.refreshSavedConfigs()
            }
        case .refreshDisplayPreferences:
            Task { [weak self] in
                await self?.refreshDisplayPreferences()
            }
        case .inputChanged(let value):
            onInputChanged(value)
        case .attachImageData(let data, let fileExtension):
            Task { [weak self] in
                await self?.attachImageData(data, fileExtension: fileExtension)
            }
        case .removeDraftImage(let key):
            removeDraftImage(key)
        case .clearDraftAttachments:
            clearDraftAttachments()
        case .warmup:
            activeAgent.warmup()
        case .send:
            Task { [weak self] in
                await self?.sendCurrentInput()
            }
        case .stopGenerating:
            Task { [weak self] in
                await self?.stopGenerating()
            }
        case .undoSteering:
            undoSteering()
        case .dismissSteering:
            dismissSteering()
        case .newConversation:
            Task { [weak self] in
                await self?.startNewConversation()
            }
        case .loadConversation(let id):
            Task { [weak self] in
                await self?.loadConversation(id: id, preferLatestBranch: true, preserveAnchor: false)
            }
        case .deleteConversation(let id):
            Task { [weak self] in
                await self?.deleteConversation(id)
            }
        case .toggleActionKey(let key, let isExpanded):
            userToggledKeys[key] = isExpanded
            syncTurnSlots(reset: false)
        case .toggleActionRow(let turnId, let source):
            if expandedActionTurnId == turnId && expandedActionSource == source {
                expandedActionTurnId = nil
                expandedActionSource = nil
            } else {
                expandedActionTurnId = turnId
                expandedActionSource = source
            }
            syncTurnSlots(reset: false)
        case .regenerateAt(let turnId):
            Task { [weak self] in
                await self?.regenerateAt(turnId: turnId)
            }
        case .forkAt(let turnId):
            Task { [weak self] in
                await self?.forkAt(turnId: turnId)
            }
        case .rewindAt(let turnId):
            Task { [weak self] in
                await self?.rewindAt(turnId: turnId)
            }
        case .switchTurnBranch(let turnId, let delta):
            Task { [weak self] in
                await self?.switchTurnBranch(turnId: turnId, delta: delta)
            }
        case .openModelSwitchSheet:
            Task { [weak self] in
                await self?.refreshSavedConfigs()
                self?.isModelSwitchSheetPresented = true
            }
        case .dismissModelSwitchSheet:
            isModelSwitchSheetPresented = false
        case .selectConfig(let configId):
            Task { [weak self] in
                await self?.selectConfig(configId)
            }
        case .selectModel(let configId, let modelId):
            Task { [weak self] in
                await self?.selectModel(configId: configId, modelId: modelId)
            }
        case .updateThinkingLevel(let configId, let wireValue):
            Task { [weak self] in
                await self?.updateThinkingLevel(configId: configId, wireValue: wireValue)
            }
        case .copyText(let text):
            guard !text.isEmpty else { return }
            copyToPasteboard(text)
        case .openPreview(let titleKey, let content):
            guard !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
            previewTarget = ChatTextPreviewTarget(titleKey: titleKey, content: content)
        case .dismissPreview:
            previewTarget = nil
        case .openImagePreview(let image):
            previewImage = image
        case .dismissImagePreview:
            previewImage = nil
        case .dismissAlert:
            alertTitleKey = nil
            alertMessageKey = nil
        case .consumeViewportAnchor(let token):
            if pendingViewportAnchor?.token == token {
                pendingViewportAnchor = nil
            }
        }
    }

    // MARK: - Startup & Agent Observation

    private func startIfNeeded() {
        if !hasStartedObserving {
            hasStartedObserving = true
            observeMainAgent()
        }
        Task { [weak self] in
            await self?.refreshSavedConfigs()
            if self?.startupRestoreAttempted == true {
                await self?.refreshDisplayPreferences()
            } else {
                await self?.restoreStartupStateIfNeeded()
            }
        }
    }

    private func observeMainAgent() {
        attachBoundAgent(runtime.agentManager.main)
        mainFlowTask?.cancel()
        let mainFlow = runtime.agentManager.mainFlow
        mainFlowTask = Task { [weak self] in
            for await newAgent in mainFlow {
                guard !Task.isCancelled, let self else { return }
                self.attachBoundAgent(newAgent)
            }
        }
    }

    private func cancelAgentObservations() {
        for task in agentObserveTasks {
            task.cancel()
        }
        agentObserveTasks.removeAll()
    }

    private func attachBoundAgent(_ agent: any Agent) {
        let identifier = ObjectIdentifier(agent as AnyObject)
        if currentBoundAgentId == identifier { return }
        cancelAgentObservations()
        currentBoundAgent = agent
        currentBoundAgentId = identifier
        hadLiveSteering = agent.steering.value?.isNotEmpty == true
        applyDraft(agent.draft.value, for: identifier)

        let statusTask = Task { [weak self] in
            var wasRunning = Self.isRunning(agent.status.value)
            for await status in agent.status {
                guard !Task.isCancelled, let self else { return }
                #if DEBUG
                if self.isDemoMode { continue }
                #endif
                let nowRunning = Self.isRunning(status)
                if self.isGenerating != nowRunning {
                    self.isGenerating = nowRunning
                    self.syncTurnSlots(reset: false)
                }
                if wasRunning && !nowRunning {
                    if case .idle(let idle) = onEnum(of: status) {
                        if idle.lastOutcome == .failed || idle.lastOutcome == .interrupted {
                            self.hadLiveSteering = false
                            if let stranded = agent.clearSteering() {
                                self.restoreSteeringToDraft(stranded, agent: agent)
                            }
                        }
                    }
                }
                wasRunning = nowRunning
            }
        }

        let steeringTask = Task { [weak self] in
            for await steeringMsg in agent.steering {
                guard !Task.isCancelled, let self else { return }
                #if DEBUG
                if self.isDemoMode { continue }
                #endif
                if !self.isLoadingConversation {
                    let nextSteering: ChatPendingSteering?
                    if let active = steeringMsg, active.isNotEmpty {
                        self.hadLiveSteering = true
                        nextSteering = Self.mapSteering(active)
                    } else {
                        nextSteering = nil
                    }
                    if self.pendingSteering != nextSteering {
                        self.pendingSteering = nextSteering
                        self.syncTurnSlots(reset: false)
                    }
                }
            }
        }

        let conversationTask = Task { [weak self] in
            for await conversation in agent.conversation {
                guard !Task.isCancelled, let self else { return }
                #if DEBUG
                if self.isDemoMode { continue }
                #endif
                if !self.isLoadingConversation {
                    await self.applyConversation(conversation, isRestoring: false)
                }
            }
        }

        let usageTask = Task { [weak self] in
            for await usage in agent.contextUsage {
                guard !Task.isCancelled, let self else { return }
                #if DEBUG
                if self.isDemoMode { continue }
                #endif
                let nextProgress = usage.map { Double($0.progress) }
                if self.contextProgress != nextProgress {
                    self.contextProgress = nextProgress
                }
            }
        }

        let draftTask = Task { [weak self] in
            for await draft in agent.draft {
                guard !Task.isCancelled, let self else { return }
                #if DEBUG
                if self.isDemoMode { continue }
                #endif
                self.applyDraft(draft, for: identifier)
            }
        }

        agentObserveTasks = [statusTask, steeringTask, conversationTask, usageTask, draftTask]
    }

    private func restoreStartupStateIfNeeded() async {
        guard !startupRestoreAttempted else { return }
        startupRestoreAttempted = true
        do {
            let appState = try await runtime.settings.loadAppState()
            applyDisplayPreferences(
                alwaysShowMessageActions: appState.alwaysShowMessageActions,
                alwaysShowDetailedToolOutput: appState.alwaysShowDetailedToolOutput
            )
            if !appState.draftText.isEmpty && input.isEmpty {
                input = appState.draftText
                runtime.chat.setDraftText(agent: activeAgent, text: appState.draftText)
            }
            guard appState.loadLastConversationOnStartup else { return }
            let lastId = appState.lastOpenedConversationId.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !lastId.isEmpty else { return }
            await loadConversation(id: lastId, preferLatestBranch: true, preserveAnchor: false)
        } catch {
            logWarn("restoreStartupState failed: \(error.localizedDescription)")
        }
    }

    private func refreshDisplayPreferences() async {
        do {
            let appState = try await runtime.settings.loadAppState()
            applyDisplayPreferences(
                alwaysShowMessageActions: appState.alwaysShowMessageActions,
                alwaysShowDetailedToolOutput: appState.alwaysShowDetailedToolOutput
            )
        } catch {
            logWarn("refreshDisplayPreferences failed: \(error.localizedDescription)")
        }
    }

    private func applyDisplayPreferences(
        alwaysShowMessageActions nextAlwaysShowMessageActions: Bool,
        alwaysShowDetailedToolOutput nextAlwaysShowDetailedToolOutput: Bool
    ) {
        let changed = alwaysShowMessageActions != nextAlwaysShowMessageActions ||
            alwaysShowDetailedToolOutput != nextAlwaysShowDetailedToolOutput
        guard changed else { return }
        alwaysShowMessageActions = nextAlwaysShowMessageActions
        alwaysShowDetailedToolOutput = nextAlwaysShowDetailedToolOutput
        syncTurnSlots(reset: false)
    }

    private func refreshSavedConfigs() async {
        do {
            let document = try await runtime.settings.loadLlmConfigs()
            let sorted = document.configs.sorted { lhs, rhs in
                if lhs.createdAt != rhs.createdAt {
                    return lhs.createdAt < rhs.createdAt
                }
                return lhs.id < rhs.id
            }
            let mapped = sorted.map(ChatConfigOption.init(config:))
            if savedConfigs != mapped {
                savedConfigs = mapped
            }
            let nextGlobalId = document.activeId ?? ""
            if globalActiveConfigId != nextGlobalId {
                globalActiveConfigId = nextGlobalId
            }
        } catch {
            logWarn("refreshSavedConfigs failed: \(error.localizedDescription)")
        }
    }

    // MARK: - Conversation Projection & Slot Sync

    private func applyConversation(_ conversation: Conversation, isRestoring: Bool) async {
        let convId = runtime.chat.conversationId(conversation: conversation)
        if let loadingId = conversationBeingLoaded, convId != loadingId {
            return
        }
        let isLoadedMatch = conversationBeingLoaded != nil && convId == conversationBeingLoaded
        if isLoadedMatch {
            conversationBeingLoaded = nil
        }

        let mappedTurns = ChatConversationMapper.mapTurns(from: conversation, chatHelper: runtime.chat)
        let title: String?
        if convId == nil {
            title = nil
        } else if isLoadedMatch {
            title = currentConversationTitle
        } else if convId != currentConversationId {
            if let firstUser = conversation.turns.first?.userText {
                let candidate = ConversationFormatter.shared.titleFromFirstInput(firstUserInput: firstUser)
                title = candidate.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : candidate
            } else {
                title = nil
            }
        } else {
            title = currentConversationTitle
        }

        let isFirstAssignment = currentConversationId == nil && convId != nil
        let didChangeConversation = convId != currentConversationId
        let shouldRecomputeBranches = isRestoring ||
            isLoadedMatch ||
            didChangeConversation ||
            conversation.turns.count != turns.count
        let boundAgentIdBeforeAwait = currentBoundAgentId
        var nextBranches: [Int: ChatTurnBranch] = shouldRecomputeBranches ? [:] : turnBranches
        if shouldRecomputeBranches, let convId, !convId.isEmpty, !conversation.turns.isEmpty {
            do {
                let list = try await runtime.chat.computeTurnBranches(
                    conversationId: convId,
                    turns: conversation.turns
                )
                if !isRestoring {
                    guard !Task.isCancelled,
                          !isLoadingConversation,
                          currentBoundAgentId == boundAgentIdBeforeAwait
                    else {
                        return
                    }
                }
                for item in list {
                    nextBranches[Int(item.turnIndex)] = ChatTurnBranch(
                        current: Int(item.current),
                        total: Int(item.total),
                        variantConversationIds: item.variantConversationIds
                    )
                }
            } catch {
                logWarn("computeTurnBranches failed: \(error.localizedDescription)")
            }
        }

        let loaded = isRestoring || isLoadedMatch
        let isSteeringPromotion = hadLiveSteering &&
            !loaded &&
            mappedTurns.count > turns.count &&
            activeAgent.steering.value == nil
        if isSteeringPromotion {
            hadLiveSteering = false
        }

        let nextPromotedTurnId: Int?
        if didChangeConversation {
            nextPromotedTurnId = nil
        } else if isSteeringPromotion {
            nextPromotedTurnId = mappedTurns.last?.id
        } else {
            nextPromotedTurnId = lastPromotedSteeringTurnId
        }

        if didChangeConversation {
            userToggledKeys = [:]
        }
        turns = mappedTurns
        currentConversationId = convId
        currentConversationTitle = title
        if turnBranches != nextBranches {
            turnBranches = nextBranches
        }
        if lastPromotedSteeringTurnId != nextPromotedTurnId {
            lastPromotedSteeringTurnId = nextPromotedTurnId
        }
        refreshActiveThinkingKey()
        syncTurnSlots(reset: didChangeConversation || isRestoring)

        if isFirstAssignment,
           let convId,
           let boundConfig = boundConfigId,
           !boundConfig.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            do {
                try await runtime.conversations.updateConfigId(conversationId: convId, configId: boundConfig)
            } catch {
                logWarn("updateConfigId on first assignment failed: \(error.localizedDescription)")
            }
        }
    }

    private func refreshActiveThinkingKey() {
        var latestKey: String? = nil
        for turn in turns {
            for (blockIndex, block) in turn.blocks.enumerated() {
                if case .thinking(_, _, let isComplete) = block, !isComplete {
                    latestKey = "\(turn.id)_\(blockIndex)"
                }
            }
        }
        if activeThinkingKey != latestKey {
            activeThinkingKey = latestKey
        }
    }

    private func syncTurnSlots(reset: Bool) {
        let count = turns.count
        if count == 0 {
            if !turnSlots.isEmpty {
                turnSlots = []
            }
            return
        }

        let canUpdateInPlace = !reset &&
            turnSlots.count <= count &&
            zip(turnSlots, turns).allSatisfy { $0.id == $1.id }

        if canUpdateInPlace {
            for index in 0..<turnSlots.count {
                let props = makeSlotProps(at: index)
                turnSlots[index].update(
                    turn: props.turn,
                    bubblePosition: props.bubblePosition,
                    isLastTurn: props.isLastTurn,
                    isUserGroupTail: props.isUserGroupTail,
                    userGroupTailTurnId: props.userGroupTailTurnId,
                    userGroupTappable: props.userGroupTappable,
                    userGroupText: props.userGroupText,
                    branch: props.branch,
                    isPromotedSteering: props.isPromotedSteering,
                    pendingSteering: props.pendingSteering,
                    isGeneratingThisTurn: props.isGeneratingThisTurn,
                    isGeneratingAny: props.isGeneratingAny,
                    alwaysShowActions: props.alwaysShowActions,
                    alwaysShowDetailed: props.alwaysShowDetailed,
                    showUserActionRow: props.showUserActionRow,
                    showAgentActionRow: props.showAgentActionRow,
                    activeThinkingKey: props.activeThinkingKey,
                    turnUserToggledKeys: props.turnUserToggledKeys,
                    shouldMeasureContentHeight: props.shouldMeasureContentHeight,
                    topGap: props.topGap
                )
            }
            if turnSlots.count < count {
                var appended = turnSlots
                for index in turnSlots.count..<count {
                    appended.append(makeSlot(at: index))
                }
                turnSlots = appended
            }
        } else {
            turnSlots = (0..<count).map { makeSlot(at: $0) }
        }
    }

    private struct SlotProps {
        let turn: ChatTurn
        let bubblePosition: ChatUserBubblePosition
        let isLastTurn: Bool
        let isUserGroupTail: Bool
        let userGroupTailTurnId: Int
        let userGroupTappable: Bool
        let userGroupText: String
        let branch: ChatTurnBranch?
        let isPromotedSteering: Bool
        let pendingSteering: ChatPendingSteering?
        let isGeneratingThisTurn: Bool
        let isGeneratingAny: Bool
        let alwaysShowActions: Bool
        let alwaysShowDetailed: Bool
        let showUserActionRow: Bool
        let showAgentActionRow: Bool
        let activeThinkingKey: String?
        let turnUserToggledKeys: [String: Bool]
        let shouldMeasureContentHeight: Bool
        let topGap: CGFloat
    }

    private func makeSlotProps(at index: Int) -> SlotProps {
        let turn = turns[index]
        let position = ChatTurnGrouping.bubblePosition(in: turns, at: index)
        let tailIndex = ChatTurnGrouping.userGroupTailIndex(in: turns, at: index)
        let tailTurn = turns[tailIndex]
        let isLast = index == turns.count - 1
        let prefix = "\(turn.id)_"
        let scopedKeys = userToggledKeys.filter { $0.key.hasPrefix(prefix) }
        let scopedThinkingKey = activeThinkingKey?.hasPrefix(prefix) == true ? activeThinkingKey : nil
        let topGap: CGFloat = {
            if index == 0 || turn.isCompactedDivider { return 0 }
            if position == .groupMid || position == .groupLast { return TurnSpacing.continuousUserBubble }
            return TurnSpacing.turnSeparator
        }()

        return SlotProps(
            turn: turn,
            bubblePosition: position,
            isLastTurn: isLast,
            isUserGroupTail: turn.id == tailTurn.id,
            userGroupTailTurnId: tailTurn.id,
            userGroupTappable: !tailTurn.blocks.isEmpty || tailIndex == turns.count - 1,
            userGroupText: ChatTurnGrouping.userGroupText(in: turns, at: index),
            branch: turnBranches[turn.id],
            isPromotedSteering: isLast && turn.id == lastPromotedSteeringTurnId,
            pendingSteering: isLast ? pendingSteering : nil,
            isGeneratingThisTurn: isGenerating && isLast,
            isGeneratingAny: isGenerating,
            alwaysShowActions: alwaysShowMessageActions,
            alwaysShowDetailed: alwaysShowDetailedToolOutput,
            showUserActionRow: expandedActionTurnId == turn.id && expandedActionSource == .user,
            showAgentActionRow: expandedActionTurnId == turn.id && expandedActionSource == .agent,
            activeThinkingKey: scopedThinkingKey,
            turnUserToggledKeys: scopedKeys,
            shouldMeasureContentHeight: index >= turns.count - 2,
            topGap: topGap
        )
    }

    private func makeSlot(at index: Int) -> ChatTurnSlot {
        let props = makeSlotProps(at: index)
        return ChatTurnSlot(
            turn: props.turn,
            bubblePosition: props.bubblePosition,
            isLastTurn: props.isLastTurn,
            isUserGroupTail: props.isUserGroupTail,
            userGroupTailTurnId: props.userGroupTailTurnId,
            userGroupTappable: props.userGroupTappable,
            userGroupText: props.userGroupText,
            branch: props.branch,
            isPromotedSteering: props.isPromotedSteering,
            pendingSteering: props.pendingSteering,
            isGeneratingThisTurn: props.isGeneratingThisTurn,
            isGeneratingAny: props.isGeneratingAny,
            alwaysShowActions: props.alwaysShowActions,
            alwaysShowDetailed: props.alwaysShowDetailed,
            showUserActionRow: props.showUserActionRow,
            showAgentActionRow: props.showAgentActionRow,
            activeThinkingKey: props.activeThinkingKey,
            turnUserToggledKeys: props.turnUserToggledKeys,
            shouldMeasureContentHeight: props.shouldMeasureContentHeight,
            topGap: props.topGap
        )
    }

    private func makeViewportAnchor(turnId: Int, followOnGeneration: Bool) -> ChatViewportAnchor {
        anchorTokenCounter += 1
        return ChatViewportAnchor(
            token: anchorTokenCounter,
            turnId: turnId,
            followOnGeneration: followOnGeneration
        )
    }

    // MARK: - Input & Send

    private func onInputChanged(_ value: String) {
        input = value
        runtime.chat.setDraftText(agent: activeAgent, text: value)
        draftSaveTask?.cancel()
        draftSaveTask = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(350))
            guard !Task.isCancelled, let self else { return }
            do {
                _ = try await self.runtime.settings.updateDraftText(text: value)
            } catch {
                self.logWarn("save draft failed: \(error.localizedDescription)")
            }
        }
    }

    private func applyDraft(_ draft: Draft, for agentId: ObjectIdentifier) {
        let snapshot = runtime.chat.draftSnapshot(draft: draft)
        let nextImages = snapshot.images.map { item in
            ChatDraftImage(
                id: item.id,
                uri: item.uri,
                path: item.path,
                isPending: item.isPending
            )
        }
        let nextFiles = snapshot.files.enumerated().map { index, file in
            ChatFileAttachment(
                id: "draft_file:\(index):\(file.path)",
                path: file.path
            )
        }
        if draftImages != nextImages {
            draftImages = nextImages
        }
        if draftFiles != nextFiles {
            draftFiles = nextFiles
        }
        let activePending = Set(nextImages.compactMap { $0.isPending ? $0.uri : nil })
        var observed = observedPendingURIs[agentId] ?? []
        observed.formUnion(activePending)
        observedPendingURIs[agentId] = observed
        pruneStagedTempFiles(for: agentId, keepingPendingURIs: activePending)
    }

    private func attachImageData(_ data: Data, fileExtension: String) async {
        guard !data.isEmpty, !isShutDown else { return }
        let targetAgent = activeAgent
        let targetAgentId = currentBoundAgentId ?? ObjectIdentifier(targetAgent as AnyObject)
        let stagingDir = tempAttachmentsDir
        let sanitizedExtension = Self.sanitizedFileExtension(fileExtension)
        let maxBytes = Self.maxAttachmentBytes

        let result: StagingResult = await Task.detached(priority: .userInitiated) {
            let payloadData: Data
            let outputExtension: String
            if data.count > maxBytes {
                guard let downsampled = AttachmentImageLoader.downsampleToJpegData(
                    from: data,
                    maxPixelSize: 1600,
                    quality: 0.80
                ) else {
                    return .invalidImage
                }
                guard downsampled.count <= maxBytes else {
                    return .tooLarge
                }
                payloadData = downsampled
                outputExtension = "jpg"
            } else {
                payloadData = data
                outputExtension = sanitizedExtension
            }

            do {
                try FileManager.default.createDirectory(
                    at: stagingDir,
                    withIntermediateDirectories: true
                )
                let fileURL = stagingDir.appendingPathComponent("\(UUID().uuidString).\(outputExtension)")
                try payloadData.write(to: fileURL, options: .atomic)
                return .staged(fileURL)
            } catch {
                return .writeFailed
            }
        }.value

        let writtenURL: URL
        switch result {
        case .staged(let url):
            writtenURL = url
        case .tooLarge:
            logWarn("attachImageData rejected image exceeding \(maxBytes) bytes even after downsampling")
            alertTitleKey = "chat.attach.error.title"
            alertMessageKey = "chat.attach.error.too_large"
            return
        case .invalidImage:
            logWarn("attachImageData rejected undecodable oversized image data")
            alertTitleKey = "chat.attach.error.title"
            alertMessageKey = "chat.attach.error.invalid_image"
            return
        case .writeFailed:
            logWarn("attachImageData failed to write staged attachment file")
            alertTitleKey = "chat.attach.error.title"
            alertMessageKey = "chat.attach.error.failed"
            return
        }

        guard !isShutDown,
              !Task.isCancelled,
              (currentBoundAgentId ?? ObjectIdentifier(activeAgent as AnyObject)) == targetAgentId
        else {
            Self.deleteFilesInBackground([writtenURL])
            return
        }

        let uri = writtenURL.path
        stagedTempFiles[uri] = StagedTempFile(url: writtenURL, agentId: targetAgentId)
        var observed = observedPendingURIs[targetAgentId] ?? []
        observed.insert(uri)
        observedPendingURIs[targetAgentId] = observed
        runtime.chat.attachPendingImage(agent: targetAgent, uri: uri)
        applyDraft(targetAgent.draft.value, for: targetAgentId)
    }

    private func removeDraftImage(_ key: String) {
        guard !key.isEmpty else { return }
        runtime.chat.removeDraftImage(agent: activeAgent, key: key)
    }

    private func clearDraftAttachments() {
        let targetAgent = activeAgent
        let targetAgentId = currentBoundAgentId ?? ObjectIdentifier(targetAgent as AnyObject)
        runtime.chat.clearDraftAttachments(agent: targetAgent)
        draftImages = []
        draftFiles = []
        clearStagedTempFiles(for: targetAgentId)
    }

    private func pruneStagedTempFiles(for agentId: ObjectIdentifier, keepingPendingURIs activePending: Set<String>) {
        guard var observed = observedPendingURIs[agentId] else { return }
        var toDelete: [URL] = []
        for (uri, entry) in stagedTempFiles
        where entry.agentId == agentId && !activePending.contains(uri) && observed.contains(uri) {
            toDelete.append(entry.url)
            stagedTempFiles.removeValue(forKey: uri)
            observed.remove(uri)
        }
        observedPendingURIs[agentId] = observed.isEmpty ? nil : observed
        guard !toDelete.isEmpty else { return }
        Self.deleteFilesInBackground(toDelete)
    }

    private func clearStagedTempFiles(for agentId: ObjectIdentifier) {
        var toDelete: [URL] = []
        for (uri, entry) in stagedTempFiles where entry.agentId == agentId {
            toDelete.append(entry.url)
            stagedTempFiles.removeValue(forKey: uri)
        }
        observedPendingURIs.removeValue(forKey: agentId)
        guard !toDelete.isEmpty else { return }
        Self.deleteFilesInBackground(toDelete)
    }

    private func cleanupAllStagedTempFiles() {
        let tracked = stagedTempFiles.values.map(\.url)
        stagedTempFiles.removeAll()
        observedPendingURIs.removeAll()
        let dir = tempAttachmentsDir
        Task.detached(priority: .utility) {
            let fm = FileManager.default
            for url in tracked {
                try? fm.removeItem(at: url)
            }
            if let contents = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
                for url in contents {
                    try? fm.removeItem(at: url)
                }
            }
        }
    }

    private static func deleteFilesInBackground(_ urls: [URL]) {
        guard !urls.isEmpty else { return }
        Task.detached(priority: .utility) {
            let fm = FileManager.default
            for url in urls {
                try? fm.removeItem(at: url)
            }
        }
    }

    private static func sanitizedFileExtension(_ raw: String) -> String {
        let cleaned = raw
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .trimmingCharacters(in: CharacterSet(charactersIn: "."))
            .filter { $0.isASCII && ($0.isLetter || $0.isNumber) }
        return cleaned.isEmpty ? "jpg" : String(cleaned.prefix(8))
    }

    private func clearInputDraft() {
        draftSaveTask?.cancel()
        runtime.chat.setDraftText(agent: activeAgent, text: "")
        input = ""
        Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await self.runtime.settings.updateDraftText(text: "")
            } catch {
                self.logWarn("clear draft failed: \(error.localizedDescription)")
            }
        }
    }

    private func sendCurrentInput() async {
        guard !isLoadingConversation else { return }
        let trimmed = input.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasAttachments = hasSendableAttachments
        guard !trimmed.isEmpty || hasAttachments else { return }

        if hasPendingDraftImages {
            return
        }

        #if DEBUG
        if !hasAttachments && trimmed.caseInsensitiveCompare("/demo") == .orderedSame {
            clearInputDraft()
            loadStaticDemoConversation()
            return
        }
        if !hasAttachments && trimmed.caseInsensitiveCompare("/demo-stream") == .orderedSame {
            clearInputDraft()
            startStreamingDemo()
            return
        }
        if isDemoMode && isGenerating {
            let readyImages = draftImages.compactMap { item -> ChatImageAttachment? in
                guard !item.isPending, let path = item.path else { return nil }
                return ChatImageAttachment(id: item.id, path: path)
            }
            pendingSteering = ChatPendingSteering(
                text: trimmed,
                images: readyImages,
                files: draftFiles
            )
            clearInputDraft()
            clearDraftAttachments()
            syncTurnSlots(reset: false)
            return
        }
        if isDemoMode {
            exitDemoMode()
        }
        #endif

        if !hasAttachments && trimmed.caseInsensitiveCompare("/new") == .orderedSame {
            clearInputDraft()
            await startNewConversation()
            return
        }

        if !hasAttachments && trimmed.caseInsensitiveCompare("/compact") == .orderedSame {
            if Self.isRunning(activeAgent.status.value) {
                ChatHaptics.warning()
                return
            }
            let hasCompactable = turns.contains {
                !$0.isCompactedDivider && !$0.userText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            }
            if !hasCompactable {
                ChatHaptics.warning()
                alertTitleKey = "chat.alert.no_compactable_history.title"
                alertMessageKey = "chat.toast.no_compactable_history"
                return
            }
        }

        runtime.chat.setDraftText(agent: activeAgent, text: trimmed)
        if Self.isRunning(activeAgent.status.value) {
            if activeAgent.enqueueSteering() {
                hadLiveSteering = true
                clearInputDraft()
                return
            }
        }

        hadLiveSteering = false
        let targetTurnId = turns.count
        pendingViewportAnchor = makeViewportAnchor(turnId: targetTurnId, followOnGeneration: true)
        isGenerating = true
        syncTurnSlots(reset: false)

        let startResult = activeAgent.stream()
        if startResult != .started {
            if startResult == .busy {
                ChatHaptics.warning()
            }
            pendingViewportAnchor = nil
            isGenerating = Self.isRunning(activeAgent.status.value)
            syncTurnSlots(reset: false)
            return
        }

        clearInputDraft()
        expandedActionTurnId = nil
        expandedActionSource = nil
        syncTurnSlots(reset: false)
    }

    private func stopGenerating() async {
        #if DEBUG
        if isDemoMode {
            demoStreamTask?.cancel()
            demoStreamTask = nil
            isGenerating = false
            activeThinkingKey = nil
            if let steering = pendingSteering {
                input = input.isEmpty ? steering.text : "\(input)\n\(steering.text)"
                pendingSteering = nil
            }
            syncTurnSlots(reset: false)
            return
        }
        #endif

        guard isGenerating else { return }
        activeAgent.stop()
        isGenerating = Self.isRunning(activeAgent.status.value)
        await applyConversation(activeAgent.conversation.value, isRestoring: true)
    }

    private func undoSteering() {
        #if DEBUG
        if isDemoMode {
            if let steering = pendingSteering {
                input = input.isEmpty ? steering.text : "\(input)\n\(steering.text)"
                pendingSteering = nil
                syncTurnSlots(reset: false)
            }
            return
        }
        #endif

        hadLiveSteering = false
        guard let removed = activeAgent.clearSteering() else { return }
        restoreSteeringToDraft(removed, agent: activeAgent)
    }

    private func dismissSteering() {
        #if DEBUG
        if isDemoMode {
            pendingSteering = nil
            syncTurnSlots(reset: false)
            return
        }
        #endif

        hadLiveSteering = false
        _ = activeAgent.clearSteering()
        pendingSteering = nil
        syncTurnSlots(reset: false)
    }

    private func restoreSteeringToDraft(_ steering: SteeringMessage, agent: any Agent) {
        let mergedText = runtime.chat.restoreSteeringToDraft(
            agent: agent,
            steering: steering,
            currentInput: input
        )
        input = mergedText
        pendingSteering = nil
        syncTurnSlots(reset: false)
        draftSaveTask?.cancel()
        Task { [weak self] in
            guard let self else { return }
            do {
                _ = try await self.runtime.settings.updateDraftText(text: mergedText)
            } catch {
                self.logWarn("save restored steering draft failed: \(error.localizedDescription)")
            }
        }
    }

    // MARK: - Conversation Lifecycle & Branching

    private func startNewConversation() async {
        #if DEBUG
        exitDemoMode()
        #endif

        let leavingAgentId = currentBoundAgentId ?? ObjectIdentifier(activeAgent as AnyObject)
        let leavingId = runtime.chat.conversationId(conversation: activeAgent.conversation.value)
        cancelAgentObservations()
        currentBoundAgent = nil
        currentBoundAgentId = nil
        hadLiveSteering = false
        draftSaveTask?.cancel()
        conversationBeingLoaded = nil

        let preservedInput = input
        isLoadingConversation = true
        turns = []
        turnSlots = []
        isGenerating = false
        currentConversationId = nil
        currentConversationTitle = nil
        turnBranches = [:]
        userToggledKeys = [:]
        expandedActionTurnId = nil
        expandedActionSource = nil
        activeThinkingKey = nil
        lastPromotedSteeringTurnId = nil
        boundConfigId = nil
        isModelSwitchSheetPresented = false
        contextProgress = nil
        pendingSteering = nil
        draftImages = []
        draftFiles = []
        clearStagedTempFiles(for: leavingAgentId)
        pendingViewportAnchor = nil
        scrollToBottomToken += 1

        defer {
            isLoadingConversation = false
        }

        await refreshSavedConfigs()
        if let leavingId, !leavingId.isEmpty {
            do {
                try await runtime.chat.bindConversationConfigIfUnset(conversationId: leavingId)
            } catch {
                logWarn("bindConversationConfigIfUnset failed leavingId=\(leavingId): \(error.localizedDescription)")
            }
        }

        let newAgent = runtime.agentManager.startNewConversation()
        attachBoundAgent(newAgent)
        if !preservedInput.isEmpty {
            runtime.chat.setDraftText(agent: newAgent, text: preservedInput)
        }
        do {
            try await runtime.settings.updateLastOpenedConversationId(conversationId: "")
        } catch {
            logWarn("clear lastOpenedConversationId failed: \(error.localizedDescription)")
        }
    }

    private func loadConversation(id: String, preferLatestBranch: Bool, preserveAnchor: Bool) async {
        #if DEBUG
        exitDemoMode()
        #endif

        let targetId: String
        if preferLatestBranch {
            targetId = (try? await runtime.chat.resolveLatestBranchId(conversationId: id)) ?? id
        } else {
            targetId = id
        }

        let leavingId = runtime.chat.conversationId(conversation: activeAgent.conversation.value)
        draftSaveTask?.cancel()
        conversationBeingLoaded = targetId
        if !preserveAnchor {
            pendingViewportAnchor = nil
        }
        isLoadingConversation = true

        defer {
            isLoadingConversation = false
            if runtime.chat.conversationId(conversation: activeAgent.conversation.value) != targetId {
                conversationBeingLoaded = nil
            }
            if currentBoundAgent == nil {
                attachBoundAgent(runtime.agentManager.main)
            }
        }

        do {
            guard let record = try await runtime.conversations.getConversation(id: targetId) else {
                conversationBeingLoaded = nil
                try? await runtime.settings.updateLastOpenedConversationId(conversationId: "")
                return
            }

            if leavingId != targetId {
                cancelAgentObservations()
                currentBoundAgent = nil
                currentBoundAgentId = nil
                if let leavingId, !leavingId.isEmpty {
                    try? await runtime.chat.bindConversationConfigIfUnset(conversationId: leavingId)
                }
            }

            let targetAgent = try await runtime.agentManager.switchTo(conversationId: targetId)
            attachBoundAgent(targetAgent)

            let rawTitle = record.summary.title.trimmingCharacters(in: .whitespacesAndNewlines)
            let liveSteering: ChatPendingSteering?
            if Self.isRunning(targetAgent.status.value),
               let steering = targetAgent.steering.value,
               steering.isNotEmpty {
                hadLiveSteering = true
                liveSteering = Self.mapSteering(steering)
            } else {
                hadLiveSteering = false
                liveSteering = nil
            }

            currentConversationId = targetId
            currentConversationTitle = rawTitle.isEmpty ? nil : rawTitle
            boundConfigId = record.configId.isEmpty ? nil : record.configId
            userToggledKeys = [:]
            expandedActionTurnId = nil
            expandedActionSource = nil
            lastPromotedSteeringTurnId = nil
            isModelSwitchSheetPresented = false
            pendingSteering = liveSteering
            isGenerating = Self.isRunning(targetAgent.status.value)

            if !Self.isRunning(targetAgent.status.value),
               let stranded = targetAgent.clearSteering() {
                restoreSteeringToDraft(stranded, agent: targetAgent)
            }

            await applyConversation(targetAgent.conversation.value, isRestoring: true)
            try? await runtime.settings.updateLastOpenedConversationId(conversationId: targetId)
            _ = try? await runtime.conversations.setHasUnread(conversationId: targetId, hasUnread: false)
        } catch {
            conversationBeingLoaded = nil
            logWarn("loadConversation failed id=\(targetId): \(error.localizedDescription)")
        }
    }

    func deleteConversation(_ id: String) async {
        await deleteConversationNow(id: id)
    }

    private func deleteConversationNow(id: String) async {
        let groupIds = (try? await runtime.conversations.branchGroupIds(id: id)) ?? [id]
        let currentOpenId = runtime.chat.conversationId(conversation: activeAgent.conversation.value)
        let deletingCurrent = id == currentOpenId || (currentOpenId != nil && groupIds.contains(currentOpenId!))
        if deletingCurrent {
            await startNewConversation()
        }
        for branchId in groupIds {
            runtime.agentManager.destroy(conversationId: branchId)
        }
        do {
            try await runtime.conversations.deleteConversation(id: id)
        } catch {
            logWarn("deleteConversation failed id=\(id): \(error.localizedDescription)")
        }
    }

    private func regenerateAt(turnId: Int) async {
        if isGenerating {
            ChatHaptics.impactLight()
            return
        }
        #if DEBUG
        if isDemoMode { return }
        #endif
        guard let currentId = runtime.chat.conversationId(conversation: activeAgent.conversation.value) else { return }
        do {
            guard let result = try await runtime.conversations.forkAtTurn(
                sourceId: currentId,
                turnIndex: Int32(turnId),
                kind: .regenerate,
                now: Int64(Date().timeIntervalSince1970 * 1000)
            ) else {
                return
            }
            let preservedKeys = userToggledKeys.filter { key, _ in
                let prefix = key.split(separator: "_").first.flatMap { Int($0) } ?? 0
                return prefix < turnId
            }
            pendingViewportAnchor = makeViewportAnchor(turnId: turnId, followOnGeneration: true)
            await loadConversation(id: result.newConversationId, preferLatestBranch: false, preserveAnchor: true)
            userToggledKeys = preservedKeys
            syncTurnSlots(reset: false)
            runtime.chat.restoreDraft(
                agent: activeAgent,
                text: result.promptText,
                images: result.images,
                files: result.files
            )
            if activeAgent.stream() == .started {
                input = ""
            }
        } catch {
            logWarn("regenerateAt failed turnId=\(turnId): \(error.localizedDescription)")
        }
    }

    private func forkAt(turnId: Int) async {
        if isGenerating {
            ChatHaptics.impactLight()
            return
        }
        #if DEBUG
        if isDemoMode { return }
        #endif
        guard let currentId = runtime.chat.conversationId(conversation: activeAgent.conversation.value) else { return }
        do {
            guard let result = try await runtime.conversations.forkAtTurn(
                sourceId: currentId,
                turnIndex: Int32(turnId),
                kind: .fork,
                now: Int64(Date().timeIntervalSince1970 * 1000)
            ) else {
                return
            }
            let preservedKeys = userToggledKeys.filter { key, _ in
                let prefix = key.split(separator: "_").first.flatMap { Int($0) } ?? 0
                return prefix < turnId
            }
            pendingViewportAnchor = makeViewportAnchor(turnId: turnId, followOnGeneration: false)
            await loadConversation(id: result.newConversationId, preferLatestBranch: false, preserveAnchor: true)
            userToggledKeys = preservedKeys
            syncTurnSlots(reset: false)
            ChatHaptics.impactLight()
        } catch {
            logWarn("forkAt failed turnId=\(turnId): \(error.localizedDescription)")
        }
    }

    private func rewindAt(turnId: Int) async {
        if isGenerating {
            ChatHaptics.impactLight()
            return
        }
        #if DEBUG
        if isDemoMode { return }
        #endif
        guard let currentId = runtime.chat.conversationId(conversation: activeAgent.conversation.value) else { return }
        do {
            guard let result = try await runtime.conversations.forkAtTurn(
                sourceId: currentId,
                turnIndex: Int32(turnId),
                kind: .rewind,
                now: Int64(Date().timeIntervalSince1970 * 1000)
            ) else {
                return
            }
            let preservedKeys = userToggledKeys.filter { key, _ in
                let prefix = key.split(separator: "_").first.flatMap { Int($0) } ?? 0
                return prefix < turnId
            }
            await loadConversation(id: result.newConversationId, preferLatestBranch: false, preserveAnchor: false)
            runtime.chat.restoreDraft(
                agent: activeAgent,
                text: result.promptText,
                images: result.images,
                files: result.files
            )
            input = result.promptText
            expandedActionTurnId = nil
            expandedActionSource = nil
            userToggledKeys = preservedKeys
            scrollToBottomToken += 1
            syncTurnSlots(reset: false)
        } catch {
            logWarn("rewindAt failed turnId=\(turnId): \(error.localizedDescription)")
        }
    }

    private func switchTurnBranch(turnId: Int, delta: Int) async {
        if isGenerating {
            ChatHaptics.impactLight()
            return
        }
        guard let branch = turnBranches[turnId],
              branch.total > 1
        else {
            return
        }
        let targetIndex = (branch.current - 1) + delta
        guard branch.variantConversationIds.indices.contains(targetIndex) else { return }

        #if DEBUG
        if isDemoMode && currentConversationId == DebugChatDemo.staticConversationId {
            demoBranchVariant = targetIndex + 1
            turns = DebugChatDemo.makeStaticTurns(branchVariant: demoBranchVariant)
            turnBranches[0] = ChatTurnBranch(
                current: demoBranchVariant,
                total: 2,
                variantConversationIds: branch.variantConversationIds
            )
            pendingViewportAnchor = makeViewportAnchor(turnId: turnId, followOnGeneration: false)
            syncTurnSlots(reset: false)
            ChatHaptics.impactLight()
            return
        }
        #endif

        let targetId = branch.variantConversationIds[targetIndex]
        guard targetId != currentConversationId else { return }
        pendingViewportAnchor = makeViewportAnchor(turnId: turnId, followOnGeneration: false)
        await loadConversation(id: targetId, preferLatestBranch: false, preserveAnchor: true)
    }

    // MARK: - Model Config Actions

    private func selectConfig(_ configId: String) async {
        if let currentId = currentConversationId, !currentId.isEmpty {
            boundConfigId = configId
            activeAgent.bindConfig(configId: configId)
            do {
                try await runtime.conversations.updateConfigId(conversationId: currentId, configId: configId)
            } catch {
                logWarn("updateConfigId failed: \(error.localizedDescription)")
            }
        } else {
            boundConfigId = nil
            activeAgent.bindConfig(configId: "")
            do {
                _ = try await runtime.settings.setActiveLlmConfig(configId: configId)
                globalActiveConfigId = configId
                onConfigsMutated()
            } catch {
                logWarn("setActiveLlmConfig failed: \(error.localizedDescription)")
            }
        }
    }

    private func selectModel(configId: String, modelId: String) async {
        let trimmedConfig = configId.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedModel = modelId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedConfig.isEmpty, !trimmedModel.isEmpty else { return }

        savedConfigs = savedConfigs.map { option in
            guard option.id == trimmedConfig else { return option }
            return ChatConfigOption(
                id: option.id,
                name: option.name,
                provider: option.provider,
                model: trimmedModel,
                protocolId: option.protocolId,
                thinkingLevel: option.thinkingLevel,
                availableModels: option.availableModels
            )
        }
        do {
            _ = try await runtime.settings.updateConfigModel(
                configId: trimmedConfig,
                modelId: trimmedModel,
                nowMs: Int64(Date().timeIntervalSince1970 * 1000)
            )
            onConfigsMutated()
        } catch {
            logWarn("updateConfigModel failed: \(error.localizedDescription)")
        }
    }

    private func updateThinkingLevel(configId: String, wireValue: String) async {
        let trimmedConfig = configId.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedWire = wireValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedConfig.isEmpty else { return }

        savedConfigs = savedConfigs.map { option in
            guard option.id == trimmedConfig else { return option }
            return ChatConfigOption(
                id: option.id,
                name: option.name,
                provider: option.provider,
                model: option.model,
                protocolId: option.protocolId,
                thinkingLevel: trimmedWire,
                availableModels: option.availableModels
            )
        }
        do {
            _ = try await runtime.settings.updateThinkingLevel(
                configId: trimmedConfig,
                wireValue: trimmedWire,
                nowMs: Int64(Date().timeIntervalSince1970 * 1000)
            )
            onConfigsMutated()
        } catch {
            logWarn("updateThinkingLevel failed: \(error.localizedDescription)")
        }
    }

    // MARK: - Debug Mock & Streaming Demo

    #if DEBUG
    private func exitDemoMode() {
        demoStreamTask?.cancel()
        demoStreamTask = nil
        isDemoMode = false
    }

    private func loadStaticDemoConversation() {
        demoStreamTask?.cancel()
        demoStreamTask = nil
        isDemoMode = true
        demoBranchVariant = 1

        isLoadingConversation = false
        isGenerating = false
        currentConversationId = DebugChatDemo.staticConversationId
        currentConversationTitle = "Demo Conversation"
        userToggledKeys = [:]
        expandedActionTurnId = nil
        expandedActionSource = nil
        activeThinkingKey = nil
        lastPromotedSteeringTurnId = nil
        pendingSteering = nil
        pendingViewportAnchor = nil
        contextProgress = 0.42
        turns = DebugChatDemo.makeStaticTurns(branchVariant: 1)
        turnBranches = DebugChatDemo.staticBranches
        syncTurnSlots(reset: true)
        scrollToBottomToken += 1
    }

    private func startStreamingDemo() {
        demoStreamTask?.cancel()
        isDemoMode = true
        isLoadingConversation = false
        expandedActionTurnId = nil
        expandedActionSource = nil
        pendingSteering = nil
        lastPromotedSteeringTurnId = nil

        let isNewDemoSession = currentConversationId != DebugChatDemo.streamingConversationId
        if isNewDemoSession {
            currentConversationId = DebugChatDemo.streamingConversationId
            currentConversationTitle = "Streaming Demo"
            userToggledKeys = [:]
            turnBranches = [:]
            turns = [
                ChatTurn(
                    id: 0,
                    turnKey: "demo_stream_t0",
                    userText: "Previous historical turn (remains untouched while Turn 1 streams).",
                    imageCount: 0,
                    fileCount: 0,
                    blocks: [
                        .text(
                            id: "demo_stream_t0_txt",
                            text: "This historical turn stays above the active Safe Zone so you can scroll up at any time during streaming to verify user-drag pause and the floating Scroll-to-Bottom button."
                        ),
                    ],
                    isCompactedDivider: false,
                    isCompacting: false
                ),
            ]
            syncTurnSlots(reset: true)
        }

        let targetTurnId = turns.count
        let initialTurn = ChatTurn(
            id: targetTurnId,
            turnKey: "demo_stream_t\(targetTurnId)",
            userText: "Run /demo-stream: top-anchor this prompt, stream Thinking + 2 tools, then auto-seal into Wrapped 3 steps.",
            imageCount: 0,
            fileCount: 0,
            blocks: [],
            isCompactedDivider: false,
            isCompacting: false
        )

        isGenerating = true
        contextProgress = 0.18
        pendingViewportAnchor = makeViewportAnchor(turnId: targetTurnId, followOnGeneration: true)
        turns.append(initialTurn)
        syncTurnSlots(reset: false)

        demoStreamTask = Task { [weak self] in
            await self?.runStreamingDemoScript(turnId: targetTurnId)
        }
    }

    private func runStreamingDemoScript(turnId: Int) async {
        func updateDemoTurn(_ blocks: [ChatTurnBlock]) {
            guard let idx = turns.firstIndex(where: { $0.id == turnId }) else { return }
            let existing = turns[idx]
            turns[idx] = ChatTurn(
                id: existing.id,
                turnKey: existing.turnKey,
                userText: existing.userText,
                imageCount: existing.imageCount,
                fileCount: existing.fileCount,
                blocks: blocks,
                isCompactedDivider: false,
                isCompacting: false
            )
            refreshActiveThinkingKey()
            syncTurnSlots(reset: false)
        }

        do {
            try await Task.sleep(for: .milliseconds(250))

            // Phase 1: Stream Thinking block (auto-expanded + auto-scroll-to-end)
            var thinkingText = ""
            for chunk in DebugChatDemo.streamingThinkingChunks {
                try Task.checkCancellation()
                thinkingText += chunk
                updateDemoTurn([
                    .thinking(id: "stream_\(turnId)_think", text: thinkingText, isComplete: false),
                ])
                try await Task.sleep(for: .milliseconds(320))
            }

            let completedThinking = ChatTurnBlock.thinking(
                id: "stream_\(turnId)_think",
                text: thinkingText,
                isComplete: true
            )

            // Phase 2: Tool 1 (shell — auto-expandable; Thinking auto-collapses because it has a successor)
            let tool1Running = ChatTurnBlock.tool(
                id: "stream_\(turnId)_tool1",
                name: "shell",
                label: "Shell",
                state: .running,
                argumentsJson: #"{"command":"git status -sb && swift --version"}"#,
                resultText: nil,
                failedReason: nil
            )
            updateDemoTurn([completedThinking, tool1Running])
            contextProgress = 0.28
            try await Task.sleep(for: .milliseconds(900))

            let tool1Done = ChatTurnBlock.tool(
                id: "stream_\(turnId)_tool1",
                name: "shell",
                label: "Shell",
                state: .succeeded,
                argumentsJson: #"{"command":"git status -sb && swift --version"}"#,
                resultText: "## feature/swiftui-chat\nApple Swift version 6.2 (arm64-apple-ios26.0)",
                failedReason: nil
            )
            updateDemoTurn([completedThinking, tool1Done])
            try await Task.sleep(for: .milliseconds(450))

            // Phase 3: Tool 2 (read_file — Tool 1 auto-collapses because it has a successor)
            let tool2Running = ChatTurnBlock.tool(
                id: "stream_\(turnId)_tool2",
                name: "read_file",
                label: "Read File",
                state: .running,
                argumentsJson: #"{"path":"appleApp/Zafiro/Features/Chat/ChatListView.swift"}"#,
                resultText: nil,
                failedReason: nil
            )
            updateDemoTurn([completedThinking, tool1Done, tool2Running])
            contextProgress = 0.36
            try await Task.sleep(for: .milliseconds(800))

            let tool2Done = ChatTurnBlock.tool(
                id: "stream_\(turnId)_tool2",
                name: "read_file",
                label: "Read File",
                state: .succeeded,
                argumentsJson: #"{"path":"appleApp/Zafiro/Features/Chat/ChatListView.swift"}"#,
                resultText: "Verified ScrollPosition + Safe Zone + TurnSectionMapper.",
                failedReason: nil
            )
            updateDemoTurn([completedThinking, tool1Done, tool2Done])
            try await Task.sleep(for: .milliseconds(400))

            // Phase 4: Stream Assistant Text -> automatically SEALS the 3 steps into "Wrapped 3 steps"!
            var answerText = ""
            for paragraph in DebugChatDemo.streamingAnswerParagraphs {
                for word in paragraph.split(separator: " ", omittingEmptySubsequences: false) {
                    try Task.checkCancellation()
                    answerText += (answerText.isEmpty || answerText.hasSuffix("\n")) ? String(word) : " \(word)"
                    updateDemoTurn([
                        completedThinking,
                        tool1Done,
                        tool2Done,
                        .text(id: "stream_\(turnId)_text", text: answerText),
                    ])
                    try await Task.sleep(for: .milliseconds(45))
                }
            }

            contextProgress = 0.48
            isGenerating = false
            activeThinkingKey = nil
            syncTurnSlots(reset: false)

            // If user queued a steering message during the demo, promote it to verify Steering Safe Zone!
            if let queued = pendingSteering, !queued.isEmpty {
                pendingSteering = nil
                let nextId = turns.count
                lastPromotedSteeringTurnId = nextId
                turns.append(
                    ChatTurn(
                        id: nextId,
                        turnKey: "demo_stream_t\(nextId)",
                        userText: queued.text,
                        images: queued.images,
                        files: queued.files,
                        blocks: [
                            .text(
                                id: "demo_stream_t\(nextId)_reply",
                                text: "Promoted queued steering message cleanly with previous turn height subtracted from the Safe Zone."
                            ),
                        ],
                        isCompactedDivider: false,
                        isCompacting: false
                    )
                )
                syncTurnSlots(reset: false)
            }
        } catch is CancellationError {
            isGenerating = false
            activeThinkingKey = nil
            syncTurnSlots(reset: false)
        } catch {
            isGenerating = false
            activeThinkingKey = nil
            syncTurnSlots(reset: false)
        }
    }
    #endif

    // MARK: - Helpers

    private func copyToPasteboard(_ text: String) {
        #if os(iOS)
        UIPasteboard.general.string = text
        #elseif os(macOS)
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        #endif
    }

    private func logWarn(_ message: String) {
        runtime.logs.log(
            level: .warn,
            tag: "niki914_zafiro_ChatStore",
            message: message
        )
    }

    private static func isRunning(_ state: any AgentState) -> Bool {
        switch onEnum(of: state) {
        case .idle:
            return false
        case .generating, .thinking, .toolRunning, .waitingApproval, .stopping:
            return true
        }
    }

    private static func mapSteering(_ steering: SteeringMessage) -> ChatPendingSteering {
        let images = steering.images.enumerated().map { index, image in
            ChatImageAttachment(
                id: "steering:img:\(index):\(image.path)",
                path: image.path,
                mimeType: image.mimeType
            )
        }
        let files = steering.files.enumerated().map { index, file in
            ChatFileAttachment(
                id: "steering:file:\(index):\(file.path)",
                path: file.path
            )
        }
        return ChatPendingSteering(
            text: steering.text,
            images: images,
            files: files
        )
    }
}
