import SwiftUI

struct ChatTurnView: View {
    let turn: ChatTurn
    let bubblePosition: ChatUserBubblePosition
    let isLastTurn: Bool
    let isUserGroupTail: Bool
    let userGroupTailTurnId: Int
    let userGroupTappable: Bool
    let userGroupText: String
    let alwaysShowActions: Bool
    let expandedActionTurnId: Int?
    let expandedActionSource: ChatActionSource?
    let userToggledKeys: [String: Bool]
    let isGenerating: Bool
    let branch: ChatTurnBranch?
    let pendingSteering: ChatPendingSteering?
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

    private var showUserActionRow: Bool {
        let eligible = !turn.blocks.isEmpty || isLastTurn
        guard isUserGroupTail && eligible else { return false }
        if alwaysShowActions { return true }
        return expandedActionTurnId == turn.id && expandedActionSource == .user
    }

    private var canToggleAgentAction: Bool {
        !turn.blocks.isEmpty && (!isGenerating || !isLastTurn)
    }

    private var showAgentActionRow: Bool {
        guard canToggleAgentAction else { return false }
        if alwaysShowActions { return true }
        return expandedActionTurnId == turn.id && expandedActionSource == .agent
    }

    var body: some View {
        if turn.isCompactedDivider {
            CompactedDividerView(isCompacting: turn.isCompacting)
        } else {
            VStack(alignment: .leading, spacing: 0) {
                if !turn.userText.isEmpty || turn.imageCount > 0 || turn.fileCount > 0 {
                    userSection
                }

                let visibleBlocks = turn.blocks.enumerated().filter { $0.element.isVisible }
                if !visibleBlocks.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        ForEach(visibleBlocks, id: \.element.id) { blockIndex, block in
                            blockView(block: block, blockIndex: blockIndex)
                        }

                        if showAgentActionRow {
                            TurnActionRowView(
                                source: .agent,
                                branch: branch,
                                onCopy: { onCopyText(turn.allAssistantText) },
                                onRegenerate: { onRegenerate(turn.id) },
                                onFork: { onFork(turn.id) },
                                onRewind: { onRewind(turn.id) },
                                onSwitchBranch: { delta in onSwitchBranch(turn.id, delta) }
                            )
                            .padding(.top, 2)
                            .transition(.opacity)
                        }
                    }
                    .padding(.top, 14)
                }

                if isLastTurn, let pendingSteering, !pendingSteering.isEmpty {
                    PendingSteeringBubbleView(
                        steering: pendingSteering,
                        onCopy: { onCopyText(pendingSteering.text) },
                        onUndo: onUndoSteering,
                        onDismiss: onDismissSteering
                    )
                    .padding(.top, 18)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var userSection: some View {
        VStack(alignment: .trailing, spacing: 6) {
            if turn.imageCount > 0 || turn.fileCount > 0 {
                HStack(spacing: 6) {
                    if turn.imageCount > 0 {
                        Label("\(turn.imageCount)", systemImage: "photo")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(Color.secondary.opacity(0.12), in: Capsule())
                    }
                    if turn.fileCount > 0 {
                        Label("\(turn.fileCount)", systemImage: "doc")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 4)
                            .background(Color.secondary.opacity(0.12), in: Capsule())
                    }
                }
            }

            if !turn.userText.isEmpty {
                UserMessageBubbleView(
                    text: turn.userText,
                    position: bubblePosition,
                    onTap: {
                        onContentTap()
                        if !alwaysShowActions && userGroupTappable {
                            onToggleActionRow(userGroupTailTurnId, .user)
                        }
                    },
                    onViewFullText: {
                        onOpenPreview("chat.preview.user_message", turn.userText)
                    }
                )
            }

            if showUserActionRow {
                TurnActionRowView(
                    source: .user,
                    branch: nil,
                    onCopy: { onCopyText(userGroupText) },
                    onRegenerate: { onRegenerate(turn.id) },
                    onFork: { onFork(turn.id) },
                    onRewind: { onRewind(turn.id) },
                    onSwitchBranch: { _ in }
                )
                .transition(.opacity)
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
    }

    private func hasSuccessor(after blockIndex: Int) -> Bool {
        guard blockIndex + 1 < turn.blocks.count else { return false }
        for index in (blockIndex + 1)..<turn.blocks.count {
            if turn.blocks[index].isVisible {
                return true
            }
        }
        return false
    }

    @ViewBuilder
    private func blockView(block: ChatTurnBlock, blockIndex: Int) -> some View {
        switch block {
        case .text(_, let text):
            Text(text)
                .font(.body)
                .lineSpacing(5)
                .foregroundStyle(.primary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .textSelection(.enabled)
                .contentShape(Rectangle())
                .onTapGesture {
                    onContentTap()
                    if !alwaysShowActions && canToggleAgentAction {
                        onToggleActionRow(turn.id, .agent)
                    }
                }

        case .thinking(_, let text, let isComplete):
            let actionKey = "\(turn.id)_thinking_\(blockIndex)"
            let defaultExpanded = !hasSuccessor(after: blockIndex)
            let isExpanded = userToggledKeys[actionKey] ?? defaultExpanded
            ThinkingActionCardView(
                text: text,
                isRunning: !isComplete,
                isExpanded: isExpanded,
                onToggle: {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                        onToggleActionKey(actionKey, !isExpanded)
                    }
                },
                onOpenPreview: {
                    onOpenPreview("chat.thinking.title", text)
                }
            )

        case .tool(let id, let name, let label, let toolState, let argumentsJson, let resultText, let failedReason):
            let actionKey = "\(turn.id)_tool_\(id)"
            let isExpanded = userToggledKeys[actionKey] ?? false
            ToolActionCardView(
                label: label.isEmpty ? name : label,
                state: toolState,
                argumentsJson: argumentsJson,
                resultText: resultText,
                failedReason: failedReason,
                isExpanded: isExpanded,
                onToggle: {
                    withAnimation(.spring(response: 0.28, dampingFraction: 0.86)) {
                        onToggleActionKey(actionKey, !isExpanded)
                    }
                }
            )

        case .error(_, let display):
            ErrorCardView(
                display: display,
                onCopy: { detail in onCopyText(detail) },
                onOpenPreview: { detail in
                    onOpenPreview(display.titleKey, detail)
                }
            )

        case .retrying(_, let attempt, let maxAttempts, let reason):
            RetryingCardView(
                attempt: attempt,
                maxAttempts: maxAttempts,
                reason: reason
            )
        }
    }
}

private struct UserMessageBubbleView: View {
    let text: String
    let position: ChatUserBubblePosition
    let onTap: () -> Void
    let onViewFullText: () -> Void

    private static let overflowCharacterThreshold = 360
    private static let overflowNewlineThreshold = 8

    private var isLikelyOverflow: Bool {
        if text.count > Self.overflowCharacterThreshold {
            return true
        }
        let lineBreaks = text.reduce(into: 0) { count, ch in
            if ch == "\n" { count += 1 }
        }
        return lineBreaks >= Self.overflowNewlineThreshold
    }

    private var radii: RectangleCornerRadii {
        let outer: CGFloat = 22
        let inner: CGFloat = 4
        switch position {
        case .single:
            return RectangleCornerRadii(
                topLeading: outer,
                bottomLeading: outer,
                bottomTrailing: 4,
                topTrailing: outer
            )
        case .groupFirst:
            return RectangleCornerRadii(
                topLeading: outer,
                bottomLeading: outer,
                bottomTrailing: inner,
                topTrailing: outer
            )
        case .groupMid:
            return RectangleCornerRadii(
                topLeading: outer,
                bottomLeading: outer,
                bottomTrailing: inner,
                topTrailing: inner
            )
        case .groupLast:
            return RectangleCornerRadii(
                topLeading: outer,
                bottomLeading: outer,
                bottomTrailing: 4,
                topTrailing: inner
            )
        }
    }

    var body: some View {
        let shape = UnevenRoundedRectangle(cornerRadii: radii, style: .continuous)
        VStack(alignment: .trailing, spacing: 6) {
            Text(text)
                .font(.body)
                .foregroundStyle(.primary)
                .multilineTextAlignment(.leading)
                .lineLimit(isLikelyOverflow ? 10 : nil)
                .textSelection(.enabled)

            if isLikelyOverflow {
                Button {
                    onViewFullText()
                } label: {
                    Text("chat.action.view_full")
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(.tint)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 11)
        .background(Color.accentColor.opacity(0.18), in: shape)
        .frame(maxWidth: 320, alignment: .trailing)
        .contentShape(shape)
        .onTapGesture(perform: onTap)
    }
}

private struct ThinkingActionCardView: View {
    let text: String
    let isRunning: Bool
    let isExpanded: Bool
    let onToggle: () -> Void
    let onOpenPreview: () -> Void

    private var headerPreview: String? {
        ChatConversationMapper.thinkingPreview(of: text)
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: isExpanded ? 16 : 20, style: .continuous)
        VStack(alignment: .leading, spacing: 0) {
            Button(action: onToggle) {
                HStack(spacing: 10) {
                    ZStack {
                        Circle()
                            .fill(Color.accentColor.opacity(0.12))
                            .frame(width: 24, height: 24)
                        Image(systemName: "brain.head.profile")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(.secondary)
                    }

                    HStack(spacing: 4) {
                        Text("chat.thinking.title")
                            .font(.subheadline.weight(.medium))
                        if let preview = headerPreview {
                            Text("· \(preview)")
                                .font(.subheadline)
                                .lineLimit(1)
                        }
                    }
                    .foregroundStyle(isExpanded ? Color.secondary : Color.secondary.opacity(0.8))
                    .lineLimit(1)

                    Spacer(minLength: 6)

                    ZStack {
                        Circle()
                            .fill(Color.accentColor.opacity(0.12))
                            .frame(width: 24, height: 24)
                        if isRunning {
                            ProgressView()
                                .controlSize(.mini)
                        } else {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(.secondary)
                                .rotationEffect(.degrees(isExpanded ? 90 : 0))
                        }
                    }
                }
                .padding(.horizontal, isExpanded ? 12 : 2)
                .padding(.vertical, 6)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if isExpanded {
                let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
                if !trimmed.isEmpty {
                    ScrollView {
                        Text(trimmed)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .textSelection(.enabled)
                    }
                    .frame(maxHeight: 200)
                    .padding(.horizontal, 14)
                    .padding(.top, 4)
                    .padding(.bottom, 12)
                    .onTapGesture {
                        if !isRunning {
                            onOpenPreview()
                        }
                    }
                }
            }
        }
        .background(
            isExpanded ? Color.secondary.opacity(0.09) : Color.clear,
            in: shape
        )
    }
}

private struct ToolActionCardView: View {
    let label: String
    let state: ChatToolState
    let argumentsJson: String?
    let resultText: String?
    let failedReason: String?
    let isExpanded: Bool
    let onToggle: () -> Void

    private var iconName: String {
        switch state {
        case .running:
            return "wrench.and.screwdriver"
        case .succeeded:
            return "checkmark.circle"
        case .failed:
            return "exclamationmark.circle"
        }
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: isExpanded ? 16 : 20, style: .continuous)
        VStack(alignment: .leading, spacing: 0) {
            Button(action: onToggle) {
                HStack(spacing: 10) {
                    ZStack {
                        Circle()
                            .fill(Color.accentColor.opacity(0.12))
                            .frame(width: 24, height: 24)
                        Image(systemName: iconName)
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(.secondary)
                    }

                    Text(label)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.secondary)
                        .lineLimit(1)

                    Spacer(minLength: 6)

                    ZStack {
                        Circle()
                            .fill(Color.accentColor.opacity(0.12))
                            .frame(width: 24, height: 24)
                        if state == .running {
                            ProgressView()
                                .controlSize(.mini)
                        } else {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundStyle(.secondary)
                                .rotationEffect(.degrees(isExpanded ? 90 : 0))
                        }
                    }
                }
                .padding(.horizontal, isExpanded ? 12 : 2)
                .padding(.vertical, 6)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if isExpanded {
                VStack(alignment: .leading, spacing: 6) {
                    if let argumentsJson, !argumentsJson.isEmpty {
                        Text(argumentsJson)
                            .font(.caption.monospaced())
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                    }
                    if let failedReason, !failedReason.isEmpty {
                        Text(failedReason)
                            .font(.footnote)
                            .foregroundStyle(.orange)
                            .textSelection(.enabled)
                    } else if let resultText, !resultText.isEmpty {
                        Text(resultText)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 14)
                .padding(.top, 4)
                .padding(.bottom, 12)
            }
        }
        .background(
            isExpanded ? Color.secondary.opacity(0.09) : Color.clear,
            in: shape
        )
    }
}

private struct ErrorCardView: View {
    let display: ChatErrorDisplay
    let onCopy: (String) -> Void
    let onOpenPreview: (String) -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                ZStack {
                    Circle()
                        .fill(Color.orange.opacity(0.18))
                        .frame(width: 24, height: 24)
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.orange)
                }

                Text(LocalizedStringKey(display.titleKey))
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)

                Spacer(minLength: 6)

                if let detail = display.rawDetail, !detail.isEmpty {
                    Button {
                        onCopy(detail)
                    } label: {
                        Image(systemName: "doc.on.doc")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .frame(width: 26, height: 26)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("common.copy"))
                }
            }

            if let bodyKey = display.bodyKey {
                Text(LocalizedStringKey(bodyKey))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }

            if let detail = display.rawDetail, !detail.isEmpty {
                Text(detail)
                    .font(display.isMonospace ? .caption.monospaced() : .footnote)
                    .foregroundStyle(.secondary)
                    .lineLimit(6)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .textSelection(.enabled)
                    .onTapGesture {
                        onOpenPreview(detail)
                    }
            }
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.orange.opacity(0.11), in: shape)
    }
}

