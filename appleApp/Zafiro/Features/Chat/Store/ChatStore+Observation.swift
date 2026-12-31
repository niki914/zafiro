import Foundation
@preconcurrency import ZafiroCore

extension ChatStore {
    func startIfNeeded() {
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

    func observeMainAgent() {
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

    func cancelAgentObservations() {
        detachApprover()
        for task in agentObserveTasks {
            task.cancel()
        }
        agentObserveTasks.removeAll()
    }

    func attachBoundAgent(_ agent: any Agent) {
        let identifier = ObjectIdentifier(agent as AnyObject)
        if currentBoundAgentId == identifier { return }
        cancelAgentObservations()
        currentBoundAgent = agent
        currentBoundAgentId = identifier
        attachApprover(to: agent)
        hadLiveSteering = agent.steering.value?.isNotEmpty == true
        applyDraft(agent.draft.value, for: identifier)

        let statusTask = Task { [weak self] in
            var wasRunning = Self.isRunning(agent.status.value)
            var wasWaitingApproval = false
            if case .waitingApproval = onEnum(of: agent.status.value) {
                wasWaitingApproval = true
            }
            for await status in agent.status {
                guard !Task.isCancelled, let self else { return }
                #if DEBUG
                if self.isDemoMode { continue }
                #endif
                let nowRunning = Self.isRunning(status)
                let nowWaitingApproval: Bool
                if case .waitingApproval = onEnum(of: status) {
                    nowWaitingApproval = true
                } else {
                    nowWaitingApproval = false
                }
                if self.isGenerating != nowRunning {
                    self.isGenerating = nowRunning
                    self.syncTurnSlots(reset: false)
                }
                if wasWaitingApproval && !nowWaitingApproval {
                    self.clearPendingApproval(resolving: .abstain)
                }
                if wasRunning && !nowRunning {
                    self.clearPendingApproval(resolving: .abstain)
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
                wasWaitingApproval = nowWaitingApproval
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

    func restoreStartupStateIfNeeded() async {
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

    func refreshDisplayPreferences() async {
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

    func applyDisplayPreferences(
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

    func refreshSavedConfigs() async {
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
}
