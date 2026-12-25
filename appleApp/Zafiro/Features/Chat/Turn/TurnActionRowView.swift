import SwiftUI

struct TurnActionRowView: View {
    let source: ChatActionSource
    let branch: ChatTurnBranch?
    let isGenerating: Bool
    let onCopy: () -> Void
    let onRegenerate: () -> Void
    let onFork: () -> Void
    let onRewind: () -> Void
    let onSwitchBranch: (Int) -> Void

    var body: some View {
        HStack(spacing: 2) {
            CopyFeedbackButton(onCopy: onCopy)

            if source == .agent {
                actionIconButton(
                    systemName: "arrow.clockwise",
                    labelKey: "chat.action.regenerate",
                    isDisabled: isGenerating,
                    action: onRegenerate
                )

                actionIconButton(
                    systemName: "arrow.triangle.branch",
                    labelKey: "chat.action.fork",
                    isDisabled: isGenerating,
                    action: onFork
                )

                if let branch, branch.total > 1 {
                    branchPager(branch: branch)
                }
            } else {
                actionIconButton(
                    systemName: "arrow.clockwise",
                    labelKey: "chat.action.regenerate",
                    isDisabled: isGenerating,
                    action: onRegenerate
                )

                actionIconButton(
                    systemName: "arrow.uturn.backward",
                    labelKey: "chat.action.rewind",
                    isDisabled: isGenerating,
                    action: onRewind
                )
            }
        }
        .frame(maxWidth: .infinity, alignment: source == .agent ? .leading : .trailing)
    }

    private func branchPager(branch: ChatTurnBranch) -> some View {
        let canGoPrevious = !isGenerating && branch.current > 1
        let canGoNext = !isGenerating && branch.current < branch.total

        return HStack(spacing: 2) {
            Button {
                onSwitchBranch(-1)
            } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 12, weight: .semibold))
                    .frame(width: 26, height: 26)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canGoPrevious)
            .foregroundStyle(canGoPrevious ? Color.secondary : Color.secondary.opacity(0.32))
            .accessibilityLabel(Text("chat.branch.previous"))

            Text("\(branch.current)/\(branch.total)")
                .font(.caption2.monospacedDigit())
                .foregroundStyle(.secondary)
                .padding(.horizontal, 3)

            Button {
                onSwitchBranch(1)
            } label: {
                Image(systemName: "chevron.right")
                    .font(.system(size: 12, weight: .semibold))
                    .frame(width: 26, height: 26)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canGoNext)
            .foregroundStyle(canGoNext ? Color.secondary : Color.secondary.opacity(0.32))
            .accessibilityLabel(Text("chat.branch.next"))
        }
        .padding(.leading, 2)
    }

    private func actionIconButton(
        systemName: String,
        labelKey: String,
        isDisabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 13, weight: .medium))
                .foregroundStyle(isDisabled ? Color.secondary.opacity(0.32) : Color.secondary)
                .frame(width: 28, height: 28)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(isDisabled)
        .accessibilityLabel(Text(LocalizedStringKey(labelKey)))
    }
}

struct PendingSteeringActionRowView: View {
    let onCopy: () -> Void
    let onUndo: () -> Void
    let onDismiss: () -> Void

    var body: some View {
        HStack(spacing: 2) {
            CopyFeedbackButton(onCopy: onCopy)

            Button(action: onUndo) {
                Image(systemName: "arrow.uturn.backward")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(.secondary)
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("chat.action.undo_steering"))

            Button(action: onDismiss) {
                Image(systemName: "xmark")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(.secondary)
                    .frame(width: 28, height: 28)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("chat.action.cancel_steering"))
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
}

struct CompactedDividerView: View {
    let isCompacting: Bool

    @State private var dotCount: Int = 1

    var body: some View {
        HStack(spacing: 12) {
            Rectangle()
                .fill(Color.secondary.opacity(0.28))
                .frame(height: 0.75)

            Text(labelText)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.secondary)
                .fixedSize()

            Rectangle()
                .fill(Color.secondary.opacity(0.28))
                .frame(height: 0.75)
        }
        .padding(.vertical, 6)
        .task(id: isCompacting) {
            guard isCompacting else { return }
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(400))
                guard !Task.isCancelled else { return }
                dotCount = (dotCount % 3) + 1
            }
        }
    }

    private var labelText: String {
        if isCompacting {
            let base = String(localized: "chat.compacting")
                .trimmingCharacters(in: CharacterSet(charactersIn: ".…"))
            return base + String(repeating: ".", count: dotCount)
        }
        return String(localized: "chat.compacted")
    }
}
