import Foundation
@preconcurrency import ZafiroCore

extension ChatStore {
    func onInputChanged(_ value: String) {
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

    func clearInputDraft() {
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

    func sendCurrentInput() async {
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

    func stopGenerating() async {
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

    func undoSteering() {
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

    func dismissSteering() {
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

    func restoreSteeringToDraft(_ steering: SteeringMessage, agent: any Agent) {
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
}
