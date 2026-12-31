import SwiftUI

enum ComposerMotion {
    static func expansionAnimation(reduceMotion: Bool) -> Animation? {
        reduceMotion ? nil : .spring(duration: 0.28, bounce: 0.0)
    }
}

struct ChatComposerView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @Binding var text: String
    @Binding var isExpanded: Bool
    let sendMode: ChatComposerSendMode
    let contextProgress: Double?
    let isDisabled: Bool
    var isFocused: FocusState<Bool>.Binding
    let hasSendableAttachments: Bool
    let hasPendingImages: Bool
    let onAttachTap: () -> Void
    let onSendTap: () -> Void
    let onStopTap: () -> Void

    @State private var expandedLatch = false
    @State private var composerContentWidth: CGFloat = 0
    @State private var measuredSingleLineWidth: CGFloat = 0

    private let buttonDiameter: CGFloat = 44
    private let horizontalSpacing: CGFloat = 10
    private let verticalSpacing: CGFloat = 10
    private let expandedTopPadding: CGFloat = 4
    private let textFieldInsetAllowance: CGFloat = 12
    private let collapseHysteresis: CGFloat = 16

    private var resolvedExpanded: Bool {
        text.contains("\n") || expandedLatch
    }

    private var isSendButtonDisabled: Bool {
        if isDisabled { return true }
        if sendMode == .stop { return false }
        if hasPendingImages { return true }
        return text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !hasSendableAttachments
    }

    private var compactInputWidth: CGFloat {
        max(0, composerContentWidth - buttonDiameter * 2 - horizontalSpacing * 2)
    }

    private var singleLineSample: String {
        guard !text.isEmpty else { return "" }
        let capped = text.count > 240 ? String(text.prefix(240)) : text
        return capped.replacingOccurrences(of: "\n", with: " ")
    }

    private var expansionAnimation: Animation? {
        ComposerMotion.expansionAnimation(reduceMotion: reduceMotion)
    }

    private var textFieldBinding: Binding<String> {
        Binding(
            get: { text },
            set: { newValue in
                let oldNewlines = Self.newlineCount(text)
                let newNewlines = Self.newlineCount(newValue)
                if newValue.isEmpty {
                    measuredSingleLineWidth = 0
                    applyExpansionTransition(
                        nextLatch: false,
                        textAfterChange: newValue,
                        animate: true
                    ) {
                        text = newValue
                    }
                } else if oldNewlines != newNewlines {
                    applyExpansionTransition(
                        nextLatch: expandedLatch,
                        textAfterChange: newValue,
                        animate: true
                    ) {
                        text = newValue
                    }
                } else {
                    text = newValue
                }
            }
        )
    }

    init(
        text: Binding<String>,
        isExpanded: Binding<Bool> = .constant(false),
        sendMode: ChatComposerSendMode,
        contextProgress: Double?,
        isDisabled: Bool,
        isFocused: FocusState<Bool>.Binding,
        hasSendableAttachments: Bool = false,
        hasPendingImages: Bool = false,
        onAttachTap: @escaping () -> Void,
        onSendTap: @escaping () -> Void,
        onStopTap: @escaping () -> Void
    ) {
        self._text = text
        self._isExpanded = isExpanded
        self.sendMode = sendMode
        self.contextProgress = contextProgress
        self.isDisabled = isDisabled
        self.isFocused = isFocused
        self.hasSendableAttachments = hasSendableAttachments
        self.hasPendingImages = hasPendingImages
        self.onAttachTap = onAttachTap
        self.onSendTap = onSendTap
        self.onStopTap = onStopTap
    }

    var body: some View {
        composerSurface
            .animation(expansionAnimation, value: resolvedExpanded)
            .background(textWidthMeasurementProbe)
            .onChange(of: text) { _, newValue in
                if newValue.isEmpty {
                    if measuredSingleLineWidth != 0 {
                        measuredSingleLineWidth = 0
                    }
                    applyExpansionTransition(
                        nextLatch: false,
                        textAfterChange: newValue,
                        animate: true
                    )
                } else {
                    evaluateExpansionLatch(for: newValue)
                }
            }
            .onAppear {
                let initialExpanded = resolvedExpanded
                if isExpanded != initialExpanded {
                    isExpanded = initialExpanded
                }
            }
    }

    @ViewBuilder
    private var composerSurface: some View {
        let cornerRadius: CGFloat = resolvedExpanded ? 26 : 32
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)

        let paddedContent = composerContent
            .padding(.horizontal, 14)
            .padding(.vertical, 11)

        if #available(iOS 26.0, macOS 26.0, *) {
            paddedContent
                .glassEffect(.regular, in: shape)
        } else {
            paddedContent
                .background(.regularMaterial, in: shape)
                .overlay(shape.strokeBorder(.primary.opacity(0.08), lineWidth: 1))
        }
    }

    private var composerContent: some View {
        ComposerExpandingLayout(
            isExpanded: resolvedExpanded,
            horizontalSpacing: horizontalSpacing,
            verticalSpacing: verticalSpacing,
            expandedTopPadding: expandedTopPadding,
            compactMinHeight: buttonDiameter
        ) {
            ComposerAttachButton(
                diameter: buttonDiameter,
                onTap: onAttachTap
            )

            inputField

            ComposerActionButton(
                mode: sendMode,
                contextProgress: contextProgress,
                isDisabled: isSendButtonDisabled,
                diameter: buttonDiameter,
                onSendTap: onSendTap,
                onStopTap: onStopTap
            )
        }
        .onGeometryChange(for: CGFloat.self) { proxy in
            round(proxy.size.width)
        } action: { newWidth in
            guard newWidth != composerContentWidth else { return }
            composerContentWidth = newWidth
            evaluateExpansionLatch(for: text)
        }
    }

    private var inputField: some View {
        TextField(
            text: textFieldBinding,
            prompt: Text("chat.composer.placeholder"),
            axis: .vertical
        ) {
            EmptyView()
        }
        .textFieldStyle(.plain)
        .lineLimit(1...4)
        .font(.body)
        .focused(isFocused)
        .padding(.vertical, 6)
        .padding(.horizontal, resolvedExpanded ? 4 : 2)
        .frame(maxWidth: .infinity, alignment: .leading)
        #if os(macOS)
        .onSubmit {
            if sendMode != .stop && !isSendButtonDisabled {
                onSendTap()
            }
        }
        #endif
    }

    private var textWidthMeasurementProbe: some View {
        Color.clear
            .overlay(alignment: .topLeading) {
                Text(singleLineSample)
                    .font(.body)
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                    .hidden()
                    .onGeometryChange(for: CGFloat.self) { proxy in
                        round(proxy.size.width)
                    } action: { newWidth in
                        guard newWidth != measuredSingleLineWidth else { return }
                        measuredSingleLineWidth = newWidth
                        evaluateExpansionLatch(for: text)
                    }
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            .clipped()
    }

    private func evaluateExpansionLatch(for currentText: String) {
        if currentText.isEmpty {
            applyExpansionTransition(
                nextLatch: false,
                textAfterChange: currentText,
                animate: true
            )
            return
        }

        let expandThreshold = max(0, compactInputWidth - textFieldInsetAllowance)
        guard expandThreshold > 0 else {
            syncExternalExpandedState(for: currentText)
            return
        }

        let collapseThreshold = max(0, expandThreshold - collapseHysteresis)
        let nextLatch: Bool
        if !expandedLatch {
            nextLatch = measuredSingleLineWidth > expandThreshold
        } else if measuredSingleLineWidth > 0 && measuredSingleLineWidth <= collapseThreshold {
            nextLatch = false
        } else {
            nextLatch = true
        }

        applyExpansionTransition(
            nextLatch: nextLatch,
            textAfterChange: currentText,
            animate: true
        )
    }

    private func syncExternalExpandedState(for currentText: String) {
        let nextExpanded = currentText.contains("\n") || expandedLatch
        guard isExpanded != nextExpanded else { return }
        applyExpansionTransition(
            nextLatch: expandedLatch,
            textAfterChange: currentText,
            animate: true
        )
    }

    private func applyExpansionTransition(
        nextLatch: Bool,
        textAfterChange: String,
        animate: Bool,
        additionalMutation: (() -> Void)? = nil
    ) {
        let nextExpanded = textAfterChange.contains("\n") || nextLatch
        let hasStateChange = expandedLatch != nextLatch || isExpanded != nextExpanded
        guard hasStateChange || additionalMutation != nil else { return }

        let perform = {
            additionalMutation?()
            if expandedLatch != nextLatch {
                expandedLatch = nextLatch
            }
            if isExpanded != nextExpanded {
                isExpanded = nextExpanded
            }
        }
        if animate, let expansionAnimation {
            withAnimation(expansionAnimation) {
                perform()
            }
        } else {
            perform()
        }
    }

    private static func newlineCount(_ value: String) -> Int {
        var count = 0
        for byte in value.utf8 where byte == UInt8(ascii: "\n") {
            count += 1
        }
        return count
    }
}

