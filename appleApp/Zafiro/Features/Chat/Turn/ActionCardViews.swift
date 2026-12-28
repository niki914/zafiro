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

private enum ActionRevealMotion {
    static let spring = Animation.spring(duration: 0.28, bounce: 0.05)
    static let press = Animation.snappy(duration: 0.22)
}

private struct VerticalRevealLayout: Layout, Animatable {
    struct Cache {
        var width: CGFloat?
        var hasValidWidth: Bool = false
        var naturalWidth: CGFloat = 0
        var naturalHeight: CGFloat = 0
    }

    var progress: CGFloat

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func makeCache(subviews: Subviews) -> Cache {
        Cache()
    }

    func updateCache(_ cache: inout Cache, subviews: Subviews) {
        cache = Cache()
    }

    private func measure(
        subview: LayoutSubview,
        proposedWidth: CGFloat?,
        cache: inout Cache
    ) -> CGSize {
        if cache.hasValidWidth && cache.width == proposedWidth {
            return CGSize(width: cache.naturalWidth, height: cache.naturalHeight)
        }
        let natural = subview.sizeThatFits(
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
        guard let subview = subviews.first else {
            return .zero
        }
        let clamped = max(0, progress)
        let natural = measure(subview: subview, proposedWidth: proposal.width, cache: &cache)
        return CGSize(
            width: proposal.width ?? natural.width,
            height: max(0, natural.height * clamped)
        )
    }

    func placeSubviews(
        in bounds: CGRect,
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout Cache
    ) {
        guard let subview = subviews.first else { return }
        let natural = measure(subview: subview, proposedWidth: bounds.width, cache: &cache)
        subview.place(
            at: CGPoint(x: bounds.minX, y: bounds.minY),
            anchor: .topLeading,
            proposal: ProposedViewSize(width: bounds.width, height: natural.height)
        )
    }
}

private struct VerticalRevealContainer<Content: View>: View {
    let isExpanded: Bool
    let reduceMotion: Bool
    @ViewBuilder let content: () -> Content

    @State private var isMounted: Bool
    @State private var revealProgress: CGFloat
    @State private var transitionToken: Int = 0
    @State private var pendingExpandTask: Task<Void, Never>? = nil

    init(
        isExpanded: Bool,
        reduceMotion: Bool,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.isExpanded = isExpanded
        self.reduceMotion = reduceMotion
        self.content = content
        _isMounted = State(initialValue: isExpanded)
        _revealProgress = State(initialValue: isExpanded ? 1 : 0)
    }

    private func cancelPendingExpand() {
        pendingExpandTask?.cancel()
        pendingExpandTask = nil
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if isMounted {
                VerticalRevealLayout(progress: revealProgress) {
                    content()
                        .opacity(min(1, max(0, Double(revealProgress))))
                }
                .clipped()
                .allowsHitTesting(isExpanded)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onChange(of: isExpanded) { _, expanded in
            cancelPendingExpand()
            transitionToken += 1
            let token = transitionToken

            if reduceMotion {
                var transaction = Transaction()
                transaction.disablesAnimations = true
                withTransaction(transaction) {
                    isMounted = expanded
                    revealProgress = expanded ? 1 : 0
                }
                return
            }

            if expanded {
                if !isMounted {
                    var transaction = Transaction()
                    transaction.disablesAnimations = true
                    withTransaction(transaction) {
                        isMounted = true
                        revealProgress = 0
                    }
                    pendingExpandTask = Task { @MainActor in
                        // WHY: Wait past Frame 0 (~2 frames at 60Hz) so SwiftUI commits the height-0 mount before starting the spring.
                        try? await Task.sleep(for: .milliseconds(34))
                        guard !Task.isCancelled, token == transitionToken, isMounted else { return }
                        pendingExpandTask = nil
                        withAnimation(ActionRevealMotion.spring) {
                            revealProgress = 1
                        }
                    }
                } else {
                    withAnimation(ActionRevealMotion.spring) {
                        revealProgress = 1
                    }
                }
            } else {
                guard isMounted else {
                    revealProgress = 0
                    return
                }
                if revealProgress == 0 {
                    var transaction = Transaction()
                    transaction.disablesAnimations = true
                    withTransaction(transaction) {
                        isMounted = false
                    }
                    return
                }
                withAnimation(ActionRevealMotion.spring, completionCriteria: .removed) {
                    revealProgress = 0
                } completion: {
                    if token == transitionToken {
                        var transaction = Transaction()
                        transaction.disablesAnimations = true
                        withTransaction(transaction) {
                            isMounted = false
                        }
                    }
                }
            }
        }
        .onDisappear {
            cancelPendingExpand()
            transitionToken += 1
        }
    }
}

struct ActionHeaderView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let action: ChatActionModel
    let onCopyText: (String) -> Void

