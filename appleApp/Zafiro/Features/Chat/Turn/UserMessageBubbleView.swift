import SwiftUI

enum TurnSpacing {
    static let userAttachmentToText: CGFloat = 8
    static let continuousUserBubble: CGFloat = 3
    static let userBubbleToAction: CGFloat = 6
    static let userToAssistant: CGFloat = 12
    static let assistantSection: CGFloat = 12
    static let assistantToAction: CGFloat = 6
    static let turnSeparator: CGFloat = 24
    static let pendingSteeringBubbleOpacity: Double = 0.45
}

enum TurnLayoutDimensions {
    static let blockHeaderInsetCollapsed: CGFloat = 16
    static let blockHeaderInsetExpanded: CGFloat = 12
    static let blockContainerPadY: CGFloat = 12
    static let blockIconDot: CGFloat = 24
    static let blockRowGap: CGFloat = 8
    static let blockRowIcon: CGFloat = 13
    static let blockRowChevron: CGFloat = 18
    static let blockContentInset: CGFloat = blockHeaderInsetExpanded + blockIconDot / 2
    static let commandPanelPadX: CGFloat = 12
    static let commandRowPadOuter: CGFloat = 6
    static let commandRowPadInner: CGFloat = 2
    static let outputPadY: CGFloat = 6
    static let resultScrollMaxHeight: CGFloat = 102
    static let copyBtnSize: CGFloat = 24
    static let copyBtnGap: CGFloat = 4
    static let outputBtnInset: CGFloat = 32
    static let userBubbleOuterCorner: CGFloat = 24
    static let userBubbleInnerCorner: CGFloat = 2
}

struct UserMessageBubbleView: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    let text: String
    let position: ChatUserBubblePosition
    let maxWidth: CGFloat
    let maxHeight: CGFloat?
    let onTap: () -> Void
    let onViewFullText: () -> Void

    @State private var fullTextHeight: CGFloat = 0
    @State private var visibleTextHeight: CGFloat = 0

    private var bubbleColor: Color {
        colorScheme == .dark
            ? Color(red: 10.0 / 255.0, green: 132.0 / 255.0, blue: 1.0)
            : Color(red: 0.0, green: 122.0 / 255.0, blue: 1.0)
    }

    private var hasTail: Bool {
        position == .single || position == .groupLast
    }

    private var isHeightCapped: Bool {
        if let maxHeight, maxHeight > 0 { return true }
        return false
    }

    private var estimatedLineHeight: CGFloat {
        switch dynamicTypeSize {
        case .xSmall, .small: return 19
        case .medium, .large: return 22
        case .xLarge: return 24
        case .xxLarge: return 26
        case .xxxLarge: return 28
        default: return 32
        }
    }

    private var maxLines: Int? {
        guard let maxHeight, maxHeight > 0 else { return nil }
        let verticalPadding: CGFloat = 24
        let available = max(0, maxHeight - verticalPadding)
        return max(1, Int(floor(available / estimatedLineHeight)))
    }

    private var hasVisualOverflow: Bool {
        guard isHeightCapped else { return false }
        return fullTextHeight > visibleTextHeight + 2
    }

    private var cornerRadii: RectangleCornerRadii {
        let outer = TurnLayoutDimensions.userBubbleOuterCorner
        let inner = TurnLayoutDimensions.userBubbleInnerCorner
        switch position {
        case .single:
            return RectangleCornerRadii(
                topLeading: outer,
                bottomLeading: outer,
                bottomTrailing: 0,
                topTrailing: outer
            )
        case .groupFirst:
            return RectangleCornerRadii(
                topLeading: outer,
                bottomLeading: outer,
                bottomTrailing: inner,
                topTrailing: outer
            )
        case .groupMid:
            return RectangleCornerRadii(
                topLeading: outer,
                bottomLeading: outer,
                bottomTrailing: inner,
                topTrailing: inner
            )
        case .groupLast:
            return RectangleCornerRadii(
                topLeading: outer,
                bottomLeading: outer,
                bottomTrailing: 0,
                topTrailing: inner
            )
        }
    }

    var body: some View {
        let shape = UnevenRoundedRectangle(cornerRadii: cornerRadii, style: .continuous)

        Text(text)
            .font(.body)
            .foregroundStyle(.white)
            .multilineTextAlignment(.leading)
            .lineLimit(maxLines)
            .truncationMode(.tail)
            .textSelection(.enabled)
            .onGeometryChange(for: CGFloat.self) { proxy in
                round(proxy.size.height)
            } action: { _, newHeight in
                visibleTextHeight = newHeight
            }
            .background {
                if isHeightCapped {
                    Text(text)
                        .font(.body)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                        .hidden()
                        .allowsHitTesting(false)
                        .accessibilityHidden(true)
                        .onGeometryChange(for: CGFloat.self) { proxy in
                            round(proxy.size.height)
                        } action: { _, newHeight in
                            fullTextHeight = newHeight
                        }
                }
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 12)
            .overlay(alignment: .bottomTrailing) {
                if hasVisualOverflow {
                    overflowFadeAndViewButton
                }
            }
            .background(bubbleColor, in: shape)
            .clipShape(shape)
            .background(alignment: .bottomTrailing) {
                if hasTail {
                    UserBubbleTailShape()
                        .fill(bubbleColor)
                        .frame(width: 5, height: 8)
                        .offset(x: 4.5)
                }
            }
            .contentShape(shape)
            .onTapGesture(perform: onTap)
            .frame(maxWidth: maxWidth > 0 ? maxWidth : nil, alignment: .trailing)
            .frame(maxWidth: .infinity, alignment: .trailing)
    }

    private var overflowFadeAndViewButton: some View {
        ZStack(alignment: .bottomTrailing) {
            LinearGradient(
                colors: [
                    bubbleColor.opacity(0),
                    bubbleColor.opacity(0.65),
                    bubbleColor,
                ],
                startPoint: .leading,
                endPoint: .trailing
            )
            .frame(maxWidth: .infinity)
            .frame(height: estimatedLineHeight + 12)
            .allowsHitTesting(false)

            Button(action: onViewFullText) {
                Text("chat.action.view_full")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.leading, 24)
                    .padding(.trailing, 18)
                    .padding(.top, 4)
                    .padding(.bottom, 12)
                    .background(
                        LinearGradient(
                            colors: [
                                bubbleColor.opacity(0),
                                bubbleColor,
                            ],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                    )
            }
            .buttonStyle(.plain)
        }
    }
}

