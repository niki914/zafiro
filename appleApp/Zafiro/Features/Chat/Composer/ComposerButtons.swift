import SwiftUI

struct ComposerAttachButton: View {
    let diameter: CGFloat
    let onTap: () -> Void

    init(
        diameter: CGFloat = 44,
        onTap: @escaping () -> Void
    ) {
        self.diameter = diameter
        self.onTap = onTap
    }

    var body: some View {
        Button(action: onTap) {
            Image(systemName: "plus")
                .font(.system(size: 21, weight: .medium))
                .foregroundStyle(Color.accentColor)
                .frame(width: diameter, height: diameter)
                .background(Color.accentColor.opacity(0.12), in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text("chat.composer.attach"))
    }
}

struct ComposerActionButton: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let mode: ChatComposerSendMode
    let contextProgress: Double?
    let isDisabled: Bool
    let diameter: CGFloat
    let onSendTap: () -> Void
    let onStopTap: () -> Void

    init(
        mode: ChatComposerSendMode,
        contextProgress: Double?,
        isDisabled: Bool,
        diameter: CGFloat = 44,
        onSendTap: @escaping () -> Void,
        onStopTap: @escaping () -> Void
    ) {
        self.mode = mode
        self.contextProgress = contextProgress
        self.isDisabled = isDisabled
        self.diameter = diameter
        self.onSendTap = onSendTap
        self.onStopTap = onStopTap
    }

    var body: some View {
        Button {
            if mode == .stop {
                onStopTap()
            } else {
                onSendTap()
            }
        } label: {
            ZStack {
                Circle()
                    .fill(Color.accentColor.opacity(0.16))
                    .frame(width: diameter, height: diameter)

                if let contextProgress {
                    ContextProgressRing(progress: contextProgress)
                        .frame(width: diameter, height: diameter)
                }

                Image(systemName: symbolName)
                    .font(symbolFont)
                    .foregroundStyle(Color.accentColor)
                    .contentTransition(.symbolEffect(.replace))
                    .symbolEffectsRemoved(reduceMotion)
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.15), value: mode)
            }
            .contentShape(Circle())
            .opacity(isDisabled ? 0.38 : 1.0)
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.15), value: isDisabled)
        }
        .buttonStyle(.plain)
        .disabled(isDisabled)
        .accessibilityLabel(Text(LocalizedStringKey(accessibilityKey)))
    }

    private var symbolName: String {
        switch mode {
        case .send:
            return "arrow.up"
        case .stop:
            return "stop.fill"
        case .steer:
            return "arrow.turn.down.right"
        }
    }

    private var symbolFont: Font {
        switch mode {
        case .send:
            return .system(size: 20, weight: .semibold)
        case .stop:
            return .system(size: 17, weight: .semibold)
        case .steer:
            return .system(size: 20, weight: .semibold)
        }
    }

    private var accessibilityKey: String {
        switch mode {
        case .send:
            return "chat.composer.send"
        case .stop:
            return "chat.composer.stop"
        case .steer:
            return "chat.composer.steer"
        }
    }
}

struct ContextProgressRing: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let progress: Double

    private var clamped: Double {
        min(max(progress, 0.0), 1.0)
    }

    var body: some View {
        ZStack {
            Circle()
                .stroke(Color.accentColor.opacity(0.22), lineWidth: 2.5)

            if clamped > 0 {
                Circle()
                    .trim(from: 0, to: clamped)
                    .stroke(
                        Color.accentColor,
                        style: StrokeStyle(lineWidth: 2.5, lineCap: .round)
                    )
                    .rotationEffect(.degrees(-90))
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.25), value: clamped)
            }
        }
        .padding(1)
    }
}