    private var titleColor: Color {
        action.isExpanded ? Color.secondary : Color.secondary.opacity(0.72)
    }

    private var iconDotFill: Color {
        Color.accentColor.opacity(0.12)
    }

    private var iconTint: Color {
        titleColor
    }

    private var copyableErrorText: String? {
        if case .errorDetail(_, let rawDetail, _, let showCopyButton) = action.body,
           showCopyButton,
           let rawDetail,
           !rawDetail.isEmpty {
            return rawDetail
        }
        return nil
    }

    private var resolvedTitle: String {
        let base: String
        if let titleKey = action.titleKey {
            base = String(localized: String.LocalizationValue(stringLiteral: titleKey))
        } else {
            base = action.title ?? ""
        }
        if let preview = action.subtitlePreview, !preview.isEmpty {
            return "\(base) · \(preview)"
        }
        return base
    }

    var body: some View {
        HStack(spacing: TurnLayoutDimensions.blockRowGap) {
            ZStack {
                Circle()
                    .fill(iconDotFill)
                    .frame(
                        width: TurnLayoutDimensions.blockIconDot,
                        height: TurnLayoutDimensions.blockIconDot
                    )
                actionIconView
            }

            Text(resolvedTitle)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(titleColor)
                .animation(reduceMotion ? nil : ActionRevealMotion.spring, value: action.isExpanded)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(maxWidth: .infinity, alignment: .leading)

            trailingAccessory
        }
    }

    @ViewBuilder
    private var actionIconView: some View {
        switch action.icon {
        case .system(let name):
            Image(systemName: name)
                .font(.system(size: TurnLayoutDimensions.blockRowIcon, weight: .semibold))
                .foregroundStyle(iconTint)
                .animation(reduceMotion ? nil : ActionRevealMotion.spring, value: action.isExpanded)
        case .asset(let name):
            Image(name)
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .frame(
                    width: TurnLayoutDimensions.blockRowIcon,
                    height: TurnLayoutDimensions.blockRowIcon
                )
                .foregroundStyle(iconTint)
                .animation(reduceMotion ? nil : ActionRevealMotion.spring, value: action.isExpanded)
        }
    }

    @ViewBuilder
    private var trailingAccessory: some View {
        if action.nonCollapsible {
            if let copyableErrorText {
                CopyFeedbackButton(
                    size: TurnLayoutDimensions.blockIconDot,
                    hitTargetSize: 44,
                    iconSize: 13,
                    tint: titleColor
                ) {
                    onCopyText(copyableErrorText)
                }
            } else {
                Spacer()
                    .frame(
                        width: TurnLayoutDimensions.blockIconDot,
                        height: TurnLayoutDimensions.blockIconDot
                    )
            }
        } else {
            ZStack {
                Circle()
                    .fill(iconDotFill)
                    .frame(
                        width: TurnLayoutDimensions.blockIconDot,
                        height: TurnLayoutDimensions.blockIconDot
                    )
                if action.isRunning {
                    ProgressView()
                        .controlSize(.mini)
                } else {
                    Image(systemName: "chevron.right")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(titleColor.opacity(0.75))
                        .rotationEffect(.degrees(action.isExpanded ? 90 : 0))
                        .animation(reduceMotion ? nil : ActionRevealMotion.spring, value: action.isExpanded)
                }
            }
        }
    }
}

struct StandaloneActionCardView<Content: View>: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let action: ChatActionModel
    let contentInsets: EdgeInsets
    let onToggle: () -> Void
    let onCopyText: (String) -> Void
    @ViewBuilder let content: () -> Content

    @State private var isPressed: Bool = false

    init(
        action: ChatActionModel,
        contentInsets: EdgeInsets = EdgeInsets(
            top: TurnLayoutDimensions.blockContainerPadY,
            leading: TurnLayoutDimensions.blockContentInset,
            bottom: TurnLayoutDimensions.blockContainerPadY,
            trailing: TurnLayoutDimensions.blockContentInset
        ),
        onToggle: @escaping () -> Void,
        onCopyText: @escaping (String) -> Void,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.action = action
        self.contentInsets = contentInsets
        self.onToggle = onToggle
        self.onCopyText = onCopyText
        self.content = content
    }

