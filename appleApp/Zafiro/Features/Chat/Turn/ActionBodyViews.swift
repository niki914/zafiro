import SwiftUI

struct CopyFeedbackButton: View {
    let size: CGFloat
    let hitTargetSize: CGFloat
    let iconSize: CGFloat
    let tint: Color
    let onCopy: () -> Void

    @State private var feedbackTrigger: Int = 0

    init(
        size: CGFloat = 28,
        hitTargetSize: CGFloat? = nil,
        iconSize: CGFloat = 13,
        tint: Color = .secondary,
        onCopy: @escaping () -> Void
    ) {
        self.size = size
        self.hitTargetSize = hitTargetSize ?? size
        self.iconSize = iconSize
        self.tint = tint
        self.onCopy = onCopy
    }

    var body: some View {
        let effectiveHitSize = max(size, hitTargetSize)
        Button {
            onCopy()
            feedbackTrigger += 1
        } label: {
            Image(systemName: "doc.on.doc")
                .font(.system(size: iconSize, weight: .medium))
                .foregroundStyle(tint)
                .frame(width: effectiveHitSize, height: effectiveHitSize)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .frame(width: size, height: size)
        .accessibilityLabel(Text("common.copy"))
        .sensoryFeedback(.success, trigger: feedbackTrigger)
    }
}

struct CommandBodyView: View {
    let command: String
    let copyText: String
    let output: String
    let isError: Bool
    let isRunning: Bool
    let onCopyText: (String) -> Void
    let onOpenPreview: (String) -> Void

    private var topShape: UnevenRoundedRectangle {
        UnevenRoundedRectangle(
            cornerRadii: RectangleCornerRadii(
                topLeading: 16,
                bottomLeading: 2,
                bottomTrailing: 2,
                topTrailing: 16
            ),
            style: .continuous
        )
    }

    private var bottomShape: UnevenRoundedRectangle {
        UnevenRoundedRectangle(
            cornerRadii: RectangleCornerRadii(
                topLeading: 2,
                bottomLeading: 16,
                bottomTrailing: 16,
                topTrailing: 2
            ),
            style: .continuous
        )
    }

    var body: some View {
        let surface = Color.secondary.opacity(0.11)
        let hasOutput = !output.isEmpty
        let runningPlaceholder = String(localized: "chat.tool.status.running") + "…"
        let displayOutput = hasOutput ? output : (isRunning ? runningPlaceholder : "")

        VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
                Text(command)
                    .font(.caption.monospaced())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .environment(\.layoutDirection, .leftToRight)

                CopyFeedbackButton(size: 24, iconSize: 11, tint: .secondary) {
                    onCopyText(copyText)
                }
            }
            .padding(.top, TurnLayoutDimensions.commandRowPadOuter)
            .padding(.bottom, TurnLayoutDimensions.commandRowPadInner)
            .padding(.leading, TurnLayoutDimensions.commandPanelPadX)
            .padding(.trailing, 6)
            .background(surface, in: topShape)
            .contentShape(topShape)
            .onTapGesture {
                if !isRunning && !copyText.isEmpty {
                    onOpenPreview(copyText)
                }
            }

            if !displayOutput.isEmpty {
                HStack(alignment: .top, spacing: 6) {
                    Text(displayOutput)
                        .font(.caption.monospaced())
                        .foregroundStyle(
                            isError
                                ? Color.red
                                : (!hasOutput && isRunning ? Color.secondary.opacity(0.55) : Color.secondary)
                        )
                        .lineLimit(6)
                        .truncationMode(.tail)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .textSelection(.enabled)

                    if hasOutput {
                        CopyFeedbackButton(size: 24, iconSize: 11, tint: .secondary) {
                            onCopyText(output)
                        }
                    }
                }
                .padding(.top, TurnLayoutDimensions.commandRowPadInner)
                .padding(.bottom, TurnLayoutDimensions.commandRowPadOuter)
                .padding(.leading, TurnLayoutDimensions.commandPanelPadX)
                .padding(.trailing, 6)
                .background(surface, in: bottomShape)
                .contentShape(bottomShape)
                .onTapGesture {
                    if !isRunning && hasOutput {
                        onOpenPreview(output)
                    }
                }
            }
        }
    }
}

