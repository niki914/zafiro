import SwiftUI

struct HomeView: View {
    let homeStore: HomeStore
    let chatStore: ChatStore

    @FocusState private var isComposerFocused: Bool
    @State private var isAtBottom: Bool = true
    @State private var shouldFollowBottom: Bool = true
    @State private var isUserDraggingScroll: Bool = false
    @State private var scrollToBottomTrigger: Int = 0

    private let bottomAnchorID = "chat_bottom_anchor"

    var body: some View {
        let chatState = chatStore.state

        ZStack(alignment: .bottom) {
            chatBody(chatState: chatState)

            VStack(spacing: 10) {
                if let toastKey = chatState.toastMessageKey {
                    Text(LocalizedStringKey(toastKey))
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.primary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .zafiroGlassCapsule()
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                }

                if !chatState.isLoadingConversation && !chatState.turns.isEmpty && !isAtBottom {
                    Button {
                        shouldFollowBottom = true
                        isAtBottom = true
                        scrollToBottomTrigger += 1
                    } label: {
                        Image(systemName: "arrow.down")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(.primary)
                            .frame(width: 36, height: 36)
                            .zafiroGlassCapsule()
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("chat.scroll_to_bottom"))
                    .transition(.scale.combined(with: .opacity))
                }
            }
            .padding(.bottom, 10)
            .animation(.easeInOut(duration: 0.2), value: chatState.toastMessageKey)
            .animation(.easeInOut(duration: 0.2), value: isAtBottom)
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            ChatComposerView(
                text: Binding(
                    get: { chatStore.state.input },
                    set: { chatStore.send(.inputChanged($0)) }
                ),
                sendMode: chatState.sendButtonMode,
                contextProgress: chatState.contextProgress,
                isDisabled: chatState.isLoadingConversation,
                isFocused: $isComposerFocused,
                onAttachTap: {},
                onSendTap: {
                    let hasText = !chatStore.state.input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                    if hasText {
                        isComposerFocused = false
                        shouldFollowBottom = true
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
                titleConfigChip(chatState: chatState)
            }

            ToolbarItem(placement: trailingToolbarPlacement) {
                Menu {
                    Button {
                        isComposerFocused = false
                        shouldFollowBottom = true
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
                get: { chatStore.state.isModelSwitchSheetPresented },
                set: { presented in
                    if !presented {
                        chatStore.send(.dismissModelSwitchSheet)
                    }
                }
            )
        ) {
            ModelSwitchSheet(
                savedConfigs: chatStore.state.savedConfigs,
                activeConfig: chatStore.state.displayConfig,
                onSelectConfig: { configId in
                    chatStore.send(.selectConfig(configId))
                },
                onSelectModel: { configId, modelId in
                    chatStore.send(.selectModel(configId: configId, modelId: modelId))
                },
                onUpdateThinkingLevel: { configId, wire in
                    chatStore.send(.updateThinkingLevel(configId: configId, wireValue: wire))
                },
                onManageConfigs: {
                    chatStore.send(.dismissModelSwitchSheet)
                    homeStore.send(.navigate(.modelConfigs))
                },
                onClose: {
                    chatStore.send(.dismissModelSwitchSheet)
                }
            )
            .presentationDetents([.medium, .large])
            .presentationDragIndicator(.visible)
        }
        .sheet(
            item: Binding(
                get: { chatStore.state.previewTarget },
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
        .onChange(of: isComposerFocused) { _, focused in
            if focused {
                chatStore.send(.warmup)
            }
        }
        .task {
            chatStore.send(.onAppear)
        }
    }

    private func titleConfigChip(chatState: ChatStore.State) -> some View {
        let titleText = chatState.displayConfig?.displayName ?? String(localized: "app.name")
        let hasConfigs = !chatState.savedConfigs.isEmpty
        return Button {
            isComposerFocused = false
            if hasConfigs {
                chatStore.send(.openModelSwitchSheet)
            } else {
                homeStore.send(.navigate(.modelConfigs))
            }
        } label: {
            HStack(spacing: 4) {
                Text(titleText)
                    .font(.headline.weight(.semibold))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                Image(systemName: "chevron.down")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text("chat.model_sheet.title"))
    }

    @ViewBuilder
    private func chatBody(chatState: ChatStore.State) -> some View {
        if chatState.isLoadingConversation {
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .contentShape(Rectangle())
                .onTapGesture { isComposerFocused = false }
        } else if chatState.turns.isEmpty {
            emptyStateView(hasConfigs: !chatState.savedConfigs.isEmpty)
        } else {
            ScrollViewReader { proxy in
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        ForEach(Array(chatState.turns.enumerated()), id: \.element.id) { index, turn in
                            let position = ChatTurnGrouping.bubblePosition(in: chatState.turns, at: index)
                            let tailIndex = ChatTurnGrouping.userGroupTailIndex(in: chatState.turns, at: index)
                            let tailTurn = chatState.turns[tailIndex]
                            let isLastTurn = index == chatState.turns.count - 1
                            let topGap: CGFloat = {
                                if index == 0 || turn.isCompactedDivider { return 0 }
                                if position == .groupMid || position == .groupLast { return 4 }
                                return 22
                            }()

                            ChatTurnView(
                                turn: turn,
                                bubblePosition: position,
                                isLastTurn: isLastTurn,
                                isUserGroupTail: turn.id == tailTurn.id,
                                userGroupTailTurnId: tailTurn.id,
                                userGroupTappable: !tailTurn.blocks.isEmpty || tailIndex == chatState.turns.count - 1,
                                userGroupText: ChatTurnGrouping.userGroupText(in: chatState.turns, at: index),
                                alwaysShowActions: chatState.alwaysShowMessageActions,
                                expandedActionTurnId: chatState.expandedActionTurnId,
                                expandedActionSource: chatState.expandedActionSource,
                                userToggledKeys: chatState.userToggledKeys,
                                isGenerating: chatState.isGenerating,
                                branch: chatState.turnBranches[turn.id],
                                pendingSteering: isLastTurn ? chatState.pendingSteering : nil,
                                onContentTap: { isComposerFocused = false },
                                onToggleActionRow: { turnId, source in
                                    chatStore.send(.toggleActionRow(turnId: turnId, source: source))
                                },
                                onToggleActionKey: { key, expanded in
                                    chatStore.send(.toggleActionKey(key: key, isExpanded: expanded))
                                },
                                onCopyText: { text in
                                    chatStore.send(.copyText(text))
                                },
                                onRegenerate: { turnId in
                                    shouldFollowBottom = true
                                    chatStore.send(.regenerateAt(turnId: turnId))
                                },
                                onFork: { turnId in
                                    shouldFollowBottom = false
                                    chatStore.send(.forkAt(turnId: turnId))
                                },
                                onRewind: { turnId in
                                    shouldFollowBottom = true
                                    chatStore.send(.rewindAt(turnId: turnId))
                                },
                                onSwitchBranch: { turnId, delta in
                                    shouldFollowBottom = false
                                    chatStore.send(.switchTurnBranch(turnId: turnId, delta: delta))
                                },
                                onOpenPreview: { titleKey, content in
                                    chatStore.send(.openPreview(titleKey: titleKey, content: content))
                                },
                                onUndoSteering: {
                                    chatStore.send(.undoSteering)
                                },
                                onDismissSteering: {
                                    chatStore.send(.dismissSteering)
                                }
                            )
                            .padding(.top, topGap)
                        }

                        Color.clear
                            .frame(height: 1)
                            .id(bottomAnchorID)
                    }
                    .padding(.horizontal, 18)
                    .padding(.top, 14)
                    .padding(.bottom, 20)
                    .frame(maxWidth: 720)
                    .frame(maxWidth: .infinity)
                }
                .scrollDismissesKeyboard(.interactively)
                .onScrollPhaseChange { _, newPhase in
                    isUserDraggingScroll = (newPhase == .interacting || newPhase == .decelerating)
                }
                .onScrollGeometryChange(for: Bool.self) { geometry in
                    let maxOffset = max(0, geometry.contentSize.height - geometry.containerSize.height)
                    let distanceFromBottom = maxOffset - geometry.contentOffset.y
                    return distanceFromBottom <= 48
                } action: { _, nearBottom in
                    isAtBottom = nearBottom
                    if nearBottom {
                        shouldFollowBottom = true
                    } else if isUserDraggingScroll {
                        shouldFollowBottom = false
                    }
                }
                .onAppear {
                    if shouldFollowBottom {
                        proxy.scrollTo(bottomAnchorID, anchor: .bottom)
                    }
                }
                .onChange(of: chatState.turns) { _, _ in
                    guard shouldFollowBottom else { return }
                    proxy.scrollTo(bottomAnchorID, anchor: .bottom)
                }
                .onChange(of: chatState.currentConversationId) { _, _ in
                    shouldFollowBottom = true
                    proxy.scrollTo(bottomAnchorID, anchor: .bottom)
                }
                .onChange(of: scrollToBottomTrigger) { _, _ in
                    withAnimation(.easeOut(duration: 0.2)) {
                        proxy.scrollTo(bottomAnchorID, anchor: .bottom)
                    }
                }
                .onTapGesture {
                    isComposerFocused = false
                }
            }
        }
    }

    private func emptyStateView(hasConfigs: Bool) -> some View {
        VStack(spacing: 20) {
            Spacer()

            Image(systemName: "sparkles")
                .font(.system(size: 72, weight: .light))
                .foregroundStyle(Color.accentColor.opacity(0.24))

            if !hasConfigs {
                VStack(spacing: 10) {
                    Text("chat.empty.no_model_title")
                        .font(.headline)
                    Text("chat.empty.no_model_body")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                    Button("chat.empty.configure_model") {
                        homeStore.send(.navigate(.modelConfigs))
                    }
                    .buttonStyle(.borderedProminent)
                    .padding(.top, 4)
                }
                .padding(20)
                .frame(maxWidth: 320)
                .zafiroGlassCard()
            }

            Spacer()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .onTapGesture { isComposerFocused = false }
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
