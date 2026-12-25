import SwiftUI

struct ConversationsView: View {
    let store: ConversationsStore
    let activeConversationId: String?
    let onSelectConversation: (String) -> Void
    let onBackToChat: () -> Void

    @State private var nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    @State private var lastBucketRefreshDay: Int = Calendar.current.component(.day, from: Date())

    init(
        store: ConversationsStore,
        activeConversationId: String?,
        onSelectConversation: @escaping (String) -> Void,
        onBackToChat: @escaping () -> Void
    ) {
        self.store = store
        self.activeConversationId = activeConversationId
        self.onSelectConversation = onSelectConversation
        self.onBackToChat = onBackToChat
    }

    private var navigationTitleText: String {
        if store.state.isSelecting {
            return String(localized: "conversations.selection.count \(store.state.selectedIds.count)")
        }
        return String(localized: "conversations.title")
    }

    private var searchQueryBinding: Binding<String> {
        Binding(
            get: { store.state.searchQuery },
            set: { store.send(.updateSearchQuery($0)) }
        )
    }

    private var isSearchPresentedBinding: Binding<Bool> {
        Binding(
            get: { store.state.isSearchActive },
            set: { store.send(.setSearchActive($0)) }
        )
    }

    var body: some View {
        NavigationStack {
            contentView
                .navigationTitle(navigationTitleText)
                #if os(iOS)
                .navigationBarTitleDisplayMode(.large)
                #endif
                .applyConversationsSearchable(
                    enabled: !store.state.isSelecting && !store.state.conversations.isEmpty,
                    query: searchQueryBinding,
                    isPresented: isSearchPresentedBinding
                )
                .toolbar {
                    toolbarContent
                }
                .alert(
                    "conversations.rename.title",
                    isPresented: Binding(
                        get: { store.state.renamingConversation != nil },
                        set: { if !$0 { store.send(.cancelRename) } }
                    )
                ) {
                    TextField(
                        "conversations.rename.placeholder",
                        text: Binding(
                            get: { store.state.renameDraftTitle },
                            set: { store.send(.updateRenameDraft($0)) }
                        )
                    )
                    Button("common.cancel", role: .cancel) {
                        store.send(.cancelRename)
                    }
                    Button("common.save") {
                        store.send(.confirmRename)
                    }
                    .disabled(store.state.renameDraftTitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                } message: {
                    Text("conversations.rename.message")
                }
                .alert(
                    "conversations.delete.title",
                    isPresented: Binding(
                        get: { store.state.pendingDeleteConversation != nil },
                        set: { if !$0 { store.send(.cancelDelete) } }
                    ),
                    presenting: store.state.pendingDeleteConversation
                ) { _ in
                    Button("common.cancel", role: .cancel) {
                        store.send(.cancelDelete)
                    }
                    Button("common.delete", role: .destructive) {
                        store.send(.confirmDelete)
                    }
                } message: { conversation in
                    let title = conversation.cleanTitle.isEmpty
                        ? String(localized: "conversations.untitled")
                        : conversation.cleanTitle
                    Text("conversations.delete.message \(title)")
                }
                .alert(
                    "conversations.delete.title",
                    isPresented: Binding(
                        get: { store.state.isBatchDeleteConfirmationPresented },
                        set: { if !$0 { store.send(.cancelBatchDelete) } }
                    )
                ) {
                    Button("common.cancel", role: .cancel) {
                        store.send(.cancelBatchDelete)
                    }
                    Button("common.delete", role: .destructive) {
                        store.send(.confirmBatchDelete)
                    }
                } message: {
                    Text("conversations.batch_delete.message \(store.state.selectedIds.count)")
                }
        }
        .task {
            store.send(.onAppear)
            store.send(.setActiveConversation(activeConversationId))
            await runRelativeTimeClock()
        }
        .onChange(of: activeConversationId) { _, newValue in
            store.send(.setActiveConversation(newValue))
        }
        .onChange(of: store.state.pendingOpenConversationId) { _, newId in
            guard let newId else { return }
            store.send(.consumePendingOpenConversation)
            onSelectConversation(newId)
        }
    }

    @ViewBuilder
    private var contentView: some View {
        let state = store.state
        if state.isLoading && state.conversations.isEmpty {
            VStack(spacing: 12) {
                ProgressView()
                Text("conversations.loading")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if let errorMessage = state.errorMessage {
            ContentUnavailableView {
                Label("conversations.error.title", systemImage: "exclamationmark.triangle")
            } description: {
                Text(errorMessage)
            }
        } else if state.conversations.isEmpty {
            ContentUnavailableView {
                Label("conversations.empty.title", systemImage: "bubble.left.and.bubble.right")
            } description: {
                Text("conversations.empty.body")
            }
        } else if state.isSearchingActive && state.sections.isEmpty {
            if state.isSearching {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ContentUnavailableView {
                    Label("conversations.search.empty", systemImage: "magnifyingglass")
                } description: {
                    Text(state.searchQuery)
                }
            }
        } else {
            conversationsList
        }
    }

    private var conversationsList: some View {
        let state = store.state
        return List {
            ForEach(state.sections) { section in
                let isExpanded = !state.collapsedBuckets.contains(section.bucket)
                Section {
                    if isExpanded {
                        ForEach(section.entries) { entry in
                            conversationRow(for: entry, state: state)
                        }
                    }
                } header: {
                    TimelineSectionHeaderView(
                        bucket: section.bucket,
                        isExpanded: isExpanded,
                        onToggle: {
                            withAnimation(.snappy(duration: 0.25)) {
                                store.send(.toggleBucketCollapsed(section.bucket))
                            }
                        }
                    )
                }
            }

            if let deleteError = state.deleteErrorMessage {
                Section {
                    HStack(spacing: 8) {
                        Text("conversations.delete.error \(deleteError)")
                            .font(.footnote)
                            .foregroundStyle(.red)
                            .frame(maxWidth: .infinity, alignment: .leading)

                        Button {
                            store.send(.dismissDeleteError)
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(Text("common.close"))
                    }
                }
            }
        }
        .applyConversationsListStyle()
        .applySoftTopScrollEdgeEffect()
    }

    @ViewBuilder
    private func conversationRow(
        for entry: ConversationRowEntry,
        state: ConversationsStore.State
    ) -> some View {
        let item = entry.item
        let isPinned = state.isPinned(item)
        let inPinnedSection = entry.bucket == .pinned
        let isSelected = state.selectedIds.contains(item.id)
        let isActive = item.id == state.activeConversationId
        let runState = state.runStates[item.id] ?? .idle
        let matchedSnippet = state.searchSnippetsById[item.id]

        Button {
            if state.isSelecting {
                store.send(.toggleSelection(item.id))
            } else {
                store.send(.clearUnread(item.id))
                onSelectConversation(item.id)
            }
        } label: {
            ConversationRowView(
                item: item,
                inPinnedSection: inPinnedSection,
                isPinned: isPinned,
                isActive: isActive,
                isSelecting: state.isSelecting,
                isSelected: isSelected,
                runState: runState,
                searchQuery: state.searchQuery,
                matchedSnippet: matchedSnippet,
                nowMillis: nowMillis
            )
        }
        .buttonStyle(.plain)
        .listRowBackground(rowBackgroundColor(inPinnedSection: inPinnedSection, isSelected: isSelected))
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if !state.isSelecting {
                Button(role: .destructive) {
                    store.send(.requestDelete(item))
                } label: {
                    Label("conversations.action.delete", systemImage: "trash")
                }

                Button {
                    store.send(.setPinned(id: item.rootId, pinned: !isPinned))
                } label: {
                    Label(
                        isPinned ? "conversations.action.unpin" : "conversations.action.pin",
                        systemImage: isPinned ? "pin.slash" : "pin"
                    )
                }
                .tint(.orange)
            }
        }
        .contextMenu {
            if !state.isSelecting {
                Button {
                    store.send(.clearUnread(item.id))
                    onSelectConversation(item.id)
                } label: {
                    Label("conversations.action.load", systemImage: "bubble.left.and.bubble.right")
                }

                Button {
                    store.send(.fork(item.id))
                } label: {
                    Label("conversations.action.fork", systemImage: "arrow.triangle.branch")
                }

                Button {
                    store.send(.setPinned(id: item.rootId, pinned: !isPinned))
                } label: {
                    Label(
                        isPinned ? "conversations.action.unpin" : "conversations.action.pin",
                        systemImage: isPinned ? "pin.slash" : "pin"
                    )
                }

                Button {
                    store.send(.requestRename(item))
                } label: {
                    Label("conversations.action.rename", systemImage: "pencil")
                }

                Divider()

                Button(role: .destructive) {
                    store.send(.requestDelete(item))
                } label: {
                    Label("conversations.action.delete", systemImage: "trash")
                }
            }
        }
    }

    private func rowBackgroundColor(inPinnedSection: Bool, isSelected: Bool) -> Color? {
        if isSelected {
            return Color.accentColor.opacity(0.14)
        }
        if inPinnedSection {
            return Color.accentColor.opacity(0.07)
        }
        return nil
    }

    @ToolbarContentBuilder
    private var toolbarContent: some ToolbarContent {
        let state = store.state

        if state.isSelecting {
            ToolbarItem(placement: Self.leadingToolbarPlacement) {
                Button {
                    store.send(.exitSelection)
                } label: {
                    Image(systemName: "xmark")
                }
                .accessibilityLabel(Text("common.close"))
            }

            ToolbarItem(placement: Self.trailingToolbarPlacement) {
                Menu {
                    Button {
                        store.send(.batchSetPinned(true))
                    } label: {
                        Label("conversations.action.pin", systemImage: "pin")
                    }
                    .disabled(state.selectedIds.isEmpty)

                    Button {
                        store.send(.batchSetPinned(false))
                    } label: {
                        Label("conversations.action.unpin", systemImage: "pin.slash")
                    }
                    .disabled(state.selectedIds.isEmpty)

                    Divider()

                    Button(role: .destructive) {
                        store.send(.requestBatchDelete)
                    } label: {
                        Label("conversations.action.delete", systemImage: "trash")
                    }
                    .disabled(state.selectedIds.isEmpty)
                } label: {
                    Image(systemName: "ellipsis")
                }
                .accessibilityLabel(Text("conversations.selection.more"))
            }
        } else if !state.isSearchBarExpanded {
            if state.canEnterSelection {
                ToolbarItem(placement: Self.leadingToolbarPlacement) {
                    Button {
                        store.send(.enterSelection)
                    } label: {
                        Image(systemName: "checklist")
                    }
                    .accessibilityLabel(Text("conversations.selection.enter"))
                }
            }

            ToolbarItem(placement: Self.trailingToolbarPlacement) {
                Button {
                    onBackToChat()
                } label: {
                    Image(systemName: "arrow.right")
                }
                .accessibilityLabel(Text("common.back"))
            }
        }
    }

    private func runRelativeTimeClock() async {
        while !Task.isCancelled {
            do {
                try await Task.sleep(for: .seconds(15))
            } catch {
                return
            }
            let now = Date()
            nowMillis = Int64(now.timeIntervalSince1970 * 1000)
            let day = Calendar.current.component(.day, from: now)
            if day != lastBucketRefreshDay {
                lastBucketRefreshDay = day
                store.send(.refreshTimelineBuckets)
            }
        }
    }

    #if os(iOS)
    private static let leadingToolbarPlacement: ToolbarItemPlacement = .topBarLeading
    private static let trailingToolbarPlacement: ToolbarItemPlacement = .topBarTrailing
    #else
    private static let leadingToolbarPlacement: ToolbarItemPlacement = .navigation
    private static let trailingToolbarPlacement: ToolbarItemPlacement = .automatic
    #endif
}

private extension View {
    @ViewBuilder
    func applySoftTopScrollEdgeEffect() -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            self.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            self
        }
    }

    @ViewBuilder
    func applyConversationsListStyle() -> some View {
        #if os(iOS)
        self.listStyle(.insetGrouped)
        #else
        self.listStyle(.inset)
        #endif
    }

    @ViewBuilder
    func applyConversationsSearchable(
        enabled: Bool,
        query: Binding<String>,
        isPresented: Binding<Bool>
    ) -> some View {
        if enabled {
            #if os(iOS)
            self.searchable(
                text: query,
                isPresented: isPresented,
                placement: .navigationBarDrawer(displayMode: .always),
                prompt: Text("conversations.search.placeholder")
            )
            #else
            self.searchable(
                text: query,
                isPresented: isPresented,
                prompt: Text("conversations.search.placeholder")
            )
            #endif
        } else {
            self
        }
    }
}

#if DEBUG
#Preview("Conversations — Default") {
    ConversationsView(
        store: .previewSample(),
        activeConversationId: "conv-1",
        onSelectConversation: { _ in },
        onBackToChat: {}
    )
}

#Preview("Conversations — Search Highlight") {
    ConversationsView(
        store: .previewSample(searchQuery: "Liquid"),
        activeConversationId: "conv-1",
        onSelectConversation: { _ in },
        onBackToChat: {}
    )
}

#Preview("Conversations — Multi-Select") {
    ConversationsView(
        store: .previewSample(isSelecting: true, selectedIds: ["conv-1", "conv-3"]),
        activeConversationId: "conv-1",
        onSelectConversation: { _ in },
        onBackToChat: {}
    )
}

#Preview("Conversations — Empty") {
    ConversationsView(
        store: .previewSample(isEmpty: true),
        activeConversationId: nil,
        onSelectConversation: { _ in },
        onBackToChat: {}
    )
}
#endif
