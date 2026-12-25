import SwiftUI

struct ChatComposerView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @Binding var text: String
    let sendMode: ChatComposerSendMode
    let contextProgress: Double?
    let isDisabled: Bool
    var isFocused: FocusState<Bool>.Binding
    let onAttachTap: () -> Void
    let onSendTap: () -> Void
    let onStopTap: () -> Void

    @State private var expandedLatch = false
    @State private var composerContentWidth: CGFloat = 0
    @State private var measuredSingleLineWidth: CGFloat = 0
    @State private var measuredFieldHeight: CGFloat = 0
    @State private var singleLineTextHeight: CGFloat = 0

    private let buttonDiameter: CGFloat = 38
    private let horizontalSpacing: CGFloat = 8
    private let textFieldInsetAllowance: CGFloat = 12
    private let collapseHysteresis: CGFloat = 16

    private var isExpanded: Bool {
        text.contains("\n") || expandedLatch
    }

    private var isSendButtonDisabled: Bool {
        isDisabled || (sendMode == .send && text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }

    private var compactInputWidth: CGFloat {
        max(0, composerContentWidth - buttonDiameter * 2 - horizontalSpacing * 2)
    }

    private var singleLineSample: String {
        guard !text.isEmpty else { return "" }
        let capped = text.count > 200 ? String(text.prefix(200)) : text
        return capped.replacingOccurrences(of: "\n", with: " ")
    }

    private var expansionAnimation: Animation? {
        reduceMotion ? nil : .spring(duration: 0.28, bounce: 0.0)
    }

    init(
        text: Binding<String>,
        sendMode: ChatComposerSendMode,
        contextProgress: Double?,
        isDisabled: Bool,
        isFocused: FocusState<Bool>.Binding,
        onAttachTap: @escaping () -> Void,
        onSendTap: @escaping () -> Void,
        onStopTap: @escaping () -> Void
    ) {
        self._text = text
        self.sendMode = sendMode
        self.contextProgress = contextProgress
        self.isDisabled = isDisabled
        self.isFocused = isFocused
        self.onAttachTap = onAttachTap
        self.onSendTap = onSendTap
        self.onStopTap = onStopTap
    }

    var body: some View {
        composerSurface
            .animation(expansionAnimation, value: isExpanded)
            .background(textWidthMeasurementProbe)
            .onChange(of: text) { _, newValue in
                if newValue.isEmpty {
                    measuredSingleLineWidth = 0
                }
                evaluateExpansionLatch()
            }
    }

    @ViewBuilder
    private var composerSurface: some View {
        let cornerRadius: CGFloat = isExpanded ? 24 : 28
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)

        let paddedContent = composerContent
            .padding(.horizontal, 12)
            .padding(.vertical, 8)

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
            isExpanded: isExpanded,
            horizontalSpacing: horizontalSpacing,
            verticalSpacing: 8,
            expandedTopPadding: 4,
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
            proxy.size.width
        } action: { newWidth in
            composerContentWidth = newWidth
            evaluateExpansionLatch()
        }
    }

    private var inputField: some View {
        TextField(
            text: $text,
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
        .padding(.horizontal, isExpanded ? 4 : 2)
        .frame(maxWidth: .infinity, alignment: .leading)
        .onGeometryChange(for: CGFloat.self) { proxy in
            proxy.size.height
        } action: { newHeight in
            measuredFieldHeight = newHeight
            evaluateExpansionLatch()
        }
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
                ZStack(alignment: .topLeading) {
                    Text("Ag")
                        .font(.body)
                        .lineLimit(1)
                        .fixedSize()
                        .hidden()
                        .onGeometryChange(for: CGFloat.self) { proxy in
                            proxy.size.height
                        } action: { newHeight in
                            singleLineTextHeight = newHeight
                        }

                    Text(singleLineSample)
                        .font(.body)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                        .hidden()
                        .onGeometryChange(for: CGFloat.self) { proxy in
                            proxy.size.width
                        } action: { newWidth in
                            measuredSingleLineWidth = newWidth
                            evaluateExpansionLatch()
                        }
                }
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
            .clipped()
    }

    private func evaluateExpansionLatch() {
        if text.isEmpty {
            setExpandedLatch(false)
            return
        }

        let effectiveCompactWidth = max(0, compactInputWidth - textFieldInsetAllowance)
        guard effectiveCompactWidth > 0 else { return }

        if !expandedLatch {
            let exceedsCompactWidth = measuredSingleLineWidth > effectiveCompactWidth
            let wrappedMultipleLines = !text.contains("\n")
                && singleLineTextHeight > 0
                && measuredFieldHeight > singleLineTextHeight * 1.45 + 12
            if exceedsCompactWidth || wrappedMultipleLines {
                setExpandedLatch(true)
            }
        } else if !text.contains("\n") {
            let fitsWithHysteresis = measuredSingleLineWidth > 0
                && measuredSingleLineWidth <= effectiveCompactWidth - collapseHysteresis
            if fitsWithHysteresis {
                setExpandedLatch(false)
            }
        }
    }

    private func setExpandedLatch(_ nextValue: Bool) {
        guard expandedLatch != nextValue else { return }
        if let expansionAnimation {
            withAnimation(expansionAnimation) {
                expandedLatch = nextValue
            }
        } else {
            expandedLatch = nextValue
        }
    }
}

private struct ChatComposerPreviewHost: View {
    @State var text: String
    let sendMode: ChatComposerSendMode
    let contextProgress: Double?
    let isDisabled: Bool
    @FocusState private var isFocused: Bool

    var body: some View {
        VStack {
            Spacer()
            ChatComposerView(
                text: $text,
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
