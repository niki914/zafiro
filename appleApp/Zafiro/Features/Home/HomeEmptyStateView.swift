import SwiftUI
#if os(iOS)
import UIKit
#endif

struct HomeEmptyStateView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let bottomComposerPadding: CGFloat
    let onContentTap: () -> Void

    @State private var rotationDegrees: Double = 0
    #if os(iOS)
    @State private var isKeyboardVisible = false
    #endif

    init(
        bottomComposerPadding: CGFloat = 0,
        onContentTap: @escaping () -> Void
    ) {
        self.bottomComposerPadding = bottomComposerPadding
        self.onContentTap = onContentTap
    }

    var body: some View {
        ZStack {
            Image("ZafiroGem")
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .frame(width: 240, height: 240)
                .foregroundStyle(Color.accentColor.opacity(0.22))
                .rotationEffect(.degrees(rotationDegrees))
                .geometryGroup()
                .accessibilityHidden(true)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.bottom, bottomComposerPadding)
        .contentShape(Rectangle())
        .onTapGesture(perform: onContentTap)
        #if os(iOS)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { notification in
            handleKeyboardTransition(isShowing: true, notification: notification)
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { notification in
            handleKeyboardTransition(isShowing: false, notification: notification)
        }
        #endif
    }

    #if os(iOS)
    private func handleKeyboardTransition(isShowing: Bool, notification: Notification) {
        if isShowing {
            if let endFrame = notification.userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? CGRect,
               endFrame.height <= 0 {
                return
            }
            guard !isKeyboardVisible else { return }
            isKeyboardVisible = true
        } else {
            guard isKeyboardVisible else { return }
            isKeyboardVisible = false
        }

        guard !reduceMotion else { return }
        let animation = Self.keyboardAnimation(from: notification)
        withAnimation(animation) {
            rotationDegrees += 360
        }
    }

    private static func keyboardAnimation(from notification: Notification) -> Animation {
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
    #endif
}

#Preview("Home Empty State") {
    HomeEmptyStateView(onContentTap: {})
}
