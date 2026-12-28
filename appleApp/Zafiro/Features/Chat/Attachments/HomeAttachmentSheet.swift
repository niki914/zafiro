import SwiftUI

enum HomeAttachmentAction: Sendable {
    case photos
    #if os(iOS)
    case camera
    #endif
    case file
    case folder
}

struct HomeAttachmentSheet: View {
    let onSelect: (HomeAttachmentAction) -> Void

    private var minSheetHeight: CGFloat {
        #if os(iOS)
        286
        #else
        234
        #endif
    }

    var body: some View {
        ZafiroBottomSheet(
            titleKey: "chat.attach.menu.title",
            detent: .fitted(minHeight: minSheetHeight),
            macMinWidth: 340
        ) {
            VStack(spacing: 2) {
                optionRow(
                    titleKey: "chat.attach.photo_library",
                    systemImage: "photo.on.rectangle"
                ) {
                    onSelect(.photos)
                }

                #if os(iOS)
                optionRow(
                    titleKey: "chat.attach.camera",
                    systemImage: "camera"
                ) {
                    onSelect(.camera)
                }
                #endif

                optionRow(
                    titleKey: "chat.attach.file",
                    systemImage: "doc"
                ) {
                    onSelect(.file)
                }

                optionRow(
                    titleKey: "chat.attach.folder",
                    systemImage: "folder"
                ) {
                    onSelect(.folder)
                }
            }
            .padding(.horizontal, 12)
            .padding(.bottom, 16)
        }
    }

    private func optionRow(
        titleKey: LocalizedStringKey,
        systemImage: String,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                Image(systemName: systemImage)
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(.primary)
                    .frame(width: 24, height: 24)
                    .accessibilityHidden(true)

                Text(titleKey)
                    .font(.body)
                    .foregroundStyle(.primary)

                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: 50, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(AttachmentSheetRowButtonStyle())
    }
}

private struct AttachmentSheetRowButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(
                configuration.isPressed ? Color.primary.opacity(0.08) : Color.clear,
                in: RoundedRectangle(cornerRadius: 14, style: .continuous)
            )
    }
}

#Preview("Home Attachment Sheet") {
    HomeAttachmentSheet { _ in }
}
