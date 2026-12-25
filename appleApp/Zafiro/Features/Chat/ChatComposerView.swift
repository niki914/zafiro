import SwiftUI

struct ChatComposerView: View {
    @Binding var text: String
    let sendMode: ChatComposerSendMode
    let contextProgress: Double?
    let isDisabled: Bool
    var isFocused: FocusState<Bool>.Binding
    let onAttachTap: () -> Void
    let onSendTap: () -> Void
    let onStopTap: () -> Void

    var body: some View {
        HStack(alignment: .bottom, spacing: 8) {
            Button(action: onAttachTap) {
                Image(systemName: "plus")
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(.secondary)
                    .frame(width: 36, height: 36)
                    .background(Color.secondary.opacity(0.12), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("chat.composer.attach"))

            TextField(
                text: $text,
                prompt: Text("chat.composer.placeholder"),
                axis: .vertical
            ) {
                EmptyView()
            }
            .lineLimit(1...5)
            .font(.body)
            .focused(isFocused)
            .padding(.vertical, 8)
            .padding(.horizontal, 4)
            .frame(maxWidth: .infinity, alignment: .leading)
            #if os(macOS)
            .onSubmit {
                if sendMode != .stop {
                    onSendTap()
                }
            }
            #endif

            ComposerActionButton(
                mode: sendMode,
                contextProgress: contextProgress,
                isDisabled: isDisabled,
                onSendTap: onSendTap,
                onStopTap: onStopTap
            )
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .zafiroGlassCard(cornerRadius: 28)
    }
}

private struct ComposerActionButton: View {
    let mode: ChatComposerSendMode
    let contextProgress: Double?
    let isDisabled: Bool
    let onSendTap: () -> Void
    let onStopTap: () -> Void

    private let buttonDiameter: CGFloat = 38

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
                    .frame(width: buttonDiameter, height: buttonDiameter)

                if let contextProgress {
                    ContextProgressRing(progress: contextProgress)
                        .frame(width: buttonDiameter, height: buttonDiameter)
                }

                switch mode {
                case .send:
                    Image(systemName: "arrow.up")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundStyle(.tint)
                case .stop:
                    Image(systemName: "stop.fill")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(.tint)
                case .steer:
                    Image(systemName: "arrow.turn.down.right")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(.tint)
                }
            }
            .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(isDisabled)
        .accessibilityLabel(Text(LocalizedStringKey(accessibilityKey)))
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

private struct ContextProgressRing: View {
    let progress: Double

    private var clamped: Double {
        min(max(progress, 0.0), 1.0)
    }

    var body: some View {
        ZStack {
            Circle()
                .stroke(Color.accentColor.opacity(0.22), lineWidth: 2)
            if clamped > 0 {
                Circle()
                    .trim(from: 0, to: clamped)
                    .stroke(
                        Color.accentColor,
                        style: StrokeStyle(lineWidth: 2, lineCap: .round)
                    )
                    .rotationEffect(.degrees(-90))
            }
        }
        .padding(1)
    }
}
