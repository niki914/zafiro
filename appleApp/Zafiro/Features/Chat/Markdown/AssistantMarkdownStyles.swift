import SwiftUI
import Textual

// MARK: - Typography & Color Tokens

enum AssistantMarkdownMetrics {
    static let baseBodySize: CGFloat = 17.0
    static let baseCodeSize: CGFloat = 15.0
    static let baseQuoteSize: CGFloat = 16.0
    static let baseTableSize: CGFloat = 13.5
    static let tableColumnMaxWidth: CGFloat = 240.0

    static func bodySize(scale: CGFloat) -> CGFloat { baseBodySize * scale }
    static func codeSize(scale: CGFloat) -> CGFloat { baseCodeSize * scale }
    static func quoteSize(scale: CGFloat) -> CGFloat { baseQuoteSize * scale }
    static func tableSize(scale: CGFloat) -> CGFloat { baseTableSize * scale }

    static func headingSize(level: Int, scale: CGFloat) -> CGFloat {
        let base: CGFloat = switch level {
        case 1: 20.0
        case 2: 18.0
        case 3: 16.0
        case 4: 14.5
        case 5: 13.0
        default: 12.0
        }
        return base * scale
    }

    static func headingWeight(level: Int) -> Font.Weight {
        level <= 3 ? .semibold : .medium
    }

    /// Extra line spacing approximating Android's `26sp` line height over `17sp` body font.
    static func bodyLineSpacing(scale: CGFloat) -> CGFloat {
        5.7 * scale
    }

    /// Opaque code plate matching Android's `surfaceContainerLow` so the trailing copy fade gradient
    /// blends seamlessly without alpha ghosting.
    static let codePlateDynamicColor = DynamicColor(
        light: Color(red: 0.953, green: 0.953, blue: 0.961),
        dark: Color(red: 0.122, green: 0.122, blue: 0.137)
    )

    static let plainHighlighterTheme = StructuredText.HighlighterTheme(
        foregroundColor: DynamicColor(
            light: Color(red: 0, green: 0, blue: 0, opacity: 0.88),
            dark: Color(red: 1, green: 1, blue: 1, opacity: 0.88)
        ),
        backgroundColor: DynamicColor(.clear),
        tokenProperties: [:]
    )

    static func codePlateColor(for colorScheme: ColorScheme) -> Color {
        colorScheme == .dark
            ? Color(red: 0.122, green: 0.122, blue: 0.137)
            : Color(red: 0.953, green: 0.953, blue: 0.961)
    }

    static func gridBorderColor(for colorScheme: ColorScheme) -> Color {
        colorScheme == .dark
            ? Color.white.opacity(0.18)
            : Color.black.opacity(0.14)
    }

    static let quoteBorderColor = DynamicColor(
        light: Color.black.opacity(0.18),
        dark: Color.white.opacity(0.24)
    )

    static let copyButtonSize: CGFloat = 28
    static let copyButtonGap: CGFloat = 6
    static let copyButtonIconSize: CGFloat = 13
    static let copyFadeWidth: CGFloat = 48
    static let copyContentTrailingInset: CGFloat = 44
}

// MARK: - Tap Coordination

@MainActor
final class MarkdownTapCoordinator {
    private var lastInteractiveTapUptime: TimeInterval = 0
    private var pendingContentTapTask: Task<Void, Never>?

    func markInteractiveTap() {
        lastInteractiveTapUptime = ProcessInfo.processInfo.systemUptime
        pendingContentTapTask?.cancel()
        pendingContentTapTask = nil
    }

    func scheduleContentTap(_ action: @escaping () -> Void) {
        let tapUptime = ProcessInfo.processInfo.systemUptime
        if tapUptime - lastInteractiveTapUptime < 0.25 {
            return
        }
        pendingContentTapTask?.cancel()
        pendingContentTapTask = Task { @MainActor [weak self] in
            defer { self?.pendingContentTapTask = nil }
            // Give UIKit's link tap handler and SwiftUI Button actions a brief turn to claim the tap.
            try? await Task.sleep(for: .milliseconds(35))
            guard !Task.isCancelled, let self else { return }
            if ProcessInfo.processInfo.systemUptime - self.lastInteractiveTapUptime < 0.25 {
                return
            }
            action()
        }
    }

