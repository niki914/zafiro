import SwiftUI

struct ChatListView: View {
    let chatStore: ChatStore
    let containerSize: CGSize
    let restingComposerHeight: CGFloat
    let liveComposerHeight: CGFloat
    let onContentTap: () -> Void

    init(
        chatStore: ChatStore,
        containerSize: CGSize,
        restingComposerHeight: CGFloat = 0,
        liveComposerHeight: CGFloat = 0,
        onContentTap: @escaping () -> Void
    ) {
        self.chatStore = chatStore
        self.containerSize = containerSize
        self.restingComposerHeight = restingComposerHeight
        self.liveComposerHeight = liveComposerHeight
        self.onContentTap = onContentTap
    }

    var body: some View {
        ChatListContentView(
            turnSlots: chatStore.turnSlots,
            conversationId: chatStore.currentConversationId,
            isLoadingConversation: chatStore.isLoadingConversation,
            lastPromotedSteeringTurnId: chatStore.lastPromotedSteeringTurnId,
            pendingViewportAnchor: chatStore.pendingViewportAnchor,
            scrollToBottomToken: chatStore.scrollToBottomToken,
            containerSize: containerSize,
            restingComposerHeight: restingComposerHeight,
            liveComposerHeight: liveComposerHeight,
            onConsumeViewportAnchor: { token in
                chatStore.send(.consumeViewportAnchor(token))
            },
            onContentTap: onContentTap,
            onToggleActionRow: { turnId, source in
                chatStore.send(.toggleActionRow(turnId: turnId, source: source))
            },
            onToggleActionKey: { key, isExpanded in
                chatStore.send(.toggleActionKey(key: key, isExpanded: isExpanded))
            },
            onCopyText: { text in
                chatStore.send(.copyText(text))
            },
            onRegenerate: { turnId in
                chatStore.send(.regenerateAt(turnId: turnId))
            },
            onFork: { turnId in
                chatStore.send(.forkAt(turnId: turnId))
            },
            onRewind: { turnId in
                chatStore.send(.rewindAt(turnId: turnId))
            },
            onSwitchBranch: { turnId, delta in
                chatStore.send(.switchTurnBranch(turnId: turnId, delta: delta))
            },
            onOpenPreview: { titleKey, content in
                chatStore.send(.openPreview(titleKey: titleKey, content: content))
            },
            onSelectImage: { image in
                chatStore.send(.openImagePreview(image))
            },
            onUndoSteering: {
                chatStore.send(.undoSteering)
            },
            onDismissSteering: {
                chatStore.send(.dismissSteering)
            }
        )
    }
}

@MainActor
private final class TurnHeightCache {
    var heights: [Int: CGFloat] = [:]
}

