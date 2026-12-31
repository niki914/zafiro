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
            HStack(alignment: .center, spacing: TurnLayoutDimensions.copyBtnGap) {
                Text(command)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .environment(\.layoutDirection, .leftToRight)

                CopyFeedbackButton(
                    size: TurnLayoutDimensions.copyBtnSize,
                    iconSize: 11,
                    tint: .secondary
                ) {
                    onCopyText(copyText)
                }
            }
            .padding(.top, TurnLayoutDimensions.commandRowPadOuter)
            .padding(.bottom, TurnLayoutDimensions.commandRowPadInner)
            .padding(.leading, TurnLayoutDimensions.commandPanelPadX)
            .padding(.trailing, TurnLayoutDimensions.copyBtnGap)
            .background(surface, in: topShape)
            .contentShape(topShape)
            .onTapGesture {
                if !isRunning && !copyText.isEmpty {
                    onOpenPreview(copyText)
                }
            }

            HStack(alignment: .center, spacing: TurnLayoutDimensions.copyBtnGap) {
                if displayOutput.isEmpty {
                    Text(verbatim: " ")
                        .font(.subheadline)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityHidden(true)
                } else {
                    Text(displayOutput)
                        .font(.subheadline)
                        .foregroundStyle(
                            isError
                                ? Color.red
                                : (!hasOutput && isRunning ? Color.secondary.opacity(0.5) : Color.secondary)
                        )
                        .lineLimit(6)
                        .truncationMode(.tail)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .textSelection(.enabled)
                }

                if hasOutput {
                    CopyFeedbackButton(
                        size: TurnLayoutDimensions.copyBtnSize,
                        iconSize: 11,
                        tint: .secondary
                    ) {
                        onCopyText(output)
                    }
                }
            }
            .padding(.top, TurnLayoutDimensions.commandRowPadInner)
            .padding(.bottom, TurnLayoutDimensions.commandRowPadOuter)
            .padding(.leading, TurnLayoutDimensions.commandPanelPadX)
            .padding(.trailing, TurnLayoutDimensions.copyBtnGap)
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

            ZStack(alignment: .topTrailing) {
                Text(displayText)
                    .font(hasCopyableReason ? .caption.monospaced() : .footnote)
                    .foregroundStyle(isFailed ? Color.red : Color.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.trailing, hasCopyableReason ? TurnLayoutDimensions.outputBtnInset : 0)
                    .textSelection(.enabled)

                if hasCopyableReason, let trimmedReason {
                    CopyFeedbackButton(
                        size: TurnLayoutDimensions.copyBtnSize,
                        iconSize: 11,
                        tint: .secondary
                    ) {
                        onCopyText(trimmedReason)
                    }
                    .padding(.top, TurnLayoutDimensions.copyBtnGap)
                    .padding(.trailing, TurnLayoutDimensions.copyBtnGap)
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
        let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
        let hasCopy = showCopyButton && !text.isEmpty
        ZStack(alignment: .topTrailing) {
            ScrollableResultTextView(
                text: text,
                font: .caption.monospaced(),
                color: isError ? .red : .secondary,
                autoScrollToEnd: false
            )
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.leading, TurnLayoutDimensions.commandPanelPadX)
            .padding(.trailing, hasCopy ? TurnLayoutDimensions.outputBtnInset : TurnLayoutDimensions.commandPanelPadX)
            .padding(.vertical, TurnLayoutDimensions.outputPadY)

            if hasCopy {
                CopyFeedbackButton(
                    size: TurnLayoutDimensions.copyBtnSize,
                    iconSize: 11,
                    tint: .secondary
                ) {
                    onCopyText(text)
                }
                .padding(.top, TurnLayoutDimensions.copyBtnGap)
                .padding(.trailing, TurnLayoutDimensions.copyBtnGap)
            }
        }
        .background(Color.secondary.opacity(0.11), in: shape)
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
        ScrollableResultTextView(
            text: trimmedReason.isEmpty ? countText : "\(countText): \(trimmedReason)",
            font: .footnote,
            color: .secondary,
            autoScrollToEnd: false
        )
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct ImagePreviewBodyView: View {
    let paths: [String]
    let onSelectImage: (ChatImageAttachment) -> Void

    private let thumbnailSize: CGFloat = 96
    private let cornerRadius: CGFloat = 18
    private let spacing: CGFloat = 12

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        HStack(spacing: spacing) {
            ForEach(Array(paths.enumerated()), id: \.offset) { index, path in
                let attachment = ChatImageAttachment(id: "tool_img:\(index):\(path)", path: path)
                Button {
                    onSelectImage(attachment)
                } label: {
                    AttachmentAsyncImage(
                        pathOrUri: path,
                        maxPixelSize: 360,
                        contentMode: .fill
                    )
                    .frame(width: thumbnailSize, height: thumbnailSize)
                    .clipShape(shape)
                    .overlay(
                        shape.strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.75)
                    )
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("chat.attach.view_image"))
            }
        }
        .frame(maxWidth: .infinity, alignment: .center)
    }
}
