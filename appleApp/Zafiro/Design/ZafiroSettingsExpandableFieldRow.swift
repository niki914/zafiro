import Foundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

@MainActor
enum ZafiroOutsideTapDismissGate {
    private static var lastInteractiveTapUptime: TimeInterval = -.infinity

    static func markInteractiveTap() {
        lastInteractiveTapUptime = ProcessInfo.processInfo.systemUptime
    }

    static func hasRecentInteractiveTap(within interval: TimeInterval = 0.08) -> Bool {
        (ProcessInfo.processInfo.systemUptime - lastInteractiveTapUptime) <= interval
    }
}

struct ZafiroSettingsExpandableFieldRow<Editor: View>: View {
    private let titleKey: LocalizedStringKey
    private let helperKey: LocalizedStringKey?
    private let errorMessage: String?
    private let isLocked: Bool
    private let isExpanded: Bool
    private let isEnabled: Bool
    private let onToggle: () -> Void
    private let editor: () -> Editor

    @State private var hapticTick = 0

    init(
        titleKey: LocalizedStringKey,
        helperKey: LocalizedStringKey? = nil,
        errorMessage: String? = nil,
        isLocked: Bool = false,
        isExpanded: Bool,
        isEnabled: Bool = true,
        onToggle: @escaping () -> Void,
        @ViewBuilder editor: @escaping () -> Editor
    ) {
        self.titleKey = titleKey
        self.helperKey = helperKey
        self.errorMessage = errorMessage
        self.isLocked = isLocked
        self.isExpanded = isExpanded
        self.isEnabled = isEnabled
        self.onToggle = onToggle
        self.editor = editor
    }

    private var canInteract: Bool {
        isEnabled || isLocked
    }

    private var hasError: Bool {
        guard let errorMessage else { return false }
        return !errorMessage.isEmpty
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button {
                ZafiroOutsideTapDismissGate.markInteractiveTap()
                hapticTick += 1
                onToggle()
            } label: {
                HStack(spacing: 10) {
                    HStack(spacing: 5) {
                        Text(titleKey)
                            .foregroundStyle(.primary)
                            .lineLimit(1)

                        if isLocked {
                            Image(systemName: "lock.fill")
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                                .accessibilityHidden(true)
                        }
                    }
                    .layoutPriority(1)

                    Spacer(minLength: 8)

                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.tertiary)
                        .rotationEffect(.degrees(isExpanded ? 90 : 0))
                        .animation(.snappy(duration: 0.22), value: isExpanded)
                        .accessibilityHidden(true)
                }
                .padding(.horizontal, ZafiroSettingsRowMetrics.horizontalInset)
                .padding(.vertical, ZafiroSettingsRowMetrics.verticalInset)
                .frame(
                    maxWidth: .infinity,
                    minHeight: ZafiroSettingsRowMetrics.minHeight,
                    alignment: .leading
                )
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!canInteract)
            .opacity(canInteract ? 1 : 0.45)
            .zafiroSelectionHaptic(trigger: hapticTick)

            if hasError, let errorMessage {
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.red)
                    .padding(.horizontal, ZafiroSettingsRowMetrics.horizontalInset)
                    .padding(.bottom, isExpanded ? 8 : ZafiroSettingsRowMetrics.verticalInset)
            }

            if isExpanded {
                VStack(alignment: .leading, spacing: 8) {
                    editor()
                        .padding(.top, 2)

                    if !hasError, let helperKey {
                        Text(helperKey)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
                .padding(.horizontal, ZafiroSettingsRowMetrics.horizontalInset)
                .padding(.bottom, ZafiroSettingsRowMetrics.verticalInset)
                .transition(.opacity)
            }
        }
        .listRowInsets(EdgeInsets())
        .alignmentGuide(.listRowSeparatorLeading) { _ in
            ZafiroSettingsRowMetrics.horizontalInset
        }
    }
}

extension View {
    func zafiroExpandedEditorFieldStyle() -> some View {
        self
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(
                .quaternary.opacity(0.45),
                in: RoundedRectangle(cornerRadius: 10, style: .continuous)
            )
    }