private struct RetryingCardView: View {
    let attempt: Int
    let maxAttempts: Int
    let reason: String

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 10) {
                ZStack {
                    Circle()
                        .fill(Color.orange.opacity(0.18))
                        .frame(width: 24, height: 24)
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.orange)
                }

                Text("chat.retrying.title")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.primary)

                Spacer(minLength: 6)

                ProgressView()
                    .controlSize(.mini)
            }

            let countText = String(localized: "chat.retrying.attempt \(attempt) \(maxAttempts)")
            let trimmedReason = reason.trimmingCharacters(in: .whitespacesAndNewlines)
            Text(trimmedReason.isEmpty ? countText : "\(countText): \(trimmedReason)")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.orange.opacity(0.11), in: shape)
    }
}

private struct CompactedDividerView: View {
    let isCompacting: Bool

    var body: some View {
        HStack(spacing: 10) {
            Rectangle()
                .fill(Color.secondary.opacity(0.25))
                .frame(height: 0.5)

            HStack(spacing: 6) {
                if isCompacting {
                    ProgressView()
                        .controlSize(.mini)
                }
                Text(isCompacting ? "chat.compacting" : "chat.compacted")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            .fixedSize()

            Rectangle()
                .fill(Color.secondary.opacity(0.25))
                .frame(height: 0.5)
        }
        .padding(.vertical, 8)
    }
}

private struct TurnActionRowView: View {
    let source: ChatActionSource
    let branch: ChatTurnBranch?
    let onCopy: () -> Void
    let onRegenerate: () -> Void
    let onFork: () -> Void
    let onRewind: () -> Void
    let onSwitchBranch: (Int) -> Void

