import Foundation
@preconcurrency import ZafiroCore

extension ChatStore {
    func startNewConversation() async {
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

    func loadConversation(id: String, preferLatestBranch: Bool, preserveAnchor: Bool) async {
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

    func deleteConversationNow(id: String) async {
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

    func regenerateAt(turnId: Int) async {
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

    func forkAt(turnId: Int) async {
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

    func rewindAt(turnId: Int) async {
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

    func switchTurnBranch(turnId: Int, delta: Int) async {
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
}