private struct UserBubbleTailShape: Shape {
    var layoutDirectionBehavior: LayoutDirectionBehavior {
        .mirrors
    }

    func path(in rect: CGRect) -> Path {
        let tw = rect.width
        let th = rect.height
        let rTop = min(4, tw, th / 2)
        let rBot = min(TurnLayoutDimensions.userBubbleInnerCorner, tw, th / 2)

        var path = Path()
        path.move(to: CGPoint(x: 0, y: th))
        path.addLine(to: CGPoint(x: tw - rBot, y: th))
        path.addQuadCurve(
            to: CGPoint(x: tw, y: th - rBot),
            control: CGPoint(x: tw, y: th)
        )
        path.addLine(to: CGPoint(x: tw, y: rTop))
        path.addQuadCurve(
            to: CGPoint(x: tw - rTop, y: 0),
            control: CGPoint(x: tw, y: 0)
        )
        path.addLine(to: CGPoint(x: 0, y: 0))
        path.closeSubpath()
        return path
    }
}

struct PendingSteeringBubbleView: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let steering: ChatPendingSteering
    let maxBubbleWidth: CGFloat
    let userMessageMaxHeight: CGFloat?
    let onCopy: () -> Void
    let onOpenPreview: (String, String) -> Void
    let onUndo: () -> Void
    let onDismiss: () -> Void
    var onSelectImage: (ChatImageAttachment) -> Void = { _ in }

    @State private var appeared: Bool = false

    var body: some View {
        VStack(alignment: .trailing, spacing: 0) {
            Spacer()
                .frame(height: TurnSpacing.turnSeparator)

            VStack(alignment: .trailing, spacing: TurnSpacing.userAttachmentToText) {
                if !steering.images.isEmpty || !steering.files.isEmpty {
                    UserMessageAttachmentsView(
                        images: steering.images,
                        files: steering.files,
                        maxWidth: maxBubbleWidth,
                        onSelectImage: onSelectImage
                    )
                }

                if !steering.text.isEmpty {
                    UserMessageBubbleView(
                        text: steering.text,
                        position: .single,
                        maxWidth: maxBubbleWidth,
                        maxHeight: userMessageMaxHeight,
                        onTap: {},
                        onViewFullText: {
                            onOpenPreview("chat.preview.user_message", steering.text)
                        }
                    )
                }
            }
            .opacity(TurnSpacing.pendingSteeringBubbleOpacity)

            Spacer()
                .frame(height: TurnSpacing.userBubbleToAction)

            PendingSteeringActionRowView(
                onCopy: onCopy,
                onUndo: onUndo,
                onDismiss: onDismiss
            )
        }
        .frame(maxWidth: .infinity, alignment: .trailing)
        .opacity(appeared ? 1 : 0)
        .onAppear {
            guard !appeared else { return }
            if reduceMotion {
                appeared = true
            } else {
                withAnimation(.easeOut(duration: 0.18)) {
                    appeared = true
                }
            }
        }
    }
}

struct AttachmentCountPillsView: View {
    let imageCount: Int
    let fileCount: Int

    var body: some View {
        HStack(spacing: 6) {
            if imageCount > 0 {
                Label("\(imageCount)", systemImage: "photo")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(Color.secondary.opacity(0.12), in: Capsule())
            }
            if fileCount > 0 {
                Label("\(fileCount)", systemImage: "doc")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 4)
                    .background(Color.secondary.opacity(0.12), in: Capsule())
            }
        }
    }
}
