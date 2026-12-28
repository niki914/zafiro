#if os(iOS)
import Observation
import SwiftUI
import UIKit

enum KeyboardAnimation {
    static func animation(from notification: Notification) -> Animation {
        let rawDuration = (notification.userInfo?[UIResponder.keyboardAnimationDurationUserInfoKey] as? TimeInterval) ?? 0.25
        let duration = rawDuration > 0.01 ? rawDuration : 0.25
        let rawCurve = (notification.userInfo?[UIResponder.keyboardAnimationCurveUserInfoKey] as? Int) ?? -1
        if let curve = UIView.AnimationCurve(rawValue: rawCurve) {
            switch curve {
            case .easeIn:
                return .easeIn(duration: duration)
            case .easeOut:
                return .easeOut(duration: duration)
            case .linear:
                return .linear(duration: duration)
            case .easeInOut:
                return .easeInOut(duration: duration)
            @unknown default:
                return .spring(duration: max(duration, 0.40), bounce: 0.0)
            }
        }
        return .spring(duration: max(duration, 0.40), bounce: 0.0)
    }
}

@MainActor
@Observable
final class KeyboardInsetObserver {
    private(set) var keyboardLiftAboveSafeArea: CGFloat = 0
    private(set) var isKeyboardVisible: Bool = false

    @ObservationIgnored private weak var hostWindow: UIWindow?
    @ObservationIgnored private var lastEndFrame: CGRect?

    func attachWindow(_ window: UIWindow?) {
        guard hostWindow !== window else { return }
        hostWindow = window
        guard lastEndFrame != nil, window != nil else { return }
        Task { @MainActor [weak self] in
            guard let self, self.hostWindow === window, let endFrame = self.lastEndFrame else { return }
            self.applyGeometry(endFrame: endFrame, animation: nil)
        }
    }

    func handleKeyboardNotification(_ notification: Notification, isHiding: Bool) {
        if isHiding {
            lastEndFrame = nil
            applyState(
                isVisible: false,
                liftAboveSafeArea: 0,
                animation: animationForUpdate(from: notification)
            )
            return
        }

        guard let endFrame = notification.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect,
              !endFrame.isEmpty,
              endFrame.height > 0
        else {
            lastEndFrame = nil
            applyState(
                isVisible: false,
                liftAboveSafeArea: 0,
                animation: animationForUpdate(from: notification)
            )
            return
        }

        lastEndFrame = endFrame
        applyGeometry(endFrame: endFrame, animation: animationForUpdate(from: notification))
    }

    private func applyGeometry(endFrame: CGRect, animation: Animation?) {
        guard let window = resolvedWindow else { return }
        let keyboardInWindow = window.windowScene.map {
            window.convert(endFrame, from: $0.screen.coordinateSpace)
        } ?? window.convert(endFrame, from: nil)
        let intersection = window.bounds.intersection(keyboardInWindow)
        let isDockedAtBottom = !intersection.isNull &&
            intersection.height > 0 &&
            keyboardInWindow.maxY >= window.bounds.maxY - 2

        guard isDockedAtBottom else {
            applyState(isVisible: false, liftAboveSafeArea: 0, animation: animation)
            return
        }

        let keyboardOverlap = max(0, window.bounds.maxY - keyboardInWindow.minY)
        guard keyboardOverlap > 0 else {
            applyState(isVisible: false, liftAboveSafeArea: 0, animation: animation)
            return
        }

        // WHY: HomeComposerContainer uses .ignoresSafeArea(.keyboard), so SwiftUI still insets it by window.safeAreaInsets.bottom (e.g. 34pt on 13 mini, 0pt on SE). Subtract that inset to avoid double-counting.
        let liftAboveSafeArea = max(0, keyboardOverlap - window.safeAreaInsets.bottom)
        applyState(isVisible: true, liftAboveSafeArea: liftAboveSafeArea, animation: animation)
    }

    private func applyState(isVisible: Bool, liftAboveSafeArea: CGFloat, animation: Animation?) {
        guard isKeyboardVisible != isVisible || abs(keyboardLiftAboveSafeArea - liftAboveSafeArea) > 0.5 else {
            return
        }
        if let animation {
            withAnimation(animation) {
                isKeyboardVisible = isVisible
                keyboardLiftAboveSafeArea = liftAboveSafeArea
            }
        } else {
            isKeyboardVisible = isVisible
            keyboardLiftAboveSafeArea = liftAboveSafeArea
        }
    }

    private func animationForUpdate(from notification: Notification) -> Animation? {
        if let rawDuration = notification.userInfo?[UIResponder.keyboardAnimationDurationUserInfoKey] as? TimeInterval,
           rawDuration <= 0.01 {
            return nil
        }
        return KeyboardAnimation.animation(from: notification)
    }

    private var resolvedWindow: UIWindow? {
        if let hostWindow { return hostWindow }
        return UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }?
            .windows
            .first(where: \.isKeyWindow)
    }
}

struct WindowHostProbeView: UIViewRepresentable {
    let onWindowChange: @MainActor (UIWindow?) -> Void

    func makeUIView(context: Context) -> WindowProbeUIView {
        let view = WindowProbeUIView()
        view.onWindowChange = onWindowChange
        return view
    }

    func updateUIView(_ uiView: WindowProbeUIView, context: Context) {
        uiView.onWindowChange = onWindowChange
        uiView.reportWindowIfAvailable()
    }
}

final class WindowProbeUIView: UIView {
    var onWindowChange: (@MainActor (UIWindow?) -> Void)?
    private weak var lastReportedWindow: UIWindow?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        backgroundColor = .clear
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        isUserInteractionEnabled = false
        backgroundColor = .clear
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        reportWindowIfAvailable()
    }

    func reportWindowIfAvailable() {
        guard window !== lastReportedWindow else { return }
        lastReportedWindow = window
        onWindowChange?(window)
    }
}
#endif