struct ChatListContentView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let turnSlots: [ChatTurnSlot]
    let conversationId: String?
    let isLoadingConversation: Bool
    let lastPromotedSteeringTurnId: Int?
    let pendingViewportAnchor: ChatViewportAnchor?
    let scrollToBottomToken: Int
    var containerSize: CGSize = .zero
    var restingComposerHeight: CGFloat = 0
    var liveComposerHeight: CGFloat = 0
    let onConsumeViewportAnchor: (Int) -> Void
    let onContentTap: () -> Void
    let onToggleActionRow: (Int, ChatActionSource) -> Void
    let onToggleActionKey: (String, Bool) -> Void
    let onCopyText: (String) -> Void
    let onRegenerate: (Int) -> Void
    let onFork: (Int) -> Void
    let onRewind: (Int) -> Void
    let onSwitchBranch: (Int, Int) -> Void
    let onOpenPreview: (String, String) -> Void
    var onSelectImage: (ChatImageAttachment) -> Void = { _ in }
    let onUndoSteering: () -> Void
    let onDismissSteering: () -> Void

    @State private var scrollPosition = ScrollPosition(idType: Int.self)
    @State private var scrollPhase: ScrollPhase = .idle
    @State private var shouldFollowBottom: Bool = true
    @State private var isAtBottom: Bool = true
    @State private var hasPendingUserScrollDecision: Bool = false
    @State private var isApplyingAnchor: Bool = false
    @State private var applyingAnchorToken: Int? = nil
    @State private var anchorTask: Task<Void, Never>? = nil
    @State private var followBottomTask: Task<Void, Never>? = nil
    @State private var localOuterSize: CGSize = .zero
    @State private var heightCache = TurnHeightCache()
    @State private var lastFollowedConversationId: String? = nil

    private let contentTopPadding: CGFloat = 14
    private let contentBottomPadding: CGFloat = 20
    private let contentHorizontalPadding: CGFloat = 18
    private let maxContentColumnWidth: CGFloat = 720
    private let bottomAnchorHeight: CGFloat = 1

    private struct ScrollMetrics: Equatable {
        let isNearBottom: Bool
        let hasOverflow: Bool
        let contentHeightPx: Int
    }

    private struct AnchorTrigger: Equatable {
        let anchor: ChatViewportAnchor?
        let turnCount: Int
        let isLoading: Bool
        let conversationId: String?
        let hasViewportHeight: Bool
    }

    private var resolvedOuterWidth: CGFloat {
        containerSize.width > 0 ? containerSize.width : localOuterSize.width
    }

    private var resolvedContainerHeight: CGFloat {
        containerSize.height > 0 ? containerSize.height : localOuterSize.height
    }

    private var effectiveViewportHeight: CGFloat {
        max(0, resolvedContainerHeight - restingComposerHeight)
    }

    private var scrollToBottomButtonBottomPadding: CGFloat {
        max(restingComposerHeight, liveComposerHeight) + 10
    }

    private var maxBubbleWidth: CGFloat {
        let columnWidth = min(resolvedOuterWidth, maxContentColumnWidth)
        let innerWidth = max(0, columnWidth - contentHorizontalPadding * 2)
        return innerWidth > 0 ? innerWidth * 0.82 : 300
    }

    private var userMessageMaxHeight: CGFloat? {
        effectiveViewportHeight > 0 ? effectiveViewportHeight * 0.35 : nil
    }

    private var canAutoFollowBottom: Bool {
        shouldFollowBottom &&
            scrollPhase == .idle &&
            !hasPendingUserScrollDecision &&
            !isApplyingAnchor &&
            pendingViewportAnchor == nil &&
            !isLoadingConversation &&
            !turnSlots.isEmpty
    }

    private var showScrollToBottomButton: Bool {
        !isLoadingConversation && !turnSlots.isEmpty && !shouldFollowBottom && !isAtBottom
    }

    var body: some View {
        ZStack(alignment: .bottom) {
            scrollViewWithEdgeStyle
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .onGeometryChange(for: CGSize.self) { proxy in
                    CGSize(width: round(proxy.size.width), height: round(proxy.size.height))
                } action: { _, newSize in
                    if localOuterSize != newSize {
                        localOuterSize = newSize
                    }
                }

            if showScrollToBottomButton {
                scrollToBottomButton
                    .padding(.bottom, scrollToBottomButtonBottomPadding)
                    .animation(
                        ComposerMotion.expansionAnimation(reduceMotion: reduceMotion),
                        value: scrollToBottomButtonBottomPadding
                    )
                    .transition(.scale.combined(with: .opacity))
            }
        }
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: showScrollToBottomButton)
        .onDisappear {
            anchorTask?.cancel()
            anchorTask = nil
            followBottomTask?.cancel()
            followBottomTask = nil
            isApplyingAnchor = false
            applyingAnchorToken = nil
        }
    }

    @ViewBuilder
    private var scrollViewWithEdgeStyle: some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            baseScrollView
                .scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            baseScrollView
        }
    }

    private var baseScrollView: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(turnSlots) { slot in
                    let safeZoneMinHeight = safeZoneMinHeight(for: slot)

                    ChatTurnItemView(
                        slot: slot,
                        safeZoneMinHeight: safeZoneMinHeight,
                        maxBubbleWidth: maxBubbleWidth,
                        userMessageMaxHeight: userMessageMaxHeight,
                        onContentHeightChanged: { turnId, height in
                            heightCache.heights[turnId] = height
                        },
                        onContentTap: onContentTap,
                        onToggleActionRow: onToggleActionRow,
                        onToggleActionKey: onToggleActionKey,
                        onCopyText: onCopyText,
                        onRegenerate: onRegenerate,
                        onFork: onFork,
                        onRewind: onRewind,
                        onSwitchBranch: onSwitchBranch,
                        onOpenPreview: onOpenPreview,
                        onSelectImage: onSelectImage,
                        onUndoSteering: onUndoSteering,
                        onDismissSteering: onDismissSteering
                    )
                }

                Color.clear
                    .frame(height: bottomAnchorHeight)
            }
            .scrollTargetLayout()
            .padding(.horizontal, contentHorizontalPadding)
            .padding(.top, contentTopPadding)
            .padding(.bottom, contentBottomPadding + restingComposerHeight)
            .frame(maxWidth: maxContentColumnWidth)
            .frame(maxWidth: .infinity)
            .background {
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture(perform: onContentTap)
            }
        }
        .scrollIndicators(.hidden)
        .scrollPosition($scrollPosition)
        .scrollDismissesKeyboard(.interactively)
        .onScrollPhaseChange { _, newPhase in
            scrollPhase = newPhase
            switch newPhase {
            case .interacting:
                followBottomTask?.cancel()
                followBottomTask = nil
                if let activeToken = applyingAnchorToken {
                    anchorTask?.cancel()
                    anchorTask = nil
                    applyingAnchorToken = nil
                    isApplyingAnchor = false
                    onConsumeViewportAnchor(activeToken)
                }
                shouldFollowBottom = false
                hasPendingUserScrollDecision = true
            case .idle:
                if hasPendingUserScrollDecision {
                    shouldFollowBottom = isAtBottom
                    hasPendingUserScrollDecision = false
                }
            case .tracking, .decelerating, .animating:
                break
            }
        }
        .onScrollGeometryChange(for: ScrollMetrics.self) { geometry in
            let distanceToBottom = geometry.contentSize.height - geometry.visibleRect.maxY
            let fitsInViewport = geometry.contentSize.height <= geometry.visibleRect.height + 1
            let isNearBottom = fitsInViewport || distanceToBottom <= 24
            let hasOverflow = !fitsInViewport && distanceToBottom > 1
            return ScrollMetrics(
                isNearBottom: isNearBottom,
                hasOverflow: hasOverflow,
                contentHeightPx: Int(ceil(geometry.contentSize.height))
            )
        } action: { oldMetrics, metrics in
            if isAtBottom != metrics.isNearBottom {
                isAtBottom = metrics.isNearBottom
            }
            if metrics.hasOverflow &&
                oldMetrics.contentHeightPx > 0 &&
                metrics.contentHeightPx > oldMetrics.contentHeightPx &&
                canAutoFollowBottom {
                scheduleFollowBottom()
            }
        }
        .onChange(
            of: AnchorTrigger(
                anchor: pendingViewportAnchor,
                turnCount: turnSlots.count,
                isLoading: isLoadingConversation,
                conversationId: conversationId,
                hasViewportHeight: effectiveViewportHeight > 0
            )
        ) { _, trigger in
            handleAnchorAndConversationChange(trigger)
        }
        .onChange(of: scrollToBottomToken) { _, _ in
            guard !isLoadingConversation, !turnSlots.isEmpty else { return }
            shouldFollowBottom = true
            hasPendingUserScrollDecision = false
            scheduleFollowBottom(waitForLayoutFrame: true)
        }
        .onAppear {
            handleAnchorAndConversationChange(
                AnchorTrigger(
                    anchor: pendingViewportAnchor,
                    turnCount: turnSlots.count,
                    isLoading: isLoadingConversation,
                    conversationId: conversationId,
                    hasViewportHeight: effectiveViewportHeight > 0
                )
            )
        }
    }

    private func scheduleFollowBottom(waitForLayoutFrame: Bool = false) {
        if !waitForLayoutFrame, followBottomTask != nil {
            return
        }
        followBottomTask?.cancel()
        followBottomTask = Task { @MainActor in
            defer { followBottomTask = nil }
            await Task.yield()
            if waitForLayoutFrame {
                try? await Task.sleep(for: .milliseconds(16))
            }
            guard !Task.isCancelled, canAutoFollowBottom else { return }
            scrollPosition.scrollTo(edge: .bottom)
        }
    }

    @ViewBuilder
    private var scrollToBottomButton: some View {
        let action = {
            shouldFollowBottom = true
            hasPendingUserScrollDecision = false
            withAnimation(.easeOut(duration: 0.25)) {
                scrollPosition.scrollTo(edge: .bottom)
            }
        }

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

    private func safeZoneMinHeight(for slot: ChatTurnSlot) -> CGFloat {
        guard slot.isLastTurn else { return 0 }
        guard effectiveViewportHeight > 0 else { return 0 }

        let isFirstTurn = turnSlots.first?.id == slot.id
        let topAllowance = isFirstTurn ? contentTopPadding : slot.topGap
        let availableForTurn = max(
            0,
            effectiveViewportHeight - topAllowance - contentBottomPadding - bottomAnchorHeight
        )
        guard availableForTurn > 0 else { return 0 }

        let isPromotedSteering = slot.id == lastPromotedSteeringTurnId
        if isPromotedSteering {
            guard turnSlots.count >= 2 else { return 0 }
            let prevSlot = turnSlots[turnSlots.count - 2]
            guard let prevHeight = heightCache.heights[prevSlot.id], prevHeight > 0 else {
                return 0
            }
            let prevIsFirst = turnSlots.first?.id == prevSlot.id
            let prevTopAllowance = prevIsFirst ? contentTopPadding : prevSlot.topGap
            let baseForPair = max(
                0,
                effectiveViewportHeight - prevTopAllowance - contentBottomPadding - bottomAnchorHeight
            )
            return max(0, baseForPair - prevHeight - slot.topGap)
        }
        return availableForTurn
    }

    private func handleAnchorAndConversationChange(_ trigger: AnchorTrigger) {
        if trigger.conversationId != lastFollowedConversationId {
            heightCache.heights.removeAll()
        }

        guard !trigger.isLoading else { return }
        if trigger.turnCount == 0 {
            lastFollowedConversationId = trigger.conversationId
            return
        }
        guard trigger.hasViewportHeight else { return }

        if let anchor = trigger.anchor {
            guard applyingAnchorToken != anchor.token else { return }
            if let targetSlot = turnSlots.first(where: { $0.id == anchor.turnId }) {
                applyingAnchorToken = anchor.token
                isApplyingAnchor = true
                shouldFollowBottom = anchor.followOnGeneration
                hasPendingUserScrollDecision = false
                lastFollowedConversationId = trigger.conversationId
                followBottomTask?.cancel()
                followBottomTask = nil
                anchorTask?.cancel()
                let shouldWaitForLayout = targetSlot.shouldMeasureContentHeight
                anchorTask = Task { @MainActor in
                    defer {
                        if applyingAnchorToken == anchor.token {
                            applyingAnchorToken = nil
                            isApplyingAnchor = false
                        }
                    }
                    await Task.yield()
                    if shouldWaitForLayout {
                        for _ in 0..<6 {
                            guard !Task.isCancelled else { return }
                            if heightCache.heights[anchor.turnId] != nil {
                                break
                            }
                            try? await Task.sleep(for: .milliseconds(16))
                        }
                    }
                    try? await Task.sleep(for: .milliseconds(16))
                    guard !Task.isCancelled, scrollPhase != .interacting else { return }
                    scrollPosition.scrollTo(id: anchor.turnId, anchor: .top)
                    try? await Task.sleep(for: .milliseconds(32))
                    guard !Task.isCancelled, scrollPhase != .interacting else { return }
                    scrollPosition.scrollTo(id: anchor.turnId, anchor: .top)
                    onConsumeViewportAnchor(anchor.token)
                }
            }
            return
        }

        if trigger.conversationId != lastFollowedConversationId {
            lastFollowedConversationId = trigger.conversationId
            shouldFollowBottom = true
            hasPendingUserScrollDecision = false
            scheduleFollowBottom(waitForLayoutFrame: true)
        }
    }
}