    func cancel() {
        pendingContentTapTask?.cancel()
        pendingContentTapTask = nil
    }
}

// MARK: - Bundled Style

struct AssistantMarkdownStyle: StructuredText.Style {
    let scale: CGFloat
    let hideCodeCopyButton: Bool
    let tapCoordinator: MarkdownTapCoordinator?

    var inlineStyle: InlineStyle {
        InlineStyle()
            .code(
                .monospaced,
                .fontScale(AssistantMarkdownMetrics.baseCodeSize / AssistantMarkdownMetrics.baseBodySize),
                .backgroundColor(AssistantMarkdownMetrics.codePlateDynamicColor)
            )
            .strong(.fontWeight(.semibold))
            .link(.foregroundColor(.accentColor))
    }

    var headingStyle: AssistantHeadingStyle {
        AssistantHeadingStyle(scale: scale)
    }

    var paragraphStyle: AssistantParagraphStyle {
        AssistantParagraphStyle(scale: scale)
    }

    var blockQuoteStyle: AssistantBlockQuoteStyle {
        AssistantBlockQuoteStyle(scale: scale)
    }

    var codeBlockStyle: AssistantCodeBlockStyle {
        AssistantCodeBlockStyle(
            scale: scale,
            hideCopyButton: hideCodeCopyButton,
            tapCoordinator: tapCoordinator
        )
    }

    let listItemStyle: StructuredText.DefaultListItemStyle = .default
    let unorderedListMarker: StructuredText.SymbolListMarker = .disc
    let orderedListMarker: StructuredText.DecimalListMarker = .decimal

    var tableStyle: AssistantTableStyle {
        AssistantTableStyle(scale: scale)
    }

    var tableCellStyle: AssistantTableCellStyle {
        AssistantTableCellStyle(scale: scale)
    }

    let thematicBreakStyle: StructuredText.DividerThematicBreakStyle = .divider
}

// MARK: - Block Styles

struct AssistantParagraphStyle: StructuredText.ParagraphStyle {
    let scale: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .lineSpacing(AssistantMarkdownMetrics.bodyLineSpacing(scale: scale))
            .textual.blockSpacing(.init(top: 10 * scale, bottom: 0))
    }
}

struct AssistantHeadingStyle: StructuredText.HeadingStyle {
    let scale: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        let level = min(max(configuration.headingLevel, 1), 6)
        configuration.label
            .font(.system(size: AssistantMarkdownMetrics.headingSize(level: level, scale: scale)))
            .fontWeight(AssistantMarkdownMetrics.headingWeight(level: level))
            .lineSpacing(3 * scale)
            .textual.blockSpacing(.init(top: 14 * scale, bottom: 4 * scale))
    }
}

struct AssistantBlockQuoteStyle: StructuredText.BlockQuoteStyle {
    let scale: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 0) {
            RoundedRectangle(cornerRadius: 2, style: .continuous)
                .fill(AssistantMarkdownMetrics.quoteBorderColor)
                .frame(width: 3)

            configuration.label
                .font(.system(size: AssistantMarkdownMetrics.quoteSize(scale: scale)))
                .italic()
                .foregroundStyle(.secondary)
                .padding(.leading, 12)
                .padding(.vertical, 2)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .fixedSize(horizontal: false, vertical: true)
        .textual.blockSpacing(.init(top: 10 * scale, bottom: 2 * scale))
    }
}

struct AssistantCodeBlockStyle: StructuredText.CodeBlockStyle {
    @Environment(\.colorScheme) private var colorScheme

    let scale: CGFloat
    let hideCopyButton: Bool
    let tapCoordinator: MarkdownTapCoordinator?

    private static let cornerRadius: CGFloat = 12