private struct ChatComposerPreviewHost: View {
    @State var text: String
    @State private var isExpanded = false
    let sendMode: ChatComposerSendMode
    let contextProgress: Double?
    let isDisabled: Bool
    @FocusState private var isFocused: Bool

    var body: some View {
        VStack {
            Spacer()
            ChatComposerView(
                text: $text,
                isExpanded: $isExpanded,
                sendMode: sendMode,
                contextProgress: contextProgress,
                isDisabled: isDisabled,
                isFocused: $isFocused,
                onAttachTap: {},
                onSendTap: { text = "" },
                onStopTap: {}
            )
            .padding(.horizontal, 16)
            .padding(.bottom, 12)
        }
    }
}

#Preview("Compact Empty") {
    ChatComposerPreviewHost(
        text: "",
        sendMode: .send,
        contextProgress: nil,
        isDisabled: false
    )
}

#Preview("Expanded Multiline") {
    ChatComposerPreviewHost(
        text: "First line of a message\nSecond line aligned directly above the + button",
        sendMode: .send,
        contextProgress: 0.42,
        isDisabled: false
    )
}

#Preview("Generating Stop & Steer") {
    VStack(spacing: 16) {
        ChatComposerPreviewHost(
            text: "",
            sendMode: .stop,
            contextProgress: 0.68,
            isDisabled: false
        )
        ChatComposerPreviewHost(
            text: "Follow-up steering instruction",
            sendMode: .steer,
            contextProgress: 0.68,
            isDisabled: false
        )
    }
}
