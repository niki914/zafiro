import SwiftUI

extension ChatListContentView {
    @ViewBuilder
    func scrollViewWithEdgeStyle(proxy: ScrollViewProxy) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            baseScrollView(proxy: proxy)
                .scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            baseScrollView(proxy: proxy)
        }
    }

    func baseScrollView(proxy: ScrollViewProxy) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(turnSlots) { slot in
                    let safeZoneMinHeight = safeZoneMinHeight(for: slot)
                    let isLastTurn = slot.isLastTurn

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
                        onToggleActionKey: { key, isExpanded in
                            if isGenerating && !isLastTurn {
                                shouldFollowBottom = false
                                followBottomTask?.cancel()
                                followBottomTask = nil
                            }
                            onToggleActionKey(key, isExpanded)
                        },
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
                    .id(slot.id)
                }

                Color.clear
                    .frame(height: bottomAnchorHeight)
                    .id(Self.bottomAnchorID)
            }
            .padding(.horizontal, contentHorizontalPadding)
            .padding(.top, contentTopPadding)
            .padding(.bottom, contentBottomPadding + max(restingComposerHeight, liveComposerHeight))
            .frame(maxWidth: maxContentColumnWidth)
            .frame(maxWidth: .infinity)
            .background {
                Color.clear
                    .contentShape(Rectangle())
                    .onTapGesture(perform: onContentTap)
            }
            #if os(iOS)
            .background(alignment: .topLeading) {
                ScrollToTopDisablerView()
                    .frame(width: 0, height: 0)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
            #endif
        }
        .scrollIndicators(.hidden)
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
                scheduleFollowBottom(proxy: proxy)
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
            handleAnchorAndConversationChange(trigger, proxy: proxy)
        }
        .onChange(of: scrollToBottomToken) { _, _ in
            guard !isLoadingConversation, !turnSlots.isEmpty else { return }
            shouldFollowBottom = true
            hasPendingUserScrollDecision = false
            scheduleFollowBottom(proxy: proxy, waitForLayoutFrame: true, requireGenerating: false)
        }
        .onAppear {
            handleAnchorAndConversationChange(
                AnchorTrigger(
                    anchor: pendingViewportAnchor,
                    turnCount: turnSlots.count,
                    isLoading: isLoadingConversation,
                    conversationId: conversationId,
                    hasViewportHeight: effectiveViewportHeight > 0
                ),
                proxy: proxy
            )
        }
    }

    func scheduleFollowBottom(
        proxy: ScrollViewProxy,
        waitForLayoutFrame: Bool = false,
        requireGenerating: Bool = true
    ) {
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
            let allowed = requireGenerating ? canAutoFollowBottom : canFollowBottomBase
            guard !Task.isCancelled, allowed else { return }
            proxy.scrollTo(Self.bottomAnchorID, anchor: .bottom)
        }
    }

    @ViewBuilder
    func scrollToBottomButton(proxy: ScrollViewProxy) -> some View {
        let action = {
            shouldFollowBottom = true
            hasPendingUserScrollDecision = false
            if reduceMotion {
                proxy.scrollTo(Self.bottomAnchorID, anchor: .bottom)
            } else {
                withAnimation(.easeOut(duration: 0.25)) {
                    proxy.scrollTo(Self.bottomAnchorID, anchor: .bottom)
                }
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

    func safeZoneMinHeight(for slot: ChatTurnSlot) -> CGFloat {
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

    func handleAnchorAndConversationChange(_ trigger: AnchorTrigger, proxy: ScrollViewProxy) {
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
                    proxy.scrollTo(anchor.turnId, anchor: .top)
                    try? await Task.sleep(for: .milliseconds(32))
                    guard !Task.isCancelled, scrollPhase != .interacting else { return }
                    proxy.scrollTo(anchor.turnId, anchor: .top)
                    onConsumeViewportAnchor(anchor.token)
                }
            }
            return
        }

        if trigger.conversationId != lastFollowedConversationId {
            lastFollowedConversationId = trigger.conversationId
            shouldFollowBottom = true
            hasPendingUserScrollDecision = false
            scheduleFollowBottom(proxy: proxy, waitForLayoutFrame: true, requireGenerating: false)
        }
    }
}
