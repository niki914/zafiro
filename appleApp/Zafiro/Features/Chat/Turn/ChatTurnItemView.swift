import SwiftUI

struct ChatTurnItemView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let slot: ChatTurnSlot
    let safeZoneMinHeight: CGFloat
    let maxBubbleWidth: CGFloat
    let userMessageMaxHeight: CGFloat?
    let onContentHeightChanged: ((Int, CGFloat) -> Void)?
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

    @State private var userBubbleOpacity: Double = 1.0

    var body: some View {
        let turn = slot.turn

        if turn.isCompactedDivider {
            CompactedDividerView(isCompacting: turn.isCompacting)
                .frame(maxWidth: .infinity)
                .padding(.top, slot.topGap)
        } else {
            let turnUi = TurnSectionMapper.map(
                turn: turn,
                alwaysShowDetailed: slot.alwaysShowDetailed,
                userToggledKeys: slot.turnUserToggledKeys,
                activeThinkingKey: slot.activeThinkingKey,
                isGenerating: slot.isGeneratingThisTurn
            )
            let canToggleAgentAction = !turn.blocks.isEmpty && !slot.isGeneratingThisTurn
            let userRowEligible = !turn.blocks.isEmpty || slot.isLastTurn
            let showUserRow = slot.isUserGroupTail && userRowEligible && (slot.alwaysShowActions || slot.showUserActionRow)
            let showAgentRow = canToggleAgentAction && (slot.alwaysShowActions || slot.showAgentActionRow)

            VStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 0) {
                    if turnUi.hasUserContent {
                        userContentBlock(
                            turnUi: turnUi,
                            showUserRow: showUserRow
                        )
                    }

                    if !turnUi.sections.isEmpty {
                        if turnUi.hasUserContent {
                            Spacer()
                                .frame(height: TurnSpacing.userToAssistant)
                        }

                        assistantSectionsBlock(
                            turn: turn,
                            sections: turnUi.sections,
                            canToggleAgentAction: canToggleAgentAction,
                            showAgentRow: showAgentRow
                        )
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .background {
                    if slot.shouldMeasureContentHeight {
                        Color.clear
                            .onGeometryChange(for: CGFloat.self) { proxy in
                                round(proxy.size.height)
                            } action: { _, newHeight in
                                onContentHeightChanged?(turn.id, newHeight)
                            }
                    }
                }

                if slot.isLastTurn, let pendingSteering = slot.pendingSteering, !pendingSteering.isEmpty {
                    PendingSteeringBubbleView(
                        steering: pendingSteering,
                        maxBubbleWidth: maxBubbleWidth,
                        userMessageMaxHeight: userMessageMaxHeight,
                        onCopy: { onCopyText(pendingSteering.text) },
                        onOpenPreview: onOpenPreview,
                        onUndo: onUndoSteering,
                        onDismiss: onDismissSteering,
                        onSelectImage: onSelectImage
                    )
                }
            }
            .frame(
                maxWidth: .infinity,
                minHeight: safeZoneMinHeight > 0 ? safeZoneMinHeight : nil,
                alignment: .topLeading
            )
            .padding(.top, slot.topGap)
            .task(id: "\(turn.id)_\(slot.isPromotedSteering)") {
                guard slot.isPromotedSteering else {
                    userBubbleOpacity = 1.0
                    return
                }
                if reduceMotion {
                    userBubbleOpacity = 1.0
                } else {
                    userBubbleOpacity = TurnSpacing.pendingSteeringBubbleOpacity
                    await Task.yield()
                    withAnimation(.easeOut(duration: 0.22)) {
                        userBubbleOpacity = 1.0
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func userContentBlock(
        turnUi: ChatTurnUiModel,
        showUserRow: Bool
    ) -> some View {
        VStack(alignment: .trailing, spacing: 0) {
            VStack(alignment: .trailing, spacing: 0) {
                let hasAttachments = turnUi.imageCount > 0 || turnUi.fileCount > 0
                if hasAttachments {
                    UserMessageAttachmentsView(
                        images: slot.turn.images,
                        files: slot.turn.files,
                        maxWidth: maxBubbleWidth,
                        onSelectImage: onSelectImage
                    )
                }

                if hasAttachments && !turnUi.userText.isEmpty {
                    Spacer()
                        .frame(height: TurnSpacing.userAttachmentToText)
                }

                if !turnUi.userText.isEmpty {
                    UserMessageBubbleView(
                        text: turnUi.userText,
                        position: slot.bubblePosition,
                        maxWidth: maxBubbleWidth,
                        maxHeight: userMessageMaxHeight,
                        onTap: {
                            onContentTap()
                            if !slot.alwaysShowActions && slot.userGroupTappable {
                                if reduceMotion {
                                    onToggleActionRow(slot.userGroupTailTurnId, .user)
                                } else {
                                    withAnimation(.snappy(duration: 0.22)) {
                                        onToggleActionRow(slot.userGroupTailTurnId, .user)
                                    }
                                }
                            }
                        },
                        onViewFullText: {
                            onOpenPreview("chat.preview.user_message", turnUi.userText)
                        }
                    )
                }
            }
            .opacity(userBubbleOpacity)

            if showUserRow {
                VStack(alignment: .trailing, spacing: 0) {
                    Spacer()
                        .frame(height: TurnSpacing.userBubbleToAction)

                    TurnActionRowView(
                        source: .user,
                        branch: nil,
                        isGenerating: slot.isGeneratingAny,
                        onCopy: { onCopyText(slot.userGroupText) },
                        onRegenerate: { onRegenerate(slot.turn.id) },
                        onFork: { onFork(slot.turn.id) },
                        onRewind: { onRewind(slot.turn.id) },
                        onSwitchBranch: { _ in }
                    )
                }
                .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
        .animation(reduceMotion ? nil : .snappy(duration: 0.22), value: showUserRow)
    }

    @ViewBuilder
    private func assistantSectionsBlock(
        turn: ChatTurn,
        sections: [ChatTurnSection],
        canToggleAgentAction: Bool,
        showAgentRow: Bool
    ) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            ForEach(Array(sections.enumerated()), id: \.element.id) { sectionIndex, section in
                if sectionIndex > 0 {
                    Spacer()
                        .frame(height: TurnSpacing.assistantSection)
                }

                sectionView(
                    section: section,
                    isLastSection: sectionIndex == sections.count - 1,
                    turnId: turn.id,
                    canToggleAgentAction: canToggleAgentAction
                )
            }

            if showAgentRow {
                VStack(alignment: .leading, spacing: 0) {
                    Spacer()
                        .frame(height: TurnSpacing.assistantToAction)

                    TurnActionRowView(
                        source: .agent,
                        branch: slot.branch,
                        isGenerating: slot.isGeneratingAny,
                        onCopy: { onCopyText(turn.allAssistantText) },
                        onRegenerate: { onRegenerate(turn.id) },
                        onFork: { onFork(turn.id) },
                        onRewind: { onRewind(turn.id) },
                        onSwitchBranch: { delta in onSwitchBranch(turn.id, delta) }
                    )
                }
                .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(reduceMotion ? nil : .snappy(duration: 0.22), value: showAgentRow)
    }

    @ViewBuilder
    private func sectionView(
        section: ChatTurnSection,
        isLastSection: Bool,
        turnId: Int,
        canToggleAgentAction: Bool
    ) -> some View {
        switch section {
        case .text(_, let text):
            AssistantMarkdownView(
                text: text,
                isStreaming: slot.isGeneratingThisTurn && isLastSection,
                onCopyCode: onCopyText,
                onContentTap: {
                    onContentTap()
                    if !slot.alwaysShowActions && canToggleAgentAction {
                        if reduceMotion {
                            onToggleActionRow(turnId, .agent)
                        } else {
                            withAnimation(.snappy(duration: 0.22)) {
                                onToggleActionRow(turnId, .agent)
                            }
                        }
                    }
                }
            )

        case .step(_, let action):
            StandaloneActionCardView(
                action: action,
                onToggle: {
                    onToggleActionKey(action.key, !action.isExpanded)
                },
                onCopyText: onCopyText
            ) {
                ActionBodyView(
                    bodyModel: action.body,
                    titleKeyForPreview: action.titleKey ?? "chat.preview.user_message",
                    onCopyText: onCopyText,
                    onOpenPreview: onOpenPreview,
                    onSelectImage: onSelectImage
                )
            }

        case .wrappedSteps(let key, let steps, let isExpanded):
            WrappedStepsContainerView(
                wrapKey: key,
                steps: steps,
                isExpanded: isExpanded,
                onToggleAction: onToggleActionKey,
                onCopyText: onCopyText,
                onOpenPreview: onOpenPreview,
                onSelectImage: onSelectImage
            )

        case .error(_, let action), .retrying(_, let action):
            StandaloneActionCardView(
                action: action,
                onToggle: {},
                onCopyText: onCopyText
            ) {
                ActionBodyView(
                    bodyModel: action.body,
                    titleKeyForPreview: action.titleKey ?? "chat.preview.user_message",
                    onCopyText: onCopyText,
                    onOpenPreview: onOpenPreview,
                    onSelectImage: onSelectImage
                )
            }
        }
    }
}
