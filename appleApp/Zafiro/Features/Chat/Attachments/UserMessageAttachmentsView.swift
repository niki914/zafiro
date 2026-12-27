import SwiftUI

struct UserMessageAttachmentsView: View {
    let images: [ChatImageAttachment]
    let files: [ChatFileAttachment]
    let maxWidth: CGFloat
    let onSelectImage: (ChatImageAttachment) -> Void

    private let cardSize: CGFloat = 120
    private let cardSpacing: CGFloat = 8
    private let cornerRadius: CGFloat = TurnLayoutDimensions.userBubbleOuterCorner

    private var imagesContentWidth: CGFloat {
        guard !images.isEmpty else { return 0 }
        return CGFloat(images.count) * cardSize + CGFloat(max(0, images.count - 1)) * cardSpacing
    }

    private var effectiveImagesWidth: CGFloat {
        maxWidth > 0 ? min(imagesContentWidth, maxWidth) : imagesContentWidth
    }

    var body: some View {
        VStack(alignment: .trailing, spacing: 6) {
            if !images.isEmpty {
                let rowShape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                let rowContent = HStack(spacing: cardSpacing) {
                    ForEach(images) { image in
                        Button {
                            onSelectImage(image)
                        } label: {
                            AttachmentAsyncImage(
                                pathOrUri: image.path,
                                maxPixelSize: 360,
                                contentMode: .fill
                            )
                            .frame(width: cardSize, height: cardSize)
                            .clipShape(rowShape)
                            .overlay(
                                rowShape.strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.75)
                            )
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(Text("chat.attach.view_image"))
                    }
                }

                if maxWidth > 0 && imagesContentWidth > maxWidth {
                    ScrollView(.horizontal, showsIndicators: false) {
                        rowContent
                    }
                    .frame(width: effectiveImagesWidth)
                    .clipShape(rowShape)
                } else {
                    rowContent
                        .frame(width: effectiveImagesWidth, alignment: .trailing)
                        .clipShape(rowShape)
                }
            }

            if !files.isEmpty {
                HStack(spacing: 6) {
                    ForEach(files) { file in
                        Label {
                            Text(file.displayName)
                                .lineLimit(1)
                        } icon: {
                            Image(systemName: "doc")
                        }
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(Color.secondary.opacity(0.12), in: Capsule())
                        .frame(maxWidth: maxWidth > 0 ? maxWidth : nil, alignment: .trailing)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
    }
}