    @ViewBuilder
    func zafiroDismissExpandedFieldOnOutsideTap(
        isActive: Bool,
        onDismiss: @escaping () -> Void
    ) -> some View {
        #if os(iOS)
        background(
            OutsideTapDismissProbe(isActive: isActive, onDismiss: onDismiss)
                .frame(width: 0, height: 0)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
        )
        #else
        self
        #endif
    }
}

#if os(iOS)
private struct OutsideTapDismissProbe: UIViewRepresentable {
    let isActive: Bool
    let onDismiss: () -> Void

    func makeUIView(context: Context) -> OutsideTapDismissProbeView {
        let view = OutsideTapDismissProbeView()
        view.backgroundColor = .clear
        view.isUserInteractionEnabled = false
        view.isActive = isActive
        view.onDismiss = onDismiss
        return view
    }

    func updateUIView(_ uiView: OutsideTapDismissProbeView, context: Context) {
        uiView.isActive = isActive
        uiView.onDismiss = onDismiss
        uiView.attachGestureIfNeeded()
    }

    static func dismantleUIView(_ uiView: OutsideTapDismissProbeView, coordinator: ()) {
        uiView.detachGesture()
    }
}

private final class OutsideTapDismissProbeView: UIView, UIGestureRecognizerDelegate {
    var isActive: Bool = false {
        didSet {
            tapGesture?.isEnabled = isActive
        }
    }
    var onDismiss: () -> Void = {}

    private weak var hostView: UIView?
    private var tapGesture: UITapGestureRecognizer?

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window == nil {
            detachGesture()
        } else {
            attachGestureIfNeeded()
        }
    }

    func attachGestureIfNeeded() {
        guard window != nil, let targetHost = resolveHostView() else { return }
        if hostView === targetHost, tapGesture != nil {
            tapGesture?.isEnabled = isActive
            return
        }
        detachGesture()
        let recognizer = UITapGestureRecognizer(target: self, action: #selector(handleTap))
        recognizer.cancelsTouchesInView = false
        recognizer.delaysTouchesBegan = false
        recognizer.delaysTouchesEnded = false
        recognizer.delegate = self
        recognizer.isEnabled = isActive
        targetHost.addGestureRecognizer(recognizer)
        hostView = targetHost
        tapGesture = recognizer
    }

    func detachGesture() {
        if let tapGesture, let hostView {
            hostView.removeGestureRecognizer(tapGesture)
        }
        tapGesture = nil
        hostView = nil
    }

    private func resolveHostView() -> UIView? {
        // WHY: Form.background places this probe as a sibling of Form's UICollectionView, so attach directly to the hosting view controller's view.
        var responder: UIResponder? = self
        while let next = responder?.next {
            if let viewController = next as? UIViewController {
                return viewController.view
            }
            responder = next
        }
        return superview
    }

    @objc private func handleTap() {
        guard isActive else { return }
        // WHY: Defer by one main-queue turn so SwiftUI button actions inside Form cells can mark ZafiroOutsideTapDismissGate before dismissal runs.
        DispatchQueue.main.async { [weak self] in
            MainActor.assumeIsolated {
                guard let self, self.isActive else { return }
                guard !ZafiroOutsideTapDismissGate.hasRecentInteractiveTap(within: 0.08) else { return }
                self.onDismiss()
            }
        }
    }

    func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer,
        shouldReceive touch: UITouch
    ) -> Bool {
        guard isActive, let touchedView = touch.view, let hostView else { return false }

        var current: UIView? = touchedView
        while let view = current {
            if view is UITextField
                || view is UITextView
                || view is UIControl
                || view is UINavigationBar
                || view is UIToolbar {
                return false
            }
            if view === hostView {
                break
            }
            current = view.superview
        }

        if let firstResponder = findFirstResponder(in: hostView) {
            let location = touch.location(in: firstResponder)
            if firstResponder.bounds.insetBy(dx: -8, dy: -8).contains(location) {
                return false
            }
        }

        return true
    }

    func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer,
        shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
    ) -> Bool {
        true
    }

    private func findFirstResponder(in root: UIView) -> UIView? {
        if root.isFirstResponder {
            return root
        }
        for subview in root.subviews {
            if let found = findFirstResponder(in: subview) {
                return found
            }
        }
        return nil
    }
}
#endif