    func makeBody(configuration: Configuration) -> some View {
        let plateColor = AssistantMarkdownMetrics.codePlateColor(for: colorScheme)
        let shape = RoundedRectangle(cornerRadius: Self.cornerRadius, style: .continuous)
        let showCopy = !hideCopyButton

        // Use Textual's Overflow container so touch/selection exclusion rects stay intact.
        Overflow {
            configuration.label
                .font(.system(size: AssistantMarkdownMetrics.codeSize(scale: scale)).monospaced())
                .lineSpacing(4 * scale)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.vertical, 12)
                .padding(.leading, 14)
                .padding(.trailing, showCopy ? AssistantMarkdownMetrics.copyContentTrailingInset : 14)
                .frame(minHeight: showCopy ? 40 : nil, alignment: .leading)
        }
        .scrollIndicators(.hidden)
        .frame(maxWidth: .infinity, alignment: .leading)
        .overlay(alignment: .topTrailing) {
            if showCopy {
                ZStack(alignment: .topTrailing) {
                    LinearGradient(
                        colors: [
                            plateColor.opacity(0),
                            plateColor.opacity(0.85),
                            plateColor,
                        ],
                        startPoint: .leading,
                        endPoint: .trailing
                    )
                    .frame(
                        width: AssistantMarkdownMetrics.copyFadeWidth,
                        height: AssistantMarkdownMetrics.copyButtonSize + 12
                    )
                    .allowsHitTesting(false)

                    AssistantCodeBlockCopyButton {
                        tapCoordinator?.markInteractiveTap()
                        configuration.codeBlock.copyToPasteboard()
                    }
                    .padding(.top, AssistantMarkdownMetrics.copyButtonGap)
                    .padding(.trailing, AssistantMarkdownMetrics.copyButtonGap)
                }
            }
        }
        .background(plateColor, in: shape)
        .clipShape(shape)
        .environment(\.layoutDirection, .leftToRight)
        .textual.blockSpacing(.init(top: 10 * scale, bottom: 2 * scale))
    }
}

private struct AssistantCodeBlockCopyButton: View {
    let onCopy: () -> Void

    @State private var feedbackTrigger: Int = 0

    var body: some View {
        Button {
            onCopy()
            feedbackTrigger += 1
        } label: {
            Image(systemName: "doc.on.doc")
                .font(.system(size: AssistantMarkdownMetrics.copyButtonIconSize, weight: .medium))
                .foregroundStyle(.secondary)
                .frame(width: 36, height: 36)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .frame(
            width: AssistantMarkdownMetrics.copyButtonSize,
            height: AssistantMarkdownMetrics.copyButtonSize
        )
        .accessibilityLabel(Text("common.copy"))
        .sensoryFeedback(.success, trigger: feedbackTrigger)
    }
}

struct AssistantTableStyle: StructuredText.TableStyle {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.displayScale) private var displayScale

    let scale: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        let borderWidth = 1.0 / max(displayScale, 1.0)
        let gridColor = AssistantMarkdownMetrics.gridBorderColor(for: colorScheme)

        Overflow {
            configuration.label
                .fixedSize(horizontal: false, vertical: true)
                .textual.tableOverlay { layout in
                    Canvas { context, _ in
                        for divider in layout.dividers() {
                            context.fill(Path(divider), with: .color(gridColor))
                        }
                    }
                }
                .padding(borderWidth)
                .border(gridColor, width: borderWidth)
        }
        .scrollIndicators(.hidden)
        .textual.tableCellSpacing(horizontal: borderWidth, vertical: borderWidth)
        .environment(\.layoutDirection, .leftToRight)
        .textual.blockSpacing(.init(top: 10 * scale, bottom: 2 * scale))
    }
}

struct AssistantTableCellStyle: StructuredText.TableCellStyle {
    let scale: CGFloat

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: AssistantMarkdownMetrics.tableSize(scale: scale)))
            .fontWeight(configuration.row == 0 ? .bold : .regular)
            .lineSpacing(2 * scale)
            .padding(.vertical, 6 * scale)
            .padding(.horizontal, 10 * scale)
            .frame(maxWidth: AssistantMarkdownMetrics.tableColumnMaxWidth)
            .fixedSize(horizontal: false, vertical: true)
    }
}
