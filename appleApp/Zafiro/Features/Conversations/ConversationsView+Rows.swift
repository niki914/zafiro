import SwiftUI

extension ConversationsView {
    @ViewBuilder
    func statusOverlay(state: ConversationsStore.State) -> some View {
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
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else if state.conversations.isEmpty {
            ContentUnavailableView {
                Label("conversations.empty.title", systemImage: "bubble.left.and.bubble.right")
            } description: {
                Text("conversations.empty.body")
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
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
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
    }

    @ViewBuilder
    func conversationRow(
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
}
