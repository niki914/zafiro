import SwiftUI

struct HomeComposerContainer: View {
    private static let topPadding: CGFloat = 6
    private static let restingBottomPadding: CGFloat = 10
    private static let keyboardGap: CGFloat = 16
    private static let verticalPadding: CGFloat = topPadding + restingBottomPadding

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let chatStore: ChatStore
    let isFocused: FocusState<Bool>.Binding
    let isExpanded: Binding<Bool>
    let showScrollToBottomButton: Bool
    let onScrollToBottomTap: () -> Void
    let onLiveComposerHeightChanged: (CGFloat) -> Void
    let shouldTrackKeyboard: Bool
    let onAttachTap: () -> Void
    let onBaseComposerHeightChanged: (CGFloat) -> Void

    #if os(iOS)
    @State private var keyboardObserver = KeyboardInsetObserver()
    #endif

    private var hasAttachments: Bool {
        !chatStore.draftImages.isEmpty || !chatStore.draftFiles.isEmpty
    }

    private var effectiveBottomPadding: CGFloat {
        #if os(iOS)
        if keyboardObserver.isKeyboardVisible {
            return keyboardObserver.keyboardLiftAboveSafeArea + Self.keyboardGap
        }
        return Self.restingBottomPadding
        #else
        return Self.restingBottomPadding
        #endif
    }

    var body: some View {
        // WHY: 按钮行与编辑框同层走同一布局事务；内层 VStack 单独测高回传，按钮行不计入 liveComposerHeight
        VStack(alignment: .leading, spacing: 8) {
            if showScrollToBottomButton {
                ScrollToBottomButtonView(action: onScrollToBottomTap)
                    .frame(maxWidth: .infinity)
                    .transition(.scale.combined(with: .opacity))
            }

            VStack(alignment: .leading, spacing: 8) {
                if hasAttachments {
                    ComposerAttachmentStripView(
                        images: chatStore.draftImages,
                        files: chatStore.draftFiles,
                        onRemoveImage: { key in
                            chatStore.send(.removeDraftImage(key))
                        }
                    )
                    .transition(.opacity.combined(with: .move(edge: .bottom)))
                }

                ChatComposerView(
                    text: Binding(
                        get: { chatStore.input },
                        set: { chatStore.send(.inputChanged($0)) }
                    ),
                    isExpanded: isExpanded,
                    sendMode: chatStore.sendButtonMode,
                    contextProgress: chatStore.contextProgress,
                    isDisabled: chatStore.isLoadingConversation,
                    isFocused: isFocused,
                    hasSendableAttachments: chatStore.hasSendableAttachments,
                    hasPendingImages: chatStore.hasPendingDraftImages,
                    onAttachTap: onAttachTap,
                    onSendTap: {
                        if chatStore.hasSendableContent {
                            isFocused.wrappedValue = false
                        }
                        chatStore.send(.send)
                    },
                    onStopTap: {
                        chatStore.send(.stopGenerating)
                    }
                )
                .onGeometryChange(for: CGFloat.self) { proxy in
                    round(proxy.size.height)
                } action: { _, newHeight in
                    guard newHeight > 0 else { return }
                    onBaseComposerHeightChanged(newHeight + Self.verticalPadding)
                }
            }
            .animation(ComposerMotion.expansionAnimation(reduceMotion: reduceMotion), value: hasAttachments)
            .padding(.top, showScrollToBottomButton ? 2 : Self.topPadding)
            .padding(.bottom, effectiveBottomPadding)
            .onGeometryChange(for: CGFloat.self) { proxy in
                round(proxy.size.height)
            } action: { _, newHeight in
                guard newHeight > 0 else { return }
                onLiveComposerHeightChanged(newHeight)
            }
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: showScrollToBottomButton)
        .padding(.horizontal, 16)
        .frame(maxWidth: 720)
        .frame(maxWidth: .infinity)
        #if os(iOS)
        .background(alignment: .bottom) {
            WindowHostProbeView { window in
                keyboardObserver.attachWindow(window)
            }
            .frame(width: 0, height: 0)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { notification in
            guard shouldTrackKeyboard else { return }
            keyboardObserver.handleKeyboardNotification(notification, isHiding: false)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillChangeFrameNotification)) { notification in
            guard shouldTrackKeyboard else { return }
            keyboardObserver.handleKeyboardNotification(notification, isHiding: false)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { notification in
            keyboardObserver.handleKeyboardNotification(notification, isHiding: true)
        }
        #endif
    }
}

private struct ScrollToBottomButtonView: View {
    let action: () -> Void

    var body: some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            Button(action: action) {
                Image(systemName: "arrow.down")
                    .font(.system(size: 14, weight: .semibold))
                    .frame(width: 24, height: 24)
            }
            .buttonStyle(.glass)
            .buttonBorderShape(.circle)
            .accessibilityLabel(Text("chat.scroll_to_bottom"))
        } else {
            Button(action: action) {
                Image(systemName: "arrow.down")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(.primary)
                    .frame(width: 36, height: 36)
                    .background(.thinMaterial, in: Circle())
                    .overlay(Circle().strokeBorder(.primary.opacity(0.08), lineWidth: 1))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("chat.scroll_to_bottom"))
        }
    }
}