struct SimpleStatusBodyView: View {
    let isFailed: Bool
    let isRunning: Bool
    let reason: String?
    let onCopyText: (String) -> Void
    let onOpenPreview: (String) -> Void

    var body: some View {
        if isRunning {
            Text("chat.tool.status.running")
                .font(.footnote)
                .foregroundStyle(.secondary)
        } else {
            let trimmedReason = reason?.trimmingCharacters(in: .whitespacesAndNewlines)
            let hasCopyableReason = isFailed && !(trimmedReason?.isEmpty ?? true)
            let displayText: String = {
                if hasCopyableReason, let trimmedReason {
                    let prefix = String(localized: "chat.tool.status.failed")
                    return trimmedReason.contains("\n") ? "\(prefix):\n\(trimmedReason)" : "\(prefix): \(trimmedReason)"
                }
                return String(localized: isFailed ? "chat.tool.status.failed" : "chat.tool.status.success")
            }()

            HStack(alignment: .top, spacing: 6) {
                Text(displayText)
                    .font(hasCopyableReason ? .caption.monospaced() : .footnote)
                    .foregroundStyle(isFailed ? Color.red : Color.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .textSelection(.enabled)

                if hasCopyableReason, let trimmedReason {
                    CopyFeedbackButton(size: 24, iconSize: 11, tint: .secondary) {
                        onCopyText(trimmedReason)
                    }
                }
            }
            .contentShape(Rectangle())
            .onTapGesture {
                if hasCopyableReason, let trimmedReason {
                    onOpenPreview(trimmedReason)
                }
            }
        }
    }
}

struct DetailedResultBodyView: View {
    let text: String
    let isError: Bool
    let showCopyButton: Bool
    let onCopyText: (String) -> Void
    let onOpenPreview: () -> Void

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 14, style: .continuous)
        HStack(alignment: .top, spacing: 6) {
            ScrollableResultTextView(
                text: text,
                font: .caption.monospaced(),
                color: isError ? .red : .secondary,
                autoScrollToEnd: false
            )

            if showCopyButton && !text.isEmpty {
                CopyFeedbackButton(size: 24, iconSize: 11, tint: .secondary) {
                    onCopyText(text)
                }
            }
        }
        .padding(.horizontal, TurnLayoutDimensions.commandPanelPadX)
        .padding(.vertical, TurnLayoutDimensions.outputPadY)
        .background(Color.secondary.opacity(0.1), in: shape)
        .contentShape(shape)
        .onTapGesture {
            if !text.isEmpty {
                onOpenPreview()
            }
        }
    }
}

struct ErrorDetailBodyView: View {
    let bodyKey: String?
    let rawDetail: String?
    let isMonospace: Bool
    let onOpenPreview: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            if let bodyKey {
                Text(LocalizedStringKey(bodyKey))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            if let rawDetail, !rawDetail.isEmpty {
                ScrollableResultTextView(
                    text: rawDetail,
                    font: isMonospace ? .caption.monospaced() : .footnote,
                    color: .secondary,
                    autoScrollToEnd: false
                )
                .contentShape(Rectangle())
                .onTapGesture {
                    onOpenPreview(rawDetail)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct RetryingBodyView: View {
    let attempt: Int
    let maxAttempts: Int
    let reason: String

    var body: some View {
        let countText = String(localized: "chat.retrying.attempt \(attempt) \(maxAttempts)")
        let trimmedReason = reason.trimmingCharacters(in: .whitespacesAndNewlines)
        Text(trimmedReason.isEmpty ? countText : "\(countText): \(trimmedReason)")
            .font(.footnote)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .textSelection(.enabled)
    }
}
