import SwiftUI

struct ToolApprovalDialogView: View {
    let prompt: ToolExecutionApprovalPrompt
    let onDeny: () -> Void
    let onAllow: () -> Void

    var body: some View {
        ZStack {
            Color.black.opacity(0.45)
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture {}

            VStack(alignment: .leading, spacing: 14) {
                Text("approval.dialog.title")
                    .font(.headline)
                    .foregroundStyle(.primary)

                VStack(alignment: .leading, spacing: 10) {
                    Text("approval.dialog.intro \(prompt.toolName)")
                        .font(.subheadline)
                        .foregroundStyle(.primary)

                    Text(verbatim: prompt.command)
                        .font(.system(.footnote, design: .monospaced))
                        .foregroundStyle(.primary)
                        .lineLimit(10)
                        .truncationMode(.tail)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(10)
                        .background(
                            codeSurfaceBackground,
                            in: RoundedRectangle(cornerRadius: 10, style: .continuous)
                        )

                    Text("approval.dialog.matched_rule \(prompt.ruleName) \(prompt.matchedPattern)")
                        .font(.footnote)
                        .foregroundStyle(.red)
                }

                HStack(spacing: 8) {
                    Spacer(minLength: 0)

                    Button("approval.dialog.deny", action: onDeny)
                        .buttonStyle(.bordered)
                        .keyboardShortcut(.cancelAction)

                    Button("approval.dialog.allow_once", action: onAllow)
                        .buttonStyle(.borderedProminent)
                }
            }
            .padding(20)
            .frame(maxWidth: 420)
            .background(
                dialogSurfaceBackground,
                in: RoundedRectangle(cornerRadius: 18, style: .continuous)
            )
            .shadow(color: .black.opacity(0.22), radius: 24, y: 10)
            .padding(.horizontal, 24)
        }
        .accessibilityAddTraits(.isModal)
        .onKeyPress(.escape) {
            onDeny()
            return .handled
        }
        #if os(macOS)
        .onExitCommand(perform: onDeny)
        #endif
    }

    private var dialogSurfaceBackground: Color {
        #if os(iOS)
        Color(uiColor: .secondarySystemGroupedBackground)
        #else
        Color(nsColor: .windowBackgroundColor)
        #endif
    }

    private var codeSurfaceBackground: Color {
        #if os(iOS)
        Color(uiColor: .tertiarySystemGroupedBackground)
        #else
        Color(nsColor: .controlBackgroundColor)
        #endif
    }
}
