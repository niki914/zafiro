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

    @State private var measuredHeight: CGFloat = HomeAttachmentSheet.estimatedHeight

    private static var estimatedHeight: CGFloat {
        #if os(iOS)
        286
        #else
        234
        #endif
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("chat.attach.menu.title")
                .font(.headline.weight(.semibold))
                .foregroundStyle(.primary)
                .padding(.horizontal, 24)
                .padding(.top, 28)
                .padding(.bottom, 12)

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
        .fixedSize(horizontal: false, vertical: true)
        #if os(macOS)
        .frame(width: 340, alignment: .leading)
        #else
        .frame(maxWidth: .infinity, alignment: .leading)
        #endif
        .onGeometryChange(for: CGFloat.self) { proxy in
            ceil(proxy.size.height)
        } action: { _, newHeight in
            guard newHeight > 0, abs(newHeight - measuredHeight) > 1 else { return }
            measuredHeight = newHeight
        }
        #if os(iOS)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .presentationDetents([.height(max(220, measuredHeight + 16)), .medium])
        #else
        .presentationDetents([.height(max(220, measuredHeight + 16))])
        #endif
        .presentationDragIndicator(.visible)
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
