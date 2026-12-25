import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class ConversationsStore {
    struct State: Equatable {
        var isLoading: Bool = true
        var conversations: [ConversationListItem] = []
        var pinnedConversations: [ConversationPinnedItem] = []
        var runStates: [String: ConversationRunState] = [:]
        var errorMessage: String? = nil
        var deleteErrorMessage: String? = nil
        var activeConversationId: String? = nil
        var isSelecting: Bool = false
        var selectedIds: Set<String> = []
        var isSearchActive: Bool = false
        var searchQuery: String = ""
        var isSearching: Bool = false
        var searchResults: [ConversationSearchHit] = []
        var collapsedBuckets: Set<ConversationTimelineBucket> = []
        var renamingConversation: ConversationListItem? = nil
        var renameDraftTitle: String = ""
        var pendingDeleteConversation: ConversationListItem? = nil
        var isBatchDeleteConfirmationPresented: Bool = false
        var pendingOpenConversationId: String? = nil

        // Precomputed derived state to keep view body work minimal.
        var sections: [ConversationTimelineSection] = []
        var pinnedIdSet: Set<String> = []
        var searchSnippetsById: [String: String] = [:]

        var isSearchingActive: Bool {
            !searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }

        var isSearchBarExpanded: Bool {
            isSearchActive || !searchQuery.isEmpty
        }

        var canEnterSelection: Bool {
            !conversations.isEmpty && !isLoading && errorMessage == nil
        }

        func isPinned(_ item: ConversationListItem) -> Bool {
            pinnedIdSet.contains(item.rootId) || pinnedIdSet.contains(item.id)
        }
    }

    enum Intent {
        case onAppear
        case setActiveConversation(String?)
        case clearUnread(String)
        case enterSelection
        case exitSelection
        case toggleSelection(String)
        case toggleBucketCollapsed(ConversationTimelineBucket)
        case setSearchActive(Bool)
        case updateSearchQuery(String)
        case clearSearch
        case requestRename(ConversationListItem)
        case updateRenameDraft(String)
        case cancelRename
        case confirmRename
        case fork(String)
        case setPinned(id: String, pinned: Bool)
        case batchSetPinned(Bool)
        case requestDelete(ConversationListItem)
        case cancelDelete
        case confirmDelete
        case requestBatchDelete
        case cancelBatchDelete
        case confirmBatchDelete
        case dismissDeleteError
        case consumePendingOpenConversation
        case refreshTimelineBuckets
    }

    private let runtime: ZafiroAppleRuntime?
    private let onDeleteActiveConversation: (String) async -> Void
    private(set) var state = State()

    private var hasStartedObserving = false
    private var observeTasks: [Task<Void, Never>] = []
    private var searchTask: Task<Void, Never>?
    private var latestActiveStates: [String: any AgentState] = [:]

    init(
        runtime: ZafiroAppleRuntime,
        onDeleteActiveConversation: @escaping (String) async -> Void
    ) {
        self.runtime = runtime
        self.onDeleteActiveConversation = onDeleteActiveConversation
    }

    #if DEBUG
    private init(previewState: State) {
        self.runtime = nil
        self.onDeleteActiveConversation = { _ in }
        self.state = previewState
        self.rebuildDerivedCollections()
    }
    #endif

    func shutdown() {
        for task in observeTasks {
            task.cancel()
        }
        observeTasks.removeAll()
        searchTask?.cancel()
        searchTask = nil
        hasStartedObserving = false
    }

    func send(_ intent: Intent) {
        switch intent {
        case .onAppear:
            startObservingIfNeeded()
        case .setActiveConversation(let id):
            if state.activeConversationId != id {
                state.activeConversationId = id
            }
        case .clearUnread(let id):
            Task { [weak self] in
                await self?.clearUnread(id)
            }
        case .enterSelection:
            guard state.canEnterSelection else { return }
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
            state.isSelecting = true
            state.selectedIds = []
            state.isBatchDeleteConfirmationPresented = false
            if needsRebuild {
                rebuildDerivedCollections()
            }
        case .exitSelection:
            state.isSelecting = false
            state.selectedIds = []
            state.isBatchDeleteConfirmationPresented = false
        case .toggleSelection(let id):
            if state.selectedIds.contains(id) {
                state.selectedIds.remove(id)
            } else {
                state.selectedIds.insert(id)
            }
            ConversationsHaptics.selection()
        case .toggleBucketCollapsed(let bucket):
            if state.collapsedBuckets.contains(bucket) {
                state.collapsedBuckets.remove(bucket)
            } else {
                state.collapsedBuckets.insert(bucket)
            }
            ConversationsHaptics.selection()
        case .setSearchActive(let active):
            if active {
                if state.isSelecting {
                    state.isSelecting = false
                    state.selectedIds = []
                    state.isBatchDeleteConfirmationPresented = false
                }
                if !state.isSearchActive {
                    state.isSearchActive = true
                }
            } else {
                exitSearch()
            }
        case .updateSearchQuery(let query):
            updateSearchQuery(query)
        case .clearSearch:
            exitSearch()
        case .requestRename(let item):
            state.renamingConversation = item
            state.renameDraftTitle = item.cleanTitle
        case .updateRenameDraft(let draft):
            state.renameDraftTitle = draft
        case .cancelRename:
            state.renamingConversation = nil
            state.renameDraftTitle = ""
        case .confirmRename:
            guard let target = state.renamingConversation else { return }
            let trimmed = state.renameDraftTitle.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return }
            state.renamingConversation = nil
            state.renameDraftTitle = ""
            Task { [weak self] in
                await self?.rename(id: target.id, title: trimmed)
            }
        case .fork(let id):
            Task { [weak self] in
                await self?.fork(id: id)
            }
        case .setPinned(let id, let pinned):
            Task { [weak self] in
                await self?.setPinned(id: id, pinned: pinned)
            }
        case .batchSetPinned(let pinned):
            Task { [weak self] in
                await self?.batchSetPinned(pinned: pinned)
            }
        case .requestDelete(let item):
            state.pendingDeleteConversation = item
        case .cancelDelete:
            state.pendingDeleteConversation = nil
        case .confirmDelete:
            guard let target = state.pendingDeleteConversation else { return }
            state.pendingDeleteConversation = nil
            Task { [weak self] in
                await self?.delete(id: target.id)
            }
        case .requestBatchDelete:
            guard !state.selectedIds.isEmpty else { return }
            state.isBatchDeleteConfirmationPresented = true
        case .cancelBatchDelete:
            state.isBatchDeleteConfirmationPresented = false
        case .confirmBatchDelete:
            Task { [weak self] in
                await self?.confirmBatchDelete()
            }
        case .dismissDeleteError:
            state.deleteErrorMessage = nil
        case .consumePendingOpenConversation:
            state.pendingOpenConversationId = nil
        case .refreshTimelineBuckets:
            rebuildDerivedCollections()
        }
    }

    private func startObservingIfNeeded() {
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

    private func pruneSelectionAgainstCurrentConversations() {
        guard !state.selectedIds.isEmpty else { return }
        let validIds = Set(state.conversations.map(\.id))
        let pruned = state.selectedIds.intersection(validIds)
        if pruned != state.selectedIds {
            state.selectedIds = pruned
        }
    }

    private func rebuildDerivedCollections(now: Date = Date()) {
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

    private func exitSearch() {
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

    private func updateSearchQuery(_ query: String) {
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

    private func performSearch(query: String) async {
        guard let runtime else {
            // Preview fallback: simple in-memory filter.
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

    private func clearUnread(_ id: String) async {
        guard let runtime else { return }
        do {
            _ = try await runtime.conversations.setHasUnread(conversationId: id, hasUnread: false)
        } catch {
            logWarn("setHasUnread failed id=\(id): \(error.localizedDescription)")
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

    private func refreshPinned() async {
        let pinned = await loadPinnedSafely()
        if state.pinnedConversations != pinned {
            state.pinnedConversations = pinned
            rebuildDerivedCollections()
        }
    }

    private func resolveConversation(_ id: String) -> ConversationListItem? {
        state.conversations.first { $0.id == id || $0.rootId == id }
            ?? state.searchResults.first { $0.item.id == id || $0.item.rootId == id }?.item
    }

    private func isActiveConversationOrFamily(_ id: String, rootId: String) -> Bool {
        guard let activeId = state.activeConversationId, !activeId.isEmpty else { return false }
        if activeId == id || activeId == rootId {
            return true
        }
        if let activeItem = resolveConversation(activeId), activeItem.rootId == rootId {
            return true
        }
        return false
    }

    private func rename(id: String, title: String) async {
        guard let runtime else {
            state.conversations = state.conversations.map { item in
                guard item.id == id else { return item }
                return ConversationListItem(
                    id: item.id,
                    rootId: item.rootId,
                    rawTitle: title,
                    cleanTitle: title,
                    origin: item.origin,
                    lastMessagePreview: item.lastMessagePreview,
                    strippedPreview: item.strippedPreview,
                    createdAt: item.createdAt,
                    updatedAt: item.updatedAt,
                    turnCount: item.turnCount,
                    hasUnread: item.hasUnread
                )
            }
            rebuildDerivedCollections()
            ConversationsHaptics.lightImpact()
            return
        }

        do {
            try await runtime.conversations.renameConversation(id: id, title: title)
            ConversationsHaptics.lightImpact()
            if state.isSearchingActive {
                await performSearch(query: state.searchQuery)
            }
        } catch {
            logWarn("renameConversation failed id=\(id): \(error.localizedDescription)")
        }
    }

    private func fork(id: String) async {
        guard let runtime else { return }
        do {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            if let newId = try await runtime.conversations.forkConversation(sourceId: id, now: nowMs) {
                ConversationsHaptics.lightImpact()
                state.pendingOpenConversationId = newId
            }
        } catch {
            logWarn("forkConversation failed id=\(id): \(error.localizedDescription)")
        }
    }

    private func setPinned(id: String, pinned: Bool) async {
        let summary = resolveConversation(id)
        let rootId = summary?.rootId ?? id
        let branchId = (summary?.id != rootId) ? summary?.id : nil

        guard let runtime else {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            var next = state.pinnedConversations.filter { $0.id != rootId && $0.id != branchId }
            if pinned {
                next.append(ConversationPinnedItem(id: rootId, pinnedAt: nowMs))
            }
            state.pinnedConversations = next
            rebuildDerivedCollections()
            ConversationsHaptics.lightImpact()
            return
        }

        do {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            _ = try await runtime.settings.setConversationPinned(
                conversationId: rootId,
                pinned: pinned,
                nowMs: nowMs
            )
            if let branchId {
                _ = try await runtime.settings.setConversationPinned(
                    conversationId: branchId,
                    pinned: false,
                    nowMs: nowMs
                )
            }
            await refreshPinned()
            ConversationsHaptics.lightImpact()
        } catch {
            logWarn("setConversationPinned failed id=\(id): \(error.localizedDescription)")
        }
    }

    private func batchSetPinned(pinned: Bool) async {
        let ids = state.selectedIds
        guard !ids.isEmpty else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        guard let runtime else {
            var next = state.pinnedConversations
            for id in ids {
                let summary = resolveConversation(id)
                let rootId = summary?.rootId ?? id
                let branchId = (summary?.id != rootId) ? summary?.id : nil
                next.removeAll { $0.id == rootId || $0.id == branchId }
                if pinned {
                    next.append(ConversationPinnedItem(id: rootId, pinnedAt: nowMs))
                }
            }
            state.pinnedConversations = next
            state.isSelecting = false
            state.selectedIds = []
            rebuildDerivedCollections()
            ConversationsHaptics.lightImpact()
            return
        }

        for id in ids {
            let summary = resolveConversation(id)
            let rootId = summary?.rootId ?? id
            let branchId = (summary?.id != rootId) ? summary?.id : nil
            do {
                _ = try await runtime.settings.setConversationPinned(
                    conversationId: rootId,
                    pinned: pinned,
                    nowMs: nowMs
                )
                if let branchId {
                    _ = try await runtime.settings.setConversationPinned(
                        conversationId: branchId,
                        pinned: false,
                        nowMs: nowMs
                    )
                }
            } catch {
                logWarn("batchSetPinned failed id=\(id): \(error.localizedDescription)")
            }
        }
        state.isSelecting = false
        state.selectedIds = []
        await refreshPinned()
        ConversationsHaptics.lightImpact()
    }

    private func delete(id: String) async {
        state.deleteErrorMessage = nil
        let summary = resolveConversation(id)
        let rootId = summary?.rootId ?? id

        guard let runtime else {
            state.conversations.removeAll { $0.id == id || $0.rootId == rootId }
            state.pinnedConversations.removeAll { $0.id == rootId || $0.id == id }
            rebuildDerivedCollections()
            ConversationsHaptics.warning()
            return
        }

        if isActiveConversationOrFamily(id, rootId: rootId) {
            runtime.agentManager.destroy(conversationId: id)
            await onDeleteActiveConversation(id)
            do {
                if try await runtime.conversations.exists(id: id).boolValue {
                    try await runtime.conversations.deleteConversation(id: id)
                }
                await afterDelete(id: id, rootId: rootId)
                ConversationsHaptics.warning()
            } catch {
                state.deleteErrorMessage = error.localizedDescription
                logWarn("delete active conversation fallback failed id=\(id): \(error.localizedDescription)")
            }
            return
        }

        do {
            let groupIds = (try? await runtime.conversations.branchGroupIds(id: id)) ?? [id]
            for branchId in groupIds {
                runtime.agentManager.destroy(conversationId: branchId)
            }
            try await runtime.conversations.deleteConversation(id: id)
            await afterDelete(id: id, rootId: rootId)
            ConversationsHaptics.warning()
        } catch {
            state.deleteErrorMessage = error.localizedDescription
            logWarn("deleteConversation failed id=\(id): \(error.localizedDescription)")
        }
    }

    private func confirmBatchDelete() async {
        let targetIds = state.selectedIds
        guard !targetIds.isEmpty else {
            state.isBatchDeleteConfirmationPresented = false
            return
        }

        let targetPairs = targetIds.map { id -> (id: String, rootId: String) in
            let rootId = resolveConversation(id)?.rootId ?? id
            return (id, rootId)
        }
        let activeTarget = targetPairs.first { isActiveConversationOrFamily($0.id, rootId: $0.rootId) }
        let normalTargets = targetPairs.filter { $0.id != activeTarget?.id }

        state.isSelecting = false
        state.selectedIds = []
        state.isBatchDeleteConfirmationPresented = false
        state.deleteErrorMessage = nil

        guard let runtime else {
            let rootIdsToRemove = Set(targetPairs.map(\.rootId))
            state.conversations.removeAll { targetIds.contains($0.id) || rootIdsToRemove.contains($0.rootId) }
            state.pinnedConversations.removeAll { targetIds.contains($0.id) || rootIdsToRemove.contains($0.id) }
            rebuildDerivedCollections()
            ConversationsHaptics.warning()
            return
        }

        var firstFailure: String? = nil
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        for target in normalTargets {
            let branchId = (target.id != target.rootId) ? target.id : nil
            do {
                let groupIds = (try? await runtime.conversations.branchGroupIds(id: target.id)) ?? [target.id]
                for groupBranchId in groupIds {
                    runtime.agentManager.destroy(conversationId: groupBranchId)
                }
                try await runtime.conversations.deleteConversation(id: target.id)
                _ = try? await runtime.settings.setConversationPinned(
                    conversationId: target.rootId,
                    pinned: false,
                    nowMs: nowMs
                )
                if let branchId {
                    _ = try? await runtime.settings.setConversationPinned(
                        conversationId: branchId,
                        pinned: false,
                        nowMs: nowMs
                    )
                }
            } catch {
                if firstFailure == nil {
                    firstFailure = error.localizedDescription
                }
                logWarn("batch delete failed id=\(target.id): \(error.localizedDescription)")
            }
        }

        if let activeTarget {
            runtime.agentManager.destroy(conversationId: activeTarget.id)
            await onDeleteActiveConversation(activeTarget.id)
            do {
                if try await runtime.conversations.exists(id: activeTarget.id).boolValue {
                    try await runtime.conversations.deleteConversation(id: activeTarget.id)
                }
            } catch {
                if firstFailure == nil {
                    firstFailure = error.localizedDescription
                }
                logWarn("batch delete active fallback failed id=\(activeTarget.id): \(error.localizedDescription)")
            }
            await afterDelete(id: activeTarget.id, rootId: activeTarget.rootId)
        } else {
            await refreshPinned()
            if state.isSearchingActive {
                await performSearch(query: state.searchQuery)
            }
        }

        if let firstFailure {
            state.deleteErrorMessage = firstFailure
        }
        ConversationsHaptics.warning()
    }

    private func afterDelete(id: String, rootId: String) async {
        guard let runtime else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let branchId = (id != rootId) ? id : nil
        _ = try? await runtime.settings.setConversationPinned(
            conversationId: rootId,
            pinned: false,
            nowMs: nowMs
        )
        if let branchId {
            _ = try? await runtime.settings.setConversationPinned(
                conversationId: branchId,
                pinned: false,
                nowMs: nowMs
            )
        }
        await refreshPinned()
        if state.isSearchingActive {
            await performSearch(query: state.searchQuery)
        }
    }

    private func logWarn(_ message: String) {
        runtime?.logs.log(
            level: .warn,
            tag: "niki914_zafiro_ConversationsStore",
            message: message
        )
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

#if DEBUG
extension ConversationsStore {
    static func previewSample(
        isSelecting: Bool = false,
        selectedIds: Set<String> = [],
        searchQuery: String = "",
        isEmpty: Bool = false
    ) -> ConversationsStore {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let minute: Int64 = 60_000
        let hour: Int64 = 3_600_000
        let day: Int64 = 86_400_000

        let items: [ConversationListItem] = isEmpty ? [] : [
            ConversationListItem(
                id: "conv-1",
                rootId: "conv-1",
                rawTitle: "SwiftUI Liquid Glass 架构对齐",
                cleanTitle: "SwiftUI Liquid Glass 架构对齐",
                origin: nil,
                lastMessagePreview: "已完成 NavigationStack 与 scrollEdgeEffectStyle 的 iOS 26 适配方案。",
                strippedPreview: "已完成 NavigationStack 与 scrollEdgeEffectStyle 的 iOS 26 适配方案。",
                createdAt: nowMs - 20 * minute,
                updatedAt: nowMs - 2 * minute,
                turnCount: 6,
                hasUnread: false
            ),
            ConversationListItem(
                id: "conv-2",
                rootId: "conv-2",
                rawTitle: "Fork · KMP Room 数据库迁移排查",
                cleanTitle: "KMP Room 数据库迁移排查",
                origin: .fork,
                lastMessagePreview: "正在验证 latestBranchId 在分支组查询中的索引覆盖率…",
                strippedPreview: "正在验证 latestBranchId 在分支组查询中的索引覆盖率…",
                createdAt: nowMs - 3 * hour,
                updatedAt: nowMs - 45 * minute,
                turnCount: 4,
                hasUnread: true
            ),
            ConversationListItem(
                id: "conv-3",
                rootId: "conv-3",
                rawTitle: "Rewind · 模型目录接口超时分析",
                cleanTitle: "模型目录接口超时分析",
                origin: .rewind,
                lastMessagePreview: "已将代理配置传递给 AppleHttpEngine，等待重试确认。",
                strippedPreview: "已将代理配置传递给 AppleHttpEngine，等待重试确认。",
                createdAt: nowMs - 2 * day,
                updatedAt: nowMs - 2 * day,
                turnCount: 3,
                hasUnread: false
            ),
            ConversationListItem(
                id: "conv-4",
                rootId: "conv-4",
                rawTitle: "周报整理与发布说明草稿",
                cleanTitle: "周报整理与发布说明草稿",
                origin: nil,
                lastMessagePreview: "本周主要推进了 Apple 客户端多 Agent 并行重构与对话历史页。",
                strippedPreview: "本周主要推进了 Apple 客户端多 Agent 并行重构与对话历史页。",
                createdAt: nowMs - 10 * day,
                updatedAt: nowMs - 10 * day,
                turnCount: 8,
                hasUnread: false
            ),
            ConversationListItem(
                id: "conv-5",
                rootId: "conv-5",
                rawTitle: "早期 Okia 流式协议设计备忘",
                cleanTitle: "早期 Okia 流式协议设计备忘",
                origin: nil,
                lastMessagePreview: "SSE 增量块采用不可变 TurnBlock 快照，避免跨线程竞争。",
                strippedPreview: "SSE 增量块采用不可变 TurnBlock 快照，避免跨线程竞争。",
                createdAt: nowMs - 65 * day,
                updatedAt: nowMs - 65 * day,
                turnCount: 12,
                hasUnread: false
            ),
        ]

        let pinned: [ConversationPinnedItem] = isEmpty ? [] : [
            ConversationPinnedItem(id: "conv-1", pinnedAt: nowMs - 10 * minute)
        ]

        let runStates: [String: ConversationRunState] = isEmpty ? [:] : [
            "conv-1": .running,
            "conv-2": .unreadCompleted,
        ]

        let trimmed = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        let searchHits: [ConversationSearchHit] = trimmed.isEmpty ? [] : items.compactMap { item in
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

        let state = State(
            isLoading: false,
            conversations: items,
            pinnedConversations: pinned,
            runStates: runStates,
            activeConversationId: "conv-1",
            isSelecting: isSelecting,
            selectedIds: selectedIds,
            isSearchActive: !trimmed.isEmpty,
            searchQuery: searchQuery,
            isSearching: false,
            searchResults: searchHits
        )
        return ConversationsStore(previewState: state)
    }
}
#endif
