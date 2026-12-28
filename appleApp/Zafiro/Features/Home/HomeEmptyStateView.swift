import SwiftUI
#if os(iOS)
import UIKit
#endif

struct HomeEmptyStateView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let bottomComposerPadding: CGFloat
    let shouldTrackKeyboard: Bool
    let onContentTap: () -> Void

    @State private var rotationDegrees: Double = 0
    #if os(iOS)
    @State private var isKeyboardVisible = false
    #endif

    init(
        bottomComposerPadding: CGFloat = 0,
        shouldTrackKeyboard: Bool = true,
        onContentTap: @escaping () -> Void
    ) {
        self.bottomComposerPadding = bottomComposerPadding
        self.shouldTrackKeyboard = shouldTrackKeyboard
        self.onContentTap = onContentTap
    }

    var body: some View {
        GeometryReader { geometry in
            let maxGemSize: CGFloat = 240
            let gemSize = min(maxGemSize, max(0, min(geometry.size.width, geometry.size.height) - 32))

            ZStack {
                if gemSize > 0 {
                    Image("ZafiroGem")
                        .renderingMode(.template)
                        .resizable()
                        .scaledToFit()
                        .frame(width: gemSize, height: gemSize)
                        .foregroundStyle(Color.accentColor.opacity(0.22))
                        .rotationEffect(.degrees(rotationDegrees))
                        .geometryGroup()
                        .accessibilityHidden(true)
                }
            }
            .frame(width: geometry.size.width, height: geometry.size.height)
        }
        .clipped()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.bottom, bottomComposerPadding)
        .contentShape(Rectangle())
        .onTapGesture(perform: onContentTap)
        #if os(iOS)
        .ignoresSafeArea(.keyboard)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { notification in
            guard shouldTrackKeyboard else { return }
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
        let animation = KeyboardAnimation.animation(from: notification)
        withAnimation(animation) {
            rotationDegrees += 360
        }
    }
    #endif
}

#Preview("Home Empty State") {
    HomeEmptyStateView(onContentTap: {})
}
