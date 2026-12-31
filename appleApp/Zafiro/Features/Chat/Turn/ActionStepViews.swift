import SwiftUI

struct WrappedStepsContainerView: View {
    let wrapKey: String
    let steps: [ChatActionModel]
    let isExpanded: Bool
    let onToggleAction: (String, Bool) -> Void
    let onCopyText: (String) -> Void
    let onOpenPreview: (String, String) -> Void
    let onSelectImage: (ChatImageAttachment) -> Void

    private var headerTitle: String {
        if isExpanded {
            return String(localized: "chat.steps.collapse \(steps.count)")
        }
        return String(localized: "chat.steps.wrapped \(steps.count)")
    }

    var body: some View {
        if !steps.isEmpty {
            let outerAction = ChatActionModel(
                key: wrapKey,
                icon: .system("square.stack.3d.up"),
                title: headerTitle,
                titleKey: nil,
                subtitlePreview: nil,
                isRunning: false,
                isFailed: false,
                isExpanded: isExpanded,
                isUserToggled: false,
                isThinking: false,
                nonCollapsible: false,
                containerTone: .standard,
                body: .simple(isFailed: false, isRunning: false, reason: nil)
            )

            StandaloneActionCardView(
                action: outerAction,
                contentInsets: EdgeInsets(
                    top: 6,
                    leading: TurnLayoutDimensions.blockHeaderInsetExpanded,
                    bottom: 6,
                    trailing: TurnLayoutDimensions.blockHeaderInsetExpanded
                ),
                onToggle: {
                    onToggleAction(wrapKey, !isExpanded)
                },
                onCopyText: onCopyText
            ) {
                VStack(alignment: .leading, spacing: 2) {
                    ForEach(steps) { step in
                        EmbeddedActionStepView(
                            action: step,
                            onToggle: {
                                onToggleAction(step.key, !step.isExpanded)
                            },
                            onCopyText: onCopyText,
                            onOpenPreview: onOpenPreview,
                            onSelectImage: onSelectImage
                        )
                    }
                }
            }
        }
    }
}

