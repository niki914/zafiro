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

    let runtime: ZafiroAppleRuntime?
    let onDeleteActiveConversation: (String) async -> Void
    var state = State()

    var hasStartedObserving = false
    var observeTasks: [Task<Void, Never>] = []
    var searchTask: Task<Void, Never>?
    var latestActiveStates: [String: any AgentState] = [:]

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
