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
        var alwaysShowMessageActions: Bool = true
        var savedConfigs: [ChatConfigOption] = []
        var globalActiveConfigId: String = ""
        var boundConfigId: String? = nil
        var isModelSwitchSheetPresented: Bool = false
        var contextProgress: Double? = nil
        var pendingSteering: ChatPendingSteering? = nil
        var previewTarget: ChatTextPreviewTarget? = nil
        var toastMessageKey: String? = nil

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
            if input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return .stop
            }
            return .steer
        }
    }

    enum Intent {
        case onAppear
        case refreshConfigs
        case inputChanged(String)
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
        case dismissToast
    }

    private let runtime: ZafiroAppleRuntime
    private let onConfigsMutated: () -> Void
    private(set) var state = State()

    private var hasStartedObserving = false
    private var startupRestoreAttempted = false
    private var mainFlowTask: Task<Void, Never>?
    private var agentObserveTasks: [Task<Void, Never>] = []
    private var draftSaveTask: Task<Void, Never>?
    private var toastClearTask: Task<Void, Never>?
    private var currentBoundAgent: (any Agent)?
    private var currentBoundAgentId: ObjectIdentifier?
    private var conversationBeingLoaded: String?
    private var hadLiveSteering: Bool = false

    private var activeAgent: any Agent {
        currentBoundAgent ?? runtime.agentManager.main
    }

    init(
        runtime: ZafiroAppleRuntime,
        onConfigsMutated: @escaping () -> Void
    ) {
        self.runtime = runtime
        self.onConfigsMutated = onConfigsMutated
    }

    func shutdown() {
        mainFlowTask?.cancel()
        mainFlowTask = nil
        cancelAgentObservations()
        draftSaveTask?.cancel()
        draftSaveTask = nil
        toastClearTask?.cancel()
        toastClearTask = nil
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
        case .inputChanged(let value):
            onInputChanged(value)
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
                await self?.loadConversation(id: id, preferLatestBranch: true)
            }
        case .deleteConversation(let id):
            Task { [weak self] in
                await self?.deleteConversationNow(id: id)
            }
        case .toggleActionKey(let key, let isExpanded):
            state.userToggledKeys[key] = isExpanded
        case .toggleActionRow(let turnId, let source):
            if state.expandedActionTurnId == turnId && state.expandedActionSource == source {
                state.expandedActionTurnId = nil
                state.expandedActionSource = nil
            } else {
                state.expandedActionTurnId = turnId
                state.expandedActionSource = source
            }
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
                self?.state.isModelSwitchSheetPresented = true
            }
        case .dismissModelSwitchSheet:
            state.isModelSwitchSheetPresented = false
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
            showToast("common.copied")
        case .openPreview(let titleKey, let content):
            guard !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
            state.previewTarget = ChatTextPreviewTarget(titleKey: titleKey, content: content)
        case .dismissPreview:
            state.previewTarget = nil
        case .dismissToast:
            toastClearTask?.cancel()
            state.toastMessageKey = nil
        }
    }

    private func startIfNeeded() {
        if !hasStartedObserving {
            hasStartedObserving = true
            observeMainAgent()
        }
        Task { [weak self] in
            await self?.refreshSavedConfigs()
            await self?.restoreStartupStateIfNeeded()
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

        let statusTask = Task { [weak self] in
            var wasRunning = Self.isRunning(agent.status.value)
            for await status in agent.status {
                guard !Task.isCancelled, let self else { return }
                let nowRunning = Self.isRunning(status)
                self.state.isGenerating = nowRunning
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
                if !self.state.isLoadingConversation {
                    if let active = steeringMsg, active.isNotEmpty {
                        self.hadLiveSteering = true
                        self.state.pendingSteering = Self.mapSteering(active)
                    } else {
                        self.state.pendingSteering = nil
                    }
                }
            }
        }

        let conversationTask = Task { [weak self] in
            for await conversation in agent.conversation {
                guard !Task.isCancelled, let self else { return }
                if !self.state.isLoadingConversation {
                    await self.applyConversation(conversation, isRestoring: false)
                }
            }
        }

        let usageTask = Task { [weak self] in
            for await usage in agent.contextUsage {
                guard !Task.isCancelled, let self else { return }
                self.state.contextProgress = usage.map { Double($0.progress) }
            }
        }

        agentObserveTasks = [statusTask, steeringTask, conversationTask, usageTask]
    }

    private func restoreStartupStateIfNeeded() async {
        guard !startupRestoreAttempted else { return }
        startupRestoreAttempted = true
        do {
            let appState = try await runtime.settings.loadAppState()
            state.alwaysShowMessageActions = appState.alwaysShowMessageActions
            if !appState.draftText.isEmpty && state.input.isEmpty {
                state.input = appState.draftText
                runtime.chat.setDraftText(agent: activeAgent, text: appState.draftText)
            }
            guard appState.loadLastConversationOnStartup else { return }
            let lastId = appState.lastOpenedConversationId.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !lastId.isEmpty else { return }
            await loadConversation(id: lastId, preferLatestBranch: true)
        } catch {
            logWarn("restoreStartupState failed: \(error.localizedDescription)")
        }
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
            state.savedConfigs = sorted.map(ChatConfigOption.init(config:))
            state.globalActiveConfigId = document.activeId ?? ""
        } catch {
            logWarn("refreshSavedConfigs failed: \(error.localizedDescription)")
        }
    }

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
            title = state.currentConversationTitle
        } else if convId != state.currentConversationId {
            if let firstUser = conversation.turns.first?.userText {
                let candidate = ConversationFormatter.shared.titleFromFirstInput(firstUserInput: firstUser)
                title = candidate.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : candidate
            } else {
                title = nil
            }
        } else {
            title = state.currentConversationTitle
        }

        let isFirstAssignment = state.currentConversationId == nil && convId != nil
        let shouldRecomputeBranches = isRestoring ||
            isLoadedMatch ||
            convId != state.currentConversationId ||
            conversation.turns.count != state.turns.count
        let boundAgentIdBeforeAwait = currentBoundAgentId
        var nextBranches: [Int: ChatTurnBranch] = shouldRecomputeBranches ? [:] : state.turnBranches
        if shouldRecomputeBranches, let convId, !convId.isEmpty, !conversation.turns.isEmpty {
            do {
                let list = try await runtime.chat.computeTurnBranches(
                    conversationId: convId,
                    turns: conversation.turns
                )
                if !isRestoring {
                    guard !Task.isCancelled,
                          !state.isLoadingConversation,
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
            mappedTurns.count > state.turns.count &&
            activeAgent.steering.value == nil
        if isSteeringPromotion {
            hadLiveSteering = false
        }

        if convId != state.currentConversationId {
            state.userToggledKeys = [:]
        }
        state.turns = mappedTurns
        state.currentConversationId = convId
        state.currentConversationTitle = title
        state.turnBranches = nextBranches

        if isFirstAssignment,
           let convId,
           let boundConfig = state.boundConfigId,
           !boundConfig.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            do {
                try await runtime.conversations.updateConfigId(conversationId: convId, configId: boundConfig)
            } catch {
                logWarn("updateConfigId on first assignment failed: \(error.localizedDescription)")
            }
        }
    }

    private func onInputChanged(_ value: String) {
        state.input = value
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

    private func clearInputDraft() {
        draftSaveTask?.cancel()
        runtime.chat.setDraftText(agent: activeAgent, text: "")
        state.input = ""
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
        guard !state.isLoadingConversation else { return }
        let trimmed = state.input.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            showToast("chat.toast.empty_input")
            return
        }

        if trimmed.caseInsensitiveCompare("/new") == .orderedSame {
            clearInputDraft()
            await startNewConversation()
            return
        }

        if trimmed.caseInsensitiveCompare("/compact") == .orderedSame {
            if Self.isRunning(activeAgent.status.value) {
                showToast("chat.toast.generating")
                return
            }
            let hasCompactable = state.turns.contains {
                !$0.isCompactedDivider && !$0.userText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            }
            if !hasCompactable {
                showToast("chat.toast.no_compactable_history")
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
        state.isGenerating = true

        let startResult = activeAgent.stream()
        if startResult != .started {
            if startResult == .busy {
                showToast("chat.toast.generating")
            }
            state.isGenerating = Self.isRunning(activeAgent.status.value)
            return
        }

        clearInputDraft()
        state.expandedActionTurnId = nil
        state.expandedActionSource = nil
    }

    private func stopGenerating() async {
        guard state.isGenerating else { return }
        activeAgent.stop()
        state.isGenerating = Self.isRunning(activeAgent.status.value)
        await applyConversation(activeAgent.conversation.value, isRestoring: true)
    }

    private func undoSteering() {
        hadLiveSteering = false
        guard let removed = activeAgent.clearSteering() else { return }
        restoreSteeringToDraft(removed, agent: activeAgent)
    }

    private func dismissSteering() {
        hadLiveSteering = false
        _ = activeAgent.clearSteering()
        state.pendingSteering = nil
    }

    private func restoreSteeringToDraft(_ steering: SteeringMessage, agent: any Agent) {
        let mergedText = runtime.chat.restoreSteeringToDraft(
            agent: agent,
            steering: steering,
            currentInput: state.input
        )
        state.input = mergedText
        state.pendingSteering = nil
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

    private func startNewConversation() async {
        let leavingId = runtime.chat.conversationId(conversation: activeAgent.conversation.value)
        cancelAgentObservations()
        currentBoundAgent = nil
        currentBoundAgentId = nil
        hadLiveSteering = false
        draftSaveTask?.cancel()
        conversationBeingLoaded = nil

        let preservedInput = state.input
        let preservedAlwaysShow = state.alwaysShowMessageActions
        let preservedConfigs = state.savedConfigs
        let preservedGlobalActive = state.globalActiveConfigId

        state = State(
            input: preservedInput,
            isLoadingConversation: true,
            alwaysShowMessageActions: preservedAlwaysShow,
            savedConfigs: preservedConfigs,
            globalActiveConfigId: preservedGlobalActive
        )

        defer {
            state.isLoadingConversation = false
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

    private func loadConversation(id: String, preferLatestBranch: Bool) async {
        let targetId: String
        if preferLatestBranch {
            targetId = (try? await runtime.chat.resolveLatestBranchId(conversationId: id)) ?? id
        } else {
            targetId = id
        }

        let leavingId = runtime.chat.conversationId(conversation: activeAgent.conversation.value)
        draftSaveTask?.cancel()
        conversationBeingLoaded = targetId
        state.isLoadingConversation = true

        defer {
            state.isLoadingConversation = false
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

            state.currentConversationId = targetId
            state.currentConversationTitle = rawTitle.isEmpty ? nil : rawTitle
            state.boundConfigId = record.configId.isEmpty ? nil : record.configId
            state.userToggledKeys = [:]
            state.expandedActionTurnId = nil
            state.expandedActionSource = nil
            state.isModelSwitchSheetPresented = false
            state.pendingSteering = liveSteering
            state.isGenerating = Self.isRunning(targetAgent.status.value)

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
        guard !state.isGenerating else {
            showToast("chat.toast.generating")
            return
        }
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
            let preservedKeys = state.userToggledKeys.filter { key, _ in
                let prefix = key.split(separator: "_").first.flatMap { Int($0) } ?? 0
                return prefix < turnId
            }
            await loadConversation(id: result.newConversationId, preferLatestBranch: false)
            state.userToggledKeys = preservedKeys
            runtime.chat.restoreDraft(
                agent: activeAgent,
                text: result.promptText,
                images: result.images,
                files: result.files
            )
            if activeAgent.stream() == .started {
                state.input = ""
            }
        } catch {
            logWarn("regenerateAt failed turnId=\(turnId): \(error.localizedDescription)")
        }
    }

    private func forkAt(turnId: Int) async {
        guard !state.isGenerating else {
            showToast("chat.toast.generating")
            return
        }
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
            let preservedKeys = state.userToggledKeys.filter { key, _ in
                let prefix = key.split(separator: "_").first.flatMap { Int($0) } ?? 0
                return prefix < turnId
            }
            await loadConversation(id: result.newConversationId, preferLatestBranch: false)
            state.userToggledKeys = preservedKeys
            showToast("chat.toast.forked")
        } catch {
            logWarn("forkAt failed turnId=\(turnId): \(error.localizedDescription)")
        }
    }

    private func rewindAt(turnId: Int) async {
        guard !state.isGenerating else {
            showToast("chat.toast.generating")
            return
        }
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
            let preservedKeys = state.userToggledKeys.filter { key, _ in
                let prefix = key.split(separator: "_").first.flatMap { Int($0) } ?? 0
                return prefix < turnId
            }
            await loadConversation(id: result.newConversationId, preferLatestBranch: false)
            runtime.chat.restoreDraft(
                agent: activeAgent,
                text: result.promptText,
                images: result.images,
                files: result.files
            )
            state.input = result.promptText
            state.expandedActionTurnId = nil
            state.expandedActionSource = nil
            state.userToggledKeys = preservedKeys
        } catch {
            logWarn("rewindAt failed turnId=\(turnId): \(error.localizedDescription)")
        }
    }

    private func switchTurnBranch(turnId: Int, delta: Int) async {
        guard !state.isGenerating,
              let branch = state.turnBranches[turnId],
              branch.total > 1
        else {
            return
        }
        let targetIndex = (branch.current - 1) + delta
        guard branch.variantConversationIds.indices.contains(targetIndex) else { return }
        let targetId = branch.variantConversationIds[targetIndex]
        guard targetId != state.currentConversationId else { return }
        await loadConversation(id: targetId, preferLatestBranch: false)
    }

    private func selectConfig(_ configId: String) async {
        if let currentId = state.currentConversationId, !currentId.isEmpty {
            state.boundConfigId = configId
            activeAgent.bindConfig(configId: configId)
            do {
                try await runtime.conversations.updateConfigId(conversationId: currentId, configId: configId)
            } catch {
                logWarn("updateConfigId failed: \(error.localizedDescription)")
            }
        } else {
            state.boundConfigId = nil
            activeAgent.bindConfig(configId: "")
            do {
                _ = try await runtime.settings.setActiveLlmConfig(configId: configId)
                state.globalActiveConfigId = configId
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

        state.savedConfigs = state.savedConfigs.map { option in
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

        state.savedConfigs = state.savedConfigs.map { option in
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

    private func showToast(_ key: String) {
        state.toastMessageKey = key
        toastClearTask?.cancel()
        toastClearTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(2))
            guard !Task.isCancelled else { return }
            self?.state.toastMessageKey = nil
        }
    }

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
        ChatPendingSteering(
            text: steering.text,
            imageCount: steering.images.count,
            fileCount: steering.files.count
        )
    }
}
