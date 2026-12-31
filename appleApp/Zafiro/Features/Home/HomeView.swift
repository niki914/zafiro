import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct HomeView: View {
    let homeStore: HomeStore
    let chatStore: ChatStore
    var modelChooserStyle: ModelChooserStyleOption = .detailed

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @FocusState private var isComposerFocused: Bool
    @State private var isComposerExpanded = false
    @State private var liveComposerHeight: CGFloat = 82
    @State private var restingComposerHeight: CGFloat = 82
    @State private var shouldFollowBottom = true
    @State private var isAtBottom = true
    @State private var scrollProxy: ScrollViewProxy?
    @State private var isAttachmentMenuPresented = false
    @State private var pendingAttachmentAction: HomeAttachmentAction?
    @State private var isPhotoPickerPresented = false
    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    #if os(iOS)
    @State private var isHomeVisible = false
    @State private var isCameraPresented = false
    @State private var isCameraUnavailableAlertPresented = false

    private var isAnyModalPresented: Bool {
        chatStore.isModelSwitchSheetPresented ||
            chatStore.previewTarget != nil ||
            chatStore.pendingApproval != nil ||
            isAttachmentMenuPresented ||
            isPhotoPickerPresented ||
            isCameraPresented ||
            chatStore.previewImage != nil
    }

    private var shouldTrackKeyboard: Bool {
        isHomeVisible && !isAnyModalPresented
    }
    #endif

    // WHY: 滚底按钮与编辑框同层放在 HomeComposerContainer 里渲染，显隐条件在 HomeView 计算
    private var showScrollToBottomButton: Bool {
        !chatStore.isLoadingConversation && !chatStore.turnSlots.isEmpty && !shouldFollowBottom && !isAtBottom
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            HomeChatContentContainer(
                chatStore: chatStore,
                liveComposerHeight: liveComposerHeight,
                restingComposerHeight: restingComposerHeight,
                shouldFollowBottom: $shouldFollowBottom,
                isAtBottom: $isAtBottom,
                onScrollProxyAvailable: { scrollProxy = $0 },
                shouldTrackKeyboard: {
                    #if os(iOS)
                    shouldTrackKeyboard
                    #else
                    true
                    #endif
                }(),
                onContentTap: { isComposerFocused = false }
            )

            HomeComposerContainer(
                chatStore: chatStore,
                isFocused: $isComposerFocused,
                isExpanded: $isComposerExpanded,
                showScrollToBottomButton: showScrollToBottomButton,
                onScrollToBottomTap: {
                    guard let scrollProxy else { return }
                    shouldFollowBottom = true
                    if reduceMotion {
                        scrollProxy.scrollTo(ChatListContentView.bottomAnchorID, anchor: .bottom)
                    } else {
                        withAnimation(.easeOut(duration: 0.25)) {
                            scrollProxy.scrollTo(ChatListContentView.bottomAnchorID, anchor: .bottom)
                        }
                    }
                },
                onLiveComposerHeightChanged: { newHeight in
                    if liveComposerHeight != newHeight {
                        liveComposerHeight = newHeight
                    }
                },
                shouldTrackKeyboard: {
                    #if os(iOS)
                    shouldTrackKeyboard
                    #else
                    true
                    #endif
                }(),
                onAttachTap: {
                    isComposerFocused = false
                    isAttachmentMenuPresented = true
                },
                onBaseComposerHeightChanged: { newHeight in
                    if !isComposerExpanded && restingComposerHeight != newHeight {
                        restingComposerHeight = newHeight
                    }
                }
            )
        }
        #if os(iOS)
        .ignoresSafeArea(.keyboard)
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
                    modelChooserStyle: modelChooserStyle,
                    onTap: {
                        isComposerFocused = false
                        chatStore.send(.openModelSwitchSheet)
                    },
                    onSelectCompactConfig: { configId in
                        isComposerFocused = false
                        chatStore.send(.selectConfig(configId))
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
                    #if os(iOS)
                    Image(systemName: "ellipsis")
                        .frame(minWidth: 28, minHeight: 28)
                        .contentShape(Circle())
                    #else
                    Image(systemName: "ellipsis")
                    #endif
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
        .sheet(
            isPresented: $isAttachmentMenuPresented,
            onDismiss: handlePendingAttachmentAction
        ) {
            HomeAttachmentSheet { action in
                pendingAttachmentAction = action
                isAttachmentMenuPresented = false
            }
        }
        .photosPicker(
            isPresented: $isPhotoPickerPresented,
            selection: $selectedPhotoItems,
            maxSelectionCount: 6,
            matching: .images
        )
        .onChange(of: selectedPhotoItems) { _, items in
            guard !items.isEmpty else { return }
            selectedPhotoItems = []
            Task {
                for item in items {
                    guard let data = try? await item.loadTransferable(type: Data.self),
                          !data.isEmpty
                    else {
                        continue
                    }
                    let ext = item.supportedContentTypes.first?.preferredFilenameExtension ?? "jpg"
                    chatStore.send(.attachImageData(data, fileExtension: ext))
                }
            }
        }
        #if os(iOS)
        .fullScreenCover(isPresented: $isCameraPresented) {
            CameraPickerView(
                onCapture: { data in
                    isCameraPresented = false
                    chatStore.send(.attachImageData(data, fileExtension: "jpg"))
                },
                onCancel: {
                    isCameraPresented = false
                }
            )
            .ignoresSafeArea()
        }
        .fullScreenCover(
            item: Binding(
                get: { chatStore.previewImage },
                set: { image in
                    if image == nil {
                        chatStore.send(.dismissImagePreview)
                    }
                }
            )
        ) { image in
            ImageLightboxSheet(
                attachment: image,
                onClose: { chatStore.send(.dismissImagePreview) }
            )
        }
        .alert(
            Text("chat.attach.camera_unavailable.title"),
            isPresented: $isCameraUnavailableAlertPresented
        ) {
            Button("common.ok", role: .cancel) {}
        } message: {
            Text("chat.attach.camera_unavailable.body")
        }
        #else
        .sheet(
            item: Binding(
                get: { chatStore.previewImage },
                set: { image in
                    if image == nil {
                        chatStore.send(.dismissImagePreview)
                    }
                }
            )
        ) { image in
            ImageLightboxSheet(
                attachment: image,
                onClose: { chatStore.send(.dismissImagePreview) }
            )
        }
        #endif
        .alert(
            chatStore.alertTitleKey.map { Text(LocalizedStringKey($0)) } ?? Text(verbatim: ""),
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
        .overlay {
            if let approval = chatStore.pendingApproval {
                ToolApprovalDialogView(
                    prompt: approval,
                    onDeny: { chatStore.denyPendingApproval() },
                    onAllow: { chatStore.allowPendingApproval() }
                )
            }
        }
        .onChange(of: chatStore.pendingApproval != nil) { _, hasPendingApproval in
            if hasPendingApproval {
                isComposerFocused = false
            }
        }
        .onChange(of: isComposerFocused) { _, focused in
            if focused {
                chatStore.send(.warmup)
            }
        }
        #if os(iOS)
        .onAppear {
            isHomeVisible = true
        }
        .onDisappear {
            isHomeVisible = false
        }
        #endif
        .task {
            chatStore.send(.onAppear)
        }
    }

    private func handlePendingAttachmentAction() {
        guard let action = pendingAttachmentAction else { return }
        pendingAttachmentAction = nil
        switch action {
        case .photos:
            isPhotoPickerPresented = true
        #if os(iOS)
        case .camera:
            if CameraPickerView.isAvailable {
                isCameraPresented = true
            } else {
                isCameraUnavailableAlertPresented = true
            }
        #endif
        case .file, .folder:
            break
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
    let liveComposerHeight: CGFloat
    let restingComposerHeight: CGFloat
    let shouldFollowBottom: Binding<Bool>
    let isAtBottom: Binding<Bool>
    let onScrollProxyAvailable: (ScrollViewProxy?) -> Void
    let shouldTrackKeyboard: Bool
    let onContentTap: () -> Void

    @State private var containerSize: CGSize = .zero

    var body: some View {
        if chatStore.isLoadingConversation {
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(.bottom, liveComposerHeight)
                .contentShape(Rectangle())
                .onTapGesture(perform: onContentTap)
        } else if chatStore.turnSlots.isEmpty {
            HomeEmptyStateView(
                bottomComposerPadding: liveComposerHeight,
                shouldTrackKeyboard: shouldTrackKeyboard,
                onContentTap: onContentTap
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            ChatListView(
                chatStore: chatStore,
                containerSize: containerSize,
                restingComposerHeight: restingComposerHeight,
                liveComposerHeight: liveComposerHeight,
                shouldFollowBottom: shouldFollowBottom,
                isAtBottom: isAtBottom,
                onScrollProxyAvailable: onScrollProxyAvailable,
                onContentTap: onContentTap
            )
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .onGeometryChange(for: CGSize.self) { proxy in
                CGSize(width: round(proxy.size.width), height: round(proxy.size.height))
            } action: { _, newSize in
                guard newSize != containerSize else { return }
                containerSize = newSize
            }
        }
    }
}

private struct HomeTitleChipContainer: View {
    let chatStore: ChatStore
    let modelChooserStyle: ModelChooserStyleOption
    let onTap: () -> Void
    let onSelectCompactConfig: (String) -> Void

    var body: some View {
        let titleText = chatStore.displayConfig?.displayName ?? String(localized: "app.name")
        if modelChooserStyle == .compact {
            HomeCompactModelMenu(
                titleText: titleText,
                savedConfigs: chatStore.savedConfigs,
                activeConfig: chatStore.displayConfig,
                onSelectConfig: onSelectCompactConfig
            )
        } else {
            let hasConfigs = !chatStore.savedConfigs.isEmpty
            HomeTitleConfigChip(
                titleText: titleText,
                hasConfigs: hasConfigs,
                onTap: onTap
            )
        }
    }
}
