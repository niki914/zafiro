import SwiftUI

struct ComposerAttachmentStripView: View {
    let images: [ChatDraftImage]
    let files: [ChatFileAttachment]
    let onRemoveImage: (String) -> Void

    private let thumbnailSize: CGFloat = 60
    private let cornerRadius: CGFloat = 18

    var body: some View {
        let stripShape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)

        ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .center, spacing: 8) {
                ForEach(images) { item in
                    draftImageThumbnail(item)
                }

                ForEach(files) { file in
                    fileChip(file)
                }
            }
        }
        .clipShape(stripShape)
    }

    private func draftImageThumbnail(_ item: ChatDraftImage) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)

        return ZStack {
            AttachmentAsyncImage(
                pathOrUri: item.displayPath,
                maxPixelSize: 220,
                contentMode: .fill
            )
            .frame(width: thumbnailSize, height: thumbnailSize)

            if item.isPending {
                Color.black.opacity(0.32)
                    .overlay {
                        ProgressView()
                            .controlSize(.small)
                            .tint(.white)
                    }
            }

            cardRemoveOverlay {
                onRemoveImage(item.removalKey)
            }
        }
        .frame(width: thumbnailSize, height: thumbnailSize)
        .clipShape(shape)
        .overlay(
            shape.strokeBorder(Color.primary.opacity(0.1), lineWidth: 0.75)
        )
    }

    private func cardRemoveOverlay(onRemove: @escaping () -> Void) -> some View {
        ZStack(alignment: .topTrailing) {
            VStack(spacing: 0) {
                LinearGradient(
                    colors: [Color.black.opacity(0.5), .clear],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .frame(height: thumbnailSize * 0.3)
                .allowsHitTesting(false)

                Spacer(minLength: 0)
            }

            Button(action: onRemove) {
                Image(systemName: "xmark")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(.white)
                    .padding(.top, 6)
                    .padding(.trailing, 6)
                    .frame(width: 28, height: 28, alignment: .topTrailing)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("chat.attach.remove_image"))
        }
    }

    private func fileChip(_ file: ChatFileAttachment) -> some View {
        HStack(spacing: 6) {
            Image(systemName: "doc")
                .font(.caption.weight(.medium))
                .foregroundStyle(.secondary)
            Text(file.displayName)
                .font(.caption.weight(.medium))
                .foregroundStyle(.primary)
                .lineLimit(1)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .frame(maxWidth: 180)
        .background(Color.primary.opacity(0.08), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
    }
}