struct EmbeddedActionStepView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let action: ChatActionModel
    let onToggle: () -> Void
    let onCopyText: (String) -> Void
    let onOpenPreview: (String, String) -> Void
    let onSelectImage: (ChatImageAttachment) -> Void

    private var horizontalBodyInset: CGFloat {
        if case .command = action.body {
            return 0
        }
        return TurnLayoutDimensions.blockIconDot / 2
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if !action.nonCollapsible {
                Button(action: onToggle) {
                    ActionHeaderView(action: action, onCopyText: onCopyText)
                        .padding(.vertical, 7)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            } else {
                ActionHeaderView(action: action, onCopyText: onCopyText)
                    .padding(.vertical, 7)
            }

            VerticalRevealContainer(
                isExpanded: action.isExpanded,
                reduceMotion: reduceMotion
            ) {
                ActionBodyView(
                    bodyModel: action.body,
                    titleKeyForPreview: action.titleKey ?? "chat.preview.user_message",
                    onCopyText: onCopyText,
                    onOpenPreview: onOpenPreview,
                    onSelectImage: onSelectImage
                )
                .padding(.horizontal, horizontalBodyInset)
                .padding(.top, 4)
                .padding(.bottom, 6)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct ActionBodyView: View {
    let bodyModel: ChatActionBody
    let titleKeyForPreview: String
    let onCopyText: (String) -> Void
    let onOpenPreview: (String, String) -> Void
    let onSelectImage: (ChatImageAttachment) -> Void

    var body: some View {
        switch bodyModel {
        case .thinking(let text, let isComplete, let autoScrollToEnd):
            ThinkingBodyView(
                text: text,
                isComplete: isComplete,
                autoScrollToEnd: autoScrollToEnd,
                onOpenPreview: {
                    onOpenPreview("chat.thinking.title", text)
                }
            )

        case .command(let command, let copyText, let output, let isError, let isRunning):
            CommandBodyView(
                command: command,
                copyText: copyText,
                output: output,
                isError: isError,
                isRunning: isRunning,
                onCopyText: onCopyText,
                onOpenPreview: { content in
                    onOpenPreview("chat.preview.user_message", content)
                }
            )

        case .skillContent(let text):
            if !text.isEmpty {
                let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
                ScrollableResultTextView(
                    text: text,
                    font: .caption.monospaced(),
                    color: .secondary,
                    autoScrollToEnd: false
                )
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.secondary.opacity(0.11), in: shape)
                .contentShape(shape)
                .onTapGesture {
                    onOpenPreview("chat.preview.user_message", text)
                }
            }

        case .imagePreview(let paths):
            ImagePreviewBodyView(
                paths: paths,
                onSelectImage: onSelectImage
            )

        case .simple(let isFailed, let isRunning, let reason):
            SimpleStatusBodyView(
                isFailed: isFailed,
                isRunning: isRunning,
                reason: reason,
                onCopyText: onCopyText,
                onOpenPreview: { content in
                    onOpenPreview("chat.preview.user_message", content)
                }
            )

        case .detailed(let text, let isError, let showCopyButton):
            DetailedResultBodyView(
                text: text,
                isError: isError,
                showCopyButton: showCopyButton,
                onCopyText: onCopyText,
                onOpenPreview: {
                    onOpenPreview("chat.preview.user_message", text)
                }
            )

        case .errorDetail(let bodyKey, let rawDetail, let isMonospace, _):
            ErrorDetailBodyView(
                bodyKey: bodyKey,
                rawDetail: rawDetail,
                isMonospace: isMonospace,
                onOpenPreview: { detail in
                    onOpenPreview(titleKeyForPreview, detail)
                }
            )

        case .retrying(let attempt, let maxAttempts, let reason):
            RetryingBodyView(
                attempt: attempt,
                maxAttempts: maxAttempts,
                reason: reason
            )
        }
    }
}

private struct ThinkingBodyView: View {
    let text: String
    let isComplete: Bool
    let autoScrollToEnd: Bool
    let onOpenPreview: () -> Void

    var body: some View {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty {
            ScrollableResultTextView(
                text: trimmed,
                font: .footnote,
                color: .secondary,
                autoScrollToEnd: autoScrollToEnd
            )
            .contentShape(Rectangle())
            .onTapGesture {
                if isComplete {
                    onOpenPreview()
                }
            }
        }
    }
}

private struct ClampedResultTextLayout: Layout {
    struct Cache {
        var width: CGFloat?
        var hasValidWidth: Bool = false
        var naturalWidth: CGFloat = 0
        var naturalHeight: CGFloat = 0
    }

    let maxHeight: CGFloat

    func makeCache(subviews: Subviews) -> Cache {
        Cache()
    }

    func updateCache(_ cache: inout Cache, subviews: Subviews) {
        cache = Cache()
    }

    private func measureProbe(
        _ probe: LayoutSubview,
        proposedWidth: CGFloat?,
        cache: inout Cache
    ) -> CGSize {
        if cache.hasValidWidth && cache.width == proposedWidth {
            return CGSize(width: cache.naturalWidth, height: cache.naturalHeight)
        }
        let natural = probe.sizeThatFits(
            ProposedViewSize(width: proposedWidth, height: nil)
        )
        cache.width = proposedWidth
        cache.hasValidWidth = true
        cache.naturalWidth = natural.width
        cache.naturalHeight = natural.height
        return natural
    }

    func sizeThatFits(
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout Cache
    ) -> CGSize {
        guard let probe = subviews.first else {
            return .zero
        }
        let natural = measureProbe(probe, proposedWidth: proposal.width, cache: &cache)
        return CGSize(
            width: proposal.width ?? natural.width,
            height: min(ceil(natural.height), maxHeight)
        )
    }

    func placeSubviews(
        in bounds: CGRect,
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout Cache
    ) {
        guard let probe = subviews.first else { return }
        let natural = measureProbe(probe, proposedWidth: bounds.width, cache: &cache)
        probe.place(
            at: CGPoint(x: bounds.minX, y: bounds.minY),
            anchor: .topLeading,
            proposal: ProposedViewSize(width: bounds.width, height: ceil(natural.height))
        )
        guard subviews.count > 1 else { return }
        subviews[1].place(
            at: CGPoint(x: bounds.minX, y: bounds.minY),
            anchor: .topLeading,
            proposal: ProposedViewSize(width: bounds.width, height: bounds.height)
        )
    }
}

struct ScrollableResultTextView: View {
    let text: String
    let font: Font
    let color: Color
    let autoScrollToEnd: Bool

    @State private var scrollPosition: ScrollPosition
    @State private var shouldFollowEnd: Bool = true
    @State private var isAtEnd: Bool = true
    @State private var hasPendingUserDecision: Bool = false
    @State private var scrollPhase: ScrollPhase = .idle
    @State private var measuredTextHeight: CGFloat = 0
    @State private var isOverflowing: Bool = false

    init(
        text: String,
        font: Font,
        color: Color,
        autoScrollToEnd: Bool
    ) {
        self.text = text
        self.font = font
        self.color = color
        self.autoScrollToEnd = autoScrollToEnd
        _scrollPosition = State(initialValue: ScrollPosition(edge: autoScrollToEnd ? .bottom : .top))
    }

    var body: some View {
        ClampedResultTextLayout(maxHeight: TurnLayoutDimensions.resultScrollMaxHeight) {
            Text(text)
                .font(font)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
                .hidden()
                .allowsHitTesting(false)
                .accessibilityHidden(true)
                .onGeometryChange(for: CGFloat.self) { proxy in
                    proxy.size.height
                } action: { _, newHeight in
                    let overflow = newHeight > TurnLayoutDimensions.resultScrollMaxHeight
                    if isOverflowing != overflow {
                        isOverflowing = overflow
                    }
                }

            ScrollView(.vertical, showsIndicators: isOverflowing) {
                Text(text)
                    .font(font)
                    .foregroundStyle(color)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .textSelection(.enabled)
                    .background(alignment: .topLeading) {
                        #if os(iOS)
                        ScrollToTopDisablerView()
                            .frame(width: 0, height: 0)
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                        #endif
                    }
                    .onGeometryChange(for: CGFloat.self) { proxy in
                        round(proxy.size.height)
                    } action: { _, newHeight in
                        measuredTextHeight = newHeight
                    }
            }
            .scrollDisabled(!isOverflowing)
            .scrollBounceBehavior(.basedOnSize)
            .scrollPosition($scrollPosition)
            .onScrollPhaseChange { _, newPhase in
                scrollPhase = newPhase
                if newPhase == .interacting {
                    shouldFollowEnd = false
                    hasPendingUserDecision = true
                } else if newPhase == .idle && hasPendingUserDecision {
                    shouldFollowEnd = isAtEnd
                    hasPendingUserDecision = false
                }
            }
            .onScrollGeometryChange(for: Bool.self) { geometry in
                let maxOffsetY = max(
                    -geometry.contentInsets.top,
                    geometry.contentSize.height + geometry.contentInsets.bottom - geometry.containerSize.height
                )
                return (maxOffsetY - geometry.contentOffset.y) <= 12
            } action: { _, nearEnd in
                isAtEnd = nearEnd
            }
            .onChange(of: measuredTextHeight) { _, _ in
                if autoScrollToEnd && shouldFollowEnd && scrollPhase == .idle {
                    Task { @MainActor in
                        await Task.yield()
                        guard autoScrollToEnd && shouldFollowEnd && scrollPhase == .idle else { return }
                        scrollPosition.scrollTo(edge: .bottom)
                    }
                }
            }
            .task {
                guard autoScrollToEnd && shouldFollowEnd else { return }
                await Task.yield()
                guard !Task.isCancelled, autoScrollToEnd && shouldFollowEnd && scrollPhase == .idle else { return }
                scrollPosition.scrollTo(edge: .bottom)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
