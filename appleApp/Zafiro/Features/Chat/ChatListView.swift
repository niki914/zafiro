import SwiftUI

struct ChatListView: View {
    let chatStore: ChatStore
    let containerSize: CGSize
    let onContentTap: () -> Void

    var body: some View {
        ChatListContentView(
            turnSlots: chatStore.turnSlots,
            conversationId: chatStore.currentConversationId,
            isLoadingConversation: chatStore.isLoadingConversation,
            lastPromotedSteeringTurnId: chatStore.lastPromotedSteeringTurnId,
            pendingViewportAnchor: chatStore.pendingViewportAnchor,
            scrollToBottomToken: chatStore.scrollToBottomToken,
            containerSize: containerSize,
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
    let turnSlots: [ChatTurnSlot]
    let conversationId: String?
    let isLoadingConversation: Bool
    let lastPromotedSteeringTurnId: Int?
    let pendingViewportAnchor: ChatViewportAnchor?
    let scrollToBottomToken: Int
    var containerSize: CGSize = .zero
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
    let onUndoSteering: () -> Void
    let onDismissSteering: () -> Void

    @State private var scrollPosition = ScrollPosition(idType: ChatScrollTarget.self)
    @State private var scrollPhase: ScrollPhase = .idle
    @State private var shouldFollowBottom: Bool = true
    @State private var isAtBottom: Bool = true
    @State private var hasPendingUserScrollDecision: Bool = false
    @State private var isApplyingAnchor: Bool = false
    @State private var applyingAnchorToken: Int? = nil
    @State private var anchorTask: Task<Void, Never>? = nil
    @State private var localOuterSize: CGSize = .zero
    @State private var usableViewportHeight: CGFloat = 0
    @State private var heightCache = TurnHeightCache()
    @State private var lastFollowedConversationId: String? = nil

    private let contentTopPadding: CGFloat = 14
    private let contentBottomPadding: CGFloat = 20
    private let contentHorizontalPadding: CGFloat = 18
    private let maxContentColumnWidth: CGFloat = 720
    private let bottomAnchorHeight: CGFloat = 1

    private struct ScrollMetrics: Equatable {
        let isNearBottom: Bool
        let overflowPx: Int
        let viewportHeight: Int
    }

    private struct AnchorTrigger: Equatable {
        let anchor: ChatViewportAnchor?
        let turnCount: Int
        let isLoading: Bool
        let conversationId: String?
        let hasViewportHeight: Bool
    }

    private var resolvedOuterSize: CGSize {
        containerSize.width > 0 && containerSize.height > 0 ? containerSize : localOuterSize
    }

    private var effectiveViewportHeight: CGFloat {
        usableViewportHeight > 0 ? usableViewportHeight : resolvedOuterSize.height
    }

    private var maxBubbleWidth: CGFloat {
        let columnWidth = min(resolvedOuterSize.width, maxContentColumnWidth)
        let innerWidth = max(0, columnWidth - contentHorizontalPadding * 2)
        return innerWidth > 0 ? innerWidth * 0.82 : 300
    }

    private var userMessageMaxHeight: CGFloat? {
        let baseHeight = resolvedOuterSize.height > 0 ? resolvedOuterSize.height : usableViewportHeight
        return baseHeight > 0 ? baseHeight * 0.35 : nil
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
                    localOuterSize = newSize
                }

            if showScrollToBottomButton {
                scrollToBottomButton
                    .padding(.bottom, 10)
                    .transition(.scale.combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: 0.2), value: showScrollToBottomButton)
        .onDisappear {
            anchorTask?.cancel()
            anchorTask = nil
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
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(Array(turnSlots.enumerated()), id: \.element.id) { index, slot in
                    let isLastTurn = index == turnSlots.count - 1
                    let safeZoneMinHeight = safeZoneMinHeight(at: index, slot: slot, isLastTurn: isLastTurn)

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
                        onUndoSteering: onUndoSteering,
                        onDismissSteering: onDismissSteering
                    )
                    .id(ChatScrollTarget.turn(slot.id))
                }

                Color.clear
                    .frame(height: bottomAnchorHeight)
                    .id(ChatScrollTarget.bottomAnchor)
            }
            .scrollTargetLayout()
            .padding(.horizontal, contentHorizontalPadding)
            .padding(.top, contentTopPadding)
            .padding(.bottom, contentBottomPadding)
            .frame(maxWidth: maxContentColumnWidth)
            .frame(maxWidth: .infinity)
        }
        .scrollPosition($scrollPosition)
        .scrollDismissesKeyboard(.interactively)
        .onScrollPhaseChange { _, newPhase in
            scrollPhase = newPhase
            switch newPhase {
            case .interacting:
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
            let maxOffsetY = max(
                -geometry.contentInsets.top,
                geometry.contentSize.height + geometry.contentInsets.bottom - geometry.containerSize.height
            )
            let overflow = maxOffsetY - geometry.contentOffset.y
            let usable = max(
                0,
                geometry.containerSize.height - geometry.contentInsets.top - geometry.contentInsets.bottom
            )
            return ScrollMetrics(
                isNearBottom: overflow <= 24,
                overflowPx: overflow > 1 ? Int(ceil(overflow)) : 0,
                viewportHeight: Int(round(usable))
            )
        } action: { _, metrics in
            isAtBottom = metrics.isNearBottom
            if metrics.viewportHeight > 0 && Int(usableViewportHeight) != metrics.viewportHeight {
                usableViewportHeight = CGFloat(metrics.viewportHeight)
            }
            if shouldFollowBottom &&
                scrollPhase == .idle &&
                !hasPendingUserScrollDecision &&
                !isApplyingAnchor &&
                pendingViewportAnchor == nil &&
                !isLoadingConversation &&
                !turnSlots.isEmpty &&
                metrics.overflowPx > 1 {
                scrollPosition.scrollTo(edge: .bottom)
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
            Task { @MainActor in
                await Task.yield()
                scrollPosition.scrollTo(edge: .bottom)
            }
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
        .onTapGesture {
            onContentTap()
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

    private func safeZoneMinHeight(at index: Int, slot: ChatTurnSlot, isLastTurn: Bool) -> CGFloat {
        guard isLastTurn else { return 0 }
        guard effectiveViewportHeight > 0 else { return 0 }

        let topAllowance = max(slot.topGap, contentTopPadding)
        let availableForTurn = max(
            0,
            effectiveViewportHeight - topAllowance - contentBottomPadding - bottomAnchorHeight
        )
        guard availableForTurn > 0 else { return 0 }

        let isPromotedSteering = slot.id == lastPromotedSteeringTurnId
        if isPromotedSteering {
            guard index > 0 else { return 0 }
            let prevSlot = turnSlots[index - 1]
            guard let prevHeight = heightCache.heights[prevSlot.id], prevHeight > 0 else {
                return 0
            }
            let prevTopAllowance = max(prevSlot.topGap, contentTopPadding)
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
            if turnSlots.contains(where: { $0.id == anchor.turnId }) {
                applyingAnchorToken = anchor.token
                isApplyingAnchor = true
                shouldFollowBottom = anchor.followOnGeneration
                hasPendingUserScrollDecision = false
                lastFollowedConversationId = trigger.conversationId
                anchorTask?.cancel()
                anchorTask = Task { @MainActor in
                    defer {
                        if applyingAnchorToken == anchor.token {
                            applyingAnchorToken = nil
                            isApplyingAnchor = false
                        }
                    }
                    await Task.yield()
                    guard !Task.isCancelled else { return }
                    scrollPosition.scrollTo(id: ChatScrollTarget.turn(anchor.turnId), anchor: .top)
                    await Task.yield()
                    guard !Task.isCancelled else { return }
                    onConsumeViewportAnchor(anchor.token)
                }
            }
            return
        }

        if trigger.conversationId != lastFollowedConversationId {
            lastFollowedConversationId = trigger.conversationId
            shouldFollowBottom = true
            hasPendingUserScrollDecision = false
            Task { @MainActor in
                await Task.yield()
                scrollPosition.scrollTo(edge: .bottom)
            }
        }
    }
}
