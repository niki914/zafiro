import Foundation
@preconcurrency import ZafiroCore

extension ConversationsStore {
    func startObservingIfNeeded() {
        guard let runtime else { return }
        if hasStartedObserving {
            Task { [weak self] in
                await self?.refreshPinned()
            }
            return
        }
        hasStartedObserving = true

        latestActiveStates = runtime.agentManager.activeStates.value

        let conversationsFlow = runtime.conversations.observeConversations()
        let conversationsTask = Task { [weak self] in
            for await summaries in conversationsFlow {
                guard !Task.isCancelled, let self else { return }
                let mapped = summaries.map(ConversationListItem.init(summary:))
                let pinned = await self.loadPinnedSafely()
                guard !Task.isCancelled else { return }

                self.state.isLoading = false
                self.state.conversations = mapped
                self.state.pinnedConversations = pinned
                self.state.runStates = Self.calculateRunStates(
                    conversations: mapped,
                    activeStates: self.latestActiveStates
                )
                self.state.errorMessage = nil
                self.pruneSelectionAgainstCurrentConversations()
                self.rebuildDerivedCollections()
            }
        }

        let activeStatesFlow = runtime.agentManager.activeStates
        let statesTask = Task { [weak self] in
            for await activeStates in activeStatesFlow {
                guard !Task.isCancelled, let self else { return }
                self.latestActiveStates = activeStates
                let updatedRunStates = Self.calculateRunStates(
                    conversations: self.state.conversations,
                    activeStates: activeStates
                )
                if self.state.runStates != updatedRunStates {
                    self.state.runStates = updatedRunStates
                }
            }
        }

        observeTasks = [conversationsTask, statesTask]
    }

    func rebuildDerivedCollections(now: Date = Date()) {
        let effectiveItems: [ConversationListItem]
        var snippetsById: [String: String] = [:]
        if state.isSearchingActive {
            effectiveItems = state.searchResults.map(\.item)
            snippetsById.reserveCapacity(state.searchResults.count)
            for hit in state.searchResults {
                if let snippet = hit.matchedSnippet, !snippet.isEmpty {
                    snippetsById[hit.item.id] = snippet
                }
            }
        } else {
            effectiveItems = state.conversations
        }

        state.pinnedIdSet = Set(state.pinnedConversations.map(\.id))
        state.searchSnippetsById = snippetsById
        state.sections = ConversationTimelineGrouping.group(
            conversations: effectiveItems,
            pinned: state.pinnedConversations,
            now: now
        )
    }

    func exitSearch() {
        searchTask?.cancel()
        searchTask = nil
        let needsRebuild = state.isSearchingActive || !state.searchResults.isEmpty || !state.searchSnippetsById.isEmpty
        if state.isSearchActive {
            state.isSearchActive = false
        }
        if !state.searchQuery.isEmpty {
            state.searchQuery = ""
        }
        if state.isSearching {
            state.isSearching = false
        }
        if !state.searchResults.isEmpty {
            state.searchResults = []
        }
        if needsRebuild {
            rebuildDerivedCollections()
        }
    }

    func updateSearchQuery(_ query: String) {
        if state.isSelecting && !query.isEmpty {
            state.isSelecting = false
            state.selectedIds = []
            state.isBatchDeleteConfirmationPresented = false
        } else if state.searchQuery == query {
            return
        }
        let wasSearchingActive = state.isSearchingActive
        state.searchQuery = query
        searchTask?.cancel()
        searchTask = nil

        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            let needsRebuild = wasSearchingActive || state.isSearching || !state.searchResults.isEmpty || !state.searchSnippetsById.isEmpty
            if state.isSearching {
                state.isSearching = false
            }
            if !state.searchResults.isEmpty {
                state.searchResults = []
            }
            if needsRebuild {
                rebuildDerivedCollections()
            }
            return
        }

        state.isSearching = true
        searchTask = Task { [weak self] in
            do {
                try await Task.sleep(for: .milliseconds(250))
            } catch {
                return
            }
            guard !Task.isCancelled, let self else { return }
            await self.performSearch(query: query)
        }
    }

    func performSearch(query: String) async {
        guard let runtime else {
            let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
            let hits = state.conversations.compactMap { item -> ConversationSearchHit? in
                let inTitle = item.cleanTitle.localizedCaseInsensitiveContains(trimmed)
                let inBody = item.lastMessagePreview.localizedCaseInsensitiveContains(trimmed)
                guard inTitle || inBody else { return nil }
                return ConversationSearchHit(
                    item: item,
                    matchedSnippet: inBody ? item.lastMessagePreview : nil,
                    matchedInTitle: inTitle,
                    matchedInBody: inBody
                )
            }
            guard state.searchQuery == query else { return }
            state.isSearching = false
            state.searchResults = hits
            rebuildDerivedCollections()
            return
        }

        do {
            let results = try await runtime.conversations.searchConversations(query: query)
            guard !Task.isCancelled, state.searchQuery == query else { return }
            state.isSearching = false
            state.searchResults = results.map(ConversationSearchHit.init(result:))
            rebuildDerivedCollections()
        } catch {
            guard !Task.isCancelled, state.searchQuery == query else { return }
            state.isSearching = false
            state.searchResults = []
            rebuildDerivedCollections()
            logWarn("searchConversations failed query=\(query): \(error.localizedDescription)")
        }
    }

    func clearUnread(_ id: String) async {
        guard let runtime else { return }
        do {
            _ = try await runtime.conversations.setHasUnread(conversationId: id, hasUnread: false)
        } catch {
            logWarn("setHasUnread failed id=\(id): \(error.localizedDescription)")
        }
    }

    func refreshPinned() async {
        let pinned = await loadPinnedSafely()
        if state.pinnedConversations != pinned {
            state.pinnedConversations = pinned
            rebuildDerivedCollections()
        }
    }

    func logWarn(_ message: String) {
        runtime?.logs.log(
            level: .warn,
            tag: "niki914_zafiro_ConversationsStore",
            message: message
        )
    }

    private func pruneSelectionAgainstCurrentConversations() {
        guard !state.selectedIds.isEmpty else { return }
        let validIds = Set(state.conversations.map(\.id))
        let pruned = state.selectedIds.intersection(validIds)
        if pruned != state.selectedIds {
            state.selectedIds = pruned
        }
    }

    private func loadPinnedSafely() async -> [ConversationPinnedItem] {
        guard let runtime else { return state.pinnedConversations }
        do {
            let appState = try await runtime.settings.loadAppState()
            return appState.pinnedConversations.map(ConversationPinnedItem.init(pinned:))
        } catch {
            logWarn("loadAppState for pinned conversations failed: \(error.localizedDescription)")
            return []
        }
    }

    private static func calculateRunStates(
        conversations: [ConversationListItem],
        activeStates: [String: any AgentState]
    ) -> [String: ConversationRunState] {
        var result: [String: ConversationRunState] = [:]
        for item in conversations {
            let runState: ConversationRunState
            if let agentState = activeStates[item.id] {
                switch onEnum(of: agentState) {
                case .waitingApproval:
                    runState = .waitingApproval
                case .generating, .thinking, .toolRunning, .stopping:
                    runState = .running
                case .idle:
                    runState = item.hasUnread ? .unreadCompleted : .idle
                }
            } else {
                runState = item.hasUnread ? .unreadCompleted : .idle
            }
            if runState != .idle {
                result[item.id] = runState
            }
        }
        return result
    }
}
