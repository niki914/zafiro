import SwiftUI

struct ConversationsView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let store: ConversationsStore
    let activeConversationId: String?
    let onSelectConversation: (String) -> Void
    let onBackToChat: () -> Void

    @State var nowMillis: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    @State private var lastBucketRefreshDay: Int = Calendar.current.component(.day, from: Date())

    private var selectionAnimation: Animation? {
        reduceMotion ? nil : .snappy(duration: 0.25)
    }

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

    private var isSearchActiveBinding: Binding<Bool> {
        Binding(
            get: { store.state.isSearchBarExpanded },
            set: { active in
                withAnimation(selectionAnimation) {
                    store.send(.setSearchActive(active))
                }
            }
        )
    }

    var body: some View {
        NavigationStack {
            conversationsList
                .navigationTitle(navigationTitleText)
                #if os(iOS)
                .navigationBarTitleDisplayMode(.inline)
                #endif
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

    private var conversationsList: some View {
        let state = store.state
        let displayedSections = state.errorMessage == nil ? state.sections : []
        return List {
            ForEach(displayedSections) { section in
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
                            withAnimation(selectionAnimation) {
                                store.send(.toggleBucketCollapsed(section.bucket))
                            }
                        }
                    )
                }
            }

            if state.errorMessage == nil, let deleteError = state.deleteErrorMessage {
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
        .zafiroSoftTopScrollEdge()
        .scrollDismissesKeyboard(.interactively)
        .overlay {
            statusOverlay(state: state)
                .allowsHitTesting(false)
        }
    }

    @ToolbarContentBuilder
    private var toolbarContent: some ToolbarContent {
        let state = store.state

        if state.isSelecting {
            ToolbarItem(placement: Self.leadingToolbarPlacement) {
                Button {
                    withAnimation(selectionAnimation) {
                        store.send(.exitSelection)
                    }
                } label: {
                    Image(systemName: "xmark")
                }
                .accessibilityLabel(Text("common.close"))
            }

            ToolbarItem(placement: .principal) {
                Text("conversations.selection.count \(state.selectedIds.count)")
                    .font(.headline)
                    .lineLimit(1)
                    .contentTransition(.numericText())
                    .animation(selectionAnimation, value: state.selectedIds.count)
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
        } else {
            let hidesSideItems = hidesSideToolbarItemsForSearch(state: state)
            if !hidesSideItems && state.canEnterSelection {
                ToolbarItem(placement: Self.leadingToolbarPlacement) {
                    Button {
                        withAnimation(selectionAnimation) {
                            store.send(.enterSelection)
                        }
                    } label: {
                        Image(systemName: "checklist")
                    }
                    .accessibilityLabel(Text("conversations.selection.enter"))
                }
            }

            ToolbarItem(placement: .principal) {
                NativeSearchBar(
                    text: searchQueryBinding,
                    isActive: isSearchActiveBinding,
                    placeholder: String(localized: "conversations.search.placeholder"),
                    onCancel: {
                        withAnimation(selectionAnimation) {
                            store.send(.clearSearch)
                        }
                    }
                )
                .frame(maxWidth: .infinity)
            }
            .hideSharedBackgroundIfAvailable()

            if !hidesSideItems {
                ToolbarItem(placement: Self.trailingToolbarPlacement) {
                    Button {
                        onBackToChat()
                    } label: {
                        Image(systemName: "chevron.forward")
                    }
                    .accessibilityLabel(Text("common.back"))
                }
            }
        }
    }

    private func hidesSideToolbarItemsForSearch(state: ConversationsStore.State) -> Bool {
        #if os(iOS)
        state.isSearchBarExpanded
        #else
        false
        #endif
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
    func applyConversationsListStyle() -> some View {
        #if os(iOS)
        self.listStyle(.insetGrouped)
        #else
        self.listStyle(.inset)
        #endif
    }
}

private extension ToolbarContent {
    @ToolbarContentBuilder
    func hideSharedBackgroundIfAvailable() -> some ToolbarContent {
        if #available(iOS 26.0, macOS 26.0, *) {
            self.sharedBackgroundVisibility(.hidden)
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
