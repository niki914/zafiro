import SwiftUI

enum ActionRevealMotion {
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

struct VerticalRevealContainer<Content: View>: View {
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
        action.isExpanded ? Color.secondary : Color.secondary.opacity(0.7)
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
                .font(.system(size: 14, weight: .medium))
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
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(titleColor.opacity(0.6))
                        .frame(
                            width: TurnLayoutDimensions.blockRowChevron,
                            height: TurnLayoutDimensions.blockRowChevron
                        )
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
        if isPressed && canToggle { return 30 }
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
        let cardVerticalPad = TurnLayoutDimensions.blockContainerPadY
        let collapsedFullTap = canToggle && !action.isExpanded

        VStack(alignment: .leading, spacing: 0) {
            if canToggle {
                Button(action: onToggle) {
                    ActionHeaderView(action: action, onCopyText: onCopyText)
                        .padding(.horizontal, headerInset)
                        .animation(visualAnimation, value: action.isExpanded)
                        .padding(.vertical, collapsedFullTap ? cardVerticalPad : 0)
                        .contentShape(Rectangle())
                }
                .buttonStyle(ActionPressTrackingButtonStyle(isPressed: $isPressed))
            } else {
                ActionHeaderView(action: action, onCopyText: onCopyText)
                    .padding(.horizontal, headerInset)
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
        .padding(.vertical, collapsedFullTap ? 0 : cardVerticalPad)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            shape
                .fill(surfaceFill)
                .animation(visualAnimation, value: action.isExpanded)
                .animation(pressAnimation, value: isPressed)
        }
        .clipped()
        .scaleEffect(isPressed && canToggle ? 0.97 : 1.0)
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
