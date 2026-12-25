import SwiftUI

struct HomeView: View {
    let homeStore: HomeStore
    let chatStore: ChatStore

    @FocusState private var isComposerFocused: Bool

    var body: some View {
        HomeChatContentContainer(
            chatStore: chatStore,
            onContentTap: { isComposerFocused = false }
        )
        .safeAreaInset(edge: .bottom, spacing: 0) {
            HomeComposerContainer(
                chatStore: chatStore,
                isFocused: $isComposerFocused
            )
        }
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .toolbar {
            ToolbarItem(placement: leadingToolbarPlacement) {
                Button {
                    isComposerFocused = false
                    homeStore.send(.openConversationsDrawer)
                } label: {
                    Image(systemName: "clock.arrow.circlepath")
                }
                .accessibilityLabel(Text("home.toolbar.conversations"))
            }

            ToolbarItem(placement: .principal) {
                HomeTitleChipContainer(
                    chatStore: chatStore,
                    onTap: {
                        isComposerFocused = false
                        chatStore.send(.openModelSwitchSheet)
                    }
                )
            }

            ToolbarItem(placement: trailingToolbarPlacement) {
                Menu {
                    Button {
                        isComposerFocused = false
                        chatStore.send(.newConversation)
                    } label: {
                        Label("chat.menu.new_conversation", systemImage: "square.and.pencil")
                    }

                    Button {
                        isComposerFocused = false
                        homeStore.send(.navigate(.settings))
                    } label: {
                        Label("home.toolbar.settings", systemImage: "gearshape")
                    }
                } label: {
                    Image(systemName: "ellipsis")
                }
                .accessibilityLabel(Text("chat.toolbar.more"))
            }
        }
        .sheet(
            isPresented: Binding(
                get: { chatStore.isModelSwitchSheetPresented },
                set: { presented in
                    if !presented {
                        chatStore.send(.dismissModelSwitchSheet)
                    }
                }
            )
        ) {
            ModelSwitchSheet(
                savedConfigs: chatStore.savedConfigs,
                activeConfig: chatStore.displayConfig,
                onSelectConfig: { configId in
                    chatStore.send(.selectConfig(configId))
                },
                onSelectModel: { configId, modelId in
                    chatStore.send(.selectModel(configId: configId, modelId: modelId))
                },
                onUpdateThinkingLevel: { configId, wire in
                    chatStore.send(.updateThinkingLevel(configId: configId, wireValue: wire))
                }
            )
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .sheet(
            item: Binding(
                get: { chatStore.previewTarget },
                set: { target in
                    if target == nil {
                        chatStore.send(.dismissPreview)
                    }
                }
            )
        ) { target in
            TextPreviewSheet(
                target: target,
                onCopy: { text in chatStore.send(.copyText(text)) },
                onClose: { chatStore.send(.dismissPreview) }
            )
        }
        .alert(
            Text("chat.alert.no_compactable_history.title"),
            isPresented: Binding(
                get: { chatStore.alertMessageKey != nil },
                set: { presented in
                    if !presented {
                        chatStore.send(.dismissAlert)
                    }
                }
            )
        ) {
            Button("common.ok", role: .cancel) {
                chatStore.send(.dismissAlert)
            }
        } message: {
            if let key = chatStore.alertMessageKey {
                Text(LocalizedStringKey(key))
            }
        }
        .onChange(of: isComposerFocused) { _, focused in
            if focused {
                chatStore.send(.warmup)
            }
        }
        .task {
            chatStore.send(.onAppear)
        }
    }

    private var leadingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarLeading
        #else
        .navigation
        #endif
    }

    private var trailingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarTrailing
        #else
        .primaryAction
        #endif
    }
}

private struct HomeChatContentContainer: View {
    let chatStore: ChatStore
    let onContentTap: () -> Void

    @State private var containerSize: CGSize = .zero

    var body: some View {
        Group {
            if chatStore.isLoadingConversation {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .contentShape(Rectangle())
                    .onTapGesture(perform: onContentTap)
            } else if chatStore.turnSlots.isEmpty {
                HomeEmptyStateView(onContentTap: onContentTap)
            } else {
                ChatListView(
                    chatStore: chatStore,
                    containerSize: containerSize,
                    onContentTap: onContentTap
                )
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onGeometryChange(for: CGSize.self) { proxy in
            CGSize(width: round(proxy.size.width), height: round(proxy.size.height))
        } action: { _, newSize in
            containerSize = newSize
        }
    }
}

private struct HomeTitleChipContainer: View {
    let chatStore: ChatStore
    let onTap: () -> Void

    var body: some View {
        let titleText = chatStore.displayConfig?.displayName ?? String(localized: "app.name")
        let hasConfigs = !chatStore.savedConfigs.isEmpty
        HomeTitleConfigChip(
            titleText: titleText,
            hasConfigs: hasConfigs,
            onTap: onTap
        )
    }
}

private struct HomeComposerContainer: View {
    let chatStore: ChatStore
    let isFocused: FocusState<Bool>.Binding

    var body: some View {
        ChatComposerView(
            text: Binding(
                get: { chatStore.input },
                set: { chatStore.send(.inputChanged($0)) }
            ),
            sendMode: chatStore.sendButtonMode,
            contextProgress: chatStore.contextProgress,
            isDisabled: chatStore.isLoadingConversation,
            isFocused: isFocused,
            onAttachTap: {},
            onSendTap: {
                let hasText = !chatStore.input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                if hasText {
                    isFocused.wrappedValue = false
                }
                chatStore.send(.send)
            },
            onStopTap: {
                chatStore.send(.stopGenerating)
            }
        )
        .padding(.horizontal, 16)
        .padding(.top, 6)
        .padding(.bottom, 10)
        .frame(maxWidth: 720)
        .frame(maxWidth: .infinity)
    }
}