    var body: some View {
        HStack(spacing: 2) {
            actionIconButton(systemName: "doc.on.doc", labelKey: "common.copy", action: onCopy)
            actionIconButton(systemName: "arrow.clockwise", labelKey: "chat.action.regenerate", action: onRegenerate)

            if source == .agent {
                actionIconButton(systemName: "arrow.triangle.branch", labelKey: "chat.action.fork", action: onFork)

                if let branch, branch.total > 1 {
                    HStack(spacing: 2) {
                        Button {
                            onSwitchBranch(-1)
                        } label: {
                            Image(systemName: "chevron.left")
                                .font(.system(size: 12, weight: .semibold))
                                .frame(width: 26, height: 26)
                        }
                        .buttonStyle(.plain)
                        .disabled(branch.current <= 1)
                        .foregroundStyle(branch.current > 1 ? Color.secondary : Color.secondary.opacity(0.35))

                        Text("\(branch.current)/\(branch.total)")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 2)

                        Button {
                            onSwitchBranch(1)
                        } label: {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 12, weight: .semibold))
                                .frame(width: 26, height: 26)
                        }
                        .buttonStyle(.plain)
                        .disabled(branch.current >= branch.total)
                        .foregroundStyle(branch.current < branch.total ? Color.secondary : Color.secondary.opacity(0.35))
                    }
                    .padding(.leading, 2)
                }
            } else {
                actionIconButton(systemName: "arrow.uturn.backward", labelKey: "chat.action.rewind", action: onRewind)
            }
        }
        .frame(maxWidth: .infinity, alignment: source == .agent ? .leading : .trailing)
    }

    private func actionIconButton(
        systemName: String,
        labelKey: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(.secondary)
                .frame(width: 28, height: 28)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(LocalizedStringKey(labelKey)))
    }
}

private struct PendingSteeringBubbleView: View {
    let steering: ChatPendingSteering
    let onCopy: () -> Void
    let onUndo: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        VStack(alignment: .trailing, spacing: 6) {
            if !steering.text.isEmpty {
                UserMessageBubbleView(
                    text: steering.text,
                    position: .single,
                    onTap: {},
                    onViewFullText: {}
                )
                .opacity(0.45)
            }

            HStack(spacing: 2) {
                Button(action: onCopy) {
                    Image(systemName: "doc.on.doc")
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("common.copy"))

                Button(action: onUndo) {
                    Image(systemName: "arrow.uturn.backward")
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("chat.action.undo_steering"))

                Button(action: onDismiss) {
                    Image(systemName: "xmark")
                        .font(.system(size: 13, weight: .medium))
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("chat.action.cancel_steering"))
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
}