    private var canToggle: Bool {
        !action.nonCollapsible
    }

    private var cornerRadius: CGFloat {
        if isPressed && canToggle { return 28 }
        return (action.isExpanded || action.nonCollapsible) ? 18 : 24
    }

    private var headerInset: CGFloat {
        (action.isExpanded || action.nonCollapsible)
            ? TurnLayoutDimensions.blockHeaderInsetExpanded
            : TurnLayoutDimensions.blockHeaderInsetCollapsed
    }

    private var surfaceFill: Color {
        let base: Color = action.containerTone == .tertiary
            ? Color.orange.opacity(0.11)
            : Color.secondary.opacity(0.09)
        if action.isExpanded || action.nonCollapsible {
            return base
        }
        return isPressed ? base.opacity(0.65) : .clear
    }

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let visualAnimation: Animation? = reduceMotion ? nil : ActionRevealMotion.spring
        let pressAnimation: Animation? = reduceMotion ? nil : ActionRevealMotion.press

        VStack(alignment: .leading, spacing: 0) {
            if canToggle {
                Button(action: onToggle) {
                    ActionHeaderView(action: action, onCopyText: onCopyText)
                        .padding(.horizontal, headerInset)
                        .padding(.top, TurnLayoutDimensions.blockContainerPadY)
                        .padding(.bottom, action.isExpanded ? 0 : TurnLayoutDimensions.blockContainerPadY)
                        .animation(visualAnimation, value: action.isExpanded)
                        .contentShape(Rectangle())
                }
                .buttonStyle(ActionPressTrackingButtonStyle(isPressed: $isPressed))
            } else {
                ActionHeaderView(action: action, onCopyText: onCopyText)
                    .padding(.horizontal, headerInset)
                    .padding(.top, TurnLayoutDimensions.blockContainerPadY)
                    .padding(.bottom, action.isExpanded ? 0 : TurnLayoutDimensions.blockContainerPadY)
                    .animation(visualAnimation, value: action.isExpanded)
            }

            VerticalRevealContainer(
                isExpanded: action.isExpanded,
                reduceMotion: reduceMotion
            ) {
                VStack(alignment: .leading, spacing: 0) {
                    content()
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(contentInsets)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            shape
                .fill(surfaceFill)
                .animation(visualAnimation, value: action.isExpanded)
                .animation(pressAnimation, value: isPressed)
        }
        .clipped()
        .scaleEffect(isPressed && canToggle ? 0.98 : 1.0)
        .animation(pressAnimation, value: isPressed)
    }
}

private struct ActionPressTrackingButtonStyle: ButtonStyle {
    @Binding var isPressed: Bool

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .onChange(of: configuration.isPressed) { _, pressed in
                isPressed = pressed
            }
    }
}

struct WrappedStepsContainerView: View {
    let wrapKey: String
    let steps: [ChatActionModel]
    let isExpanded: Bool
    let onToggleAction: (String, Bool) -> Void
    let onCopyText: (String) -> Void
    let onOpenPreview: (String, String) -> Void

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
                            onOpenPreview: onOpenPreview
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
                    onOpenPreview: onOpenPreview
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
                .padding(.horizontal, TurnLayoutDimensions.commandPanelPadX)
                .padding(.vertical, TurnLayoutDimensions.outputPadY)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Color.secondary.opacity(0.1), in: shape)
                .contentShape(shape)
                .onTapGesture {
                    onOpenPreview("chat.preview.user_message", text)
                }
            }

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

private struct ScrollableResultTextView: View {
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
        ViewThatFits(in: .vertical) {
            Text(text)
                .font(font)
                .foregroundStyle(color)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
                .textSelection(.enabled)

            ScrollView(.vertical, showsIndicators: true) {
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
            .frame(height: TurnLayoutDimensions.resultScrollMaxHeight)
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
        .frame(maxHeight: TurnLayoutDimensions.resultScrollMaxHeight, alignment: .topLeading)
    }
}

private struct CommandBodyView: View {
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

private struct SimpleStatusBodyView: View {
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

private struct DetailedResultBodyView: View {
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

private struct ErrorDetailBodyView: View {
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

private struct RetryingBodyView: View {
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
