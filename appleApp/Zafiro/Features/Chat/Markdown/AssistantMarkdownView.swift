import SwiftUI
import Textual

struct AssistantMarkdownView: View {
    @Environment(\.zafiroMarkdownScale) private var envScale

    let text: String
    let isStreaming: Bool
    let scaleOverride: CGFloat?
    let onContentTap: (() -> Void)?

    @State private var displayedText: String
    @State private var throttler = MarkdownStreamThrottler()
    @State private var tapCoordinator = MarkdownTapCoordinator()

    init(
        text: String,
        isStreaming: Bool = false,
        scaleOverride: CGFloat? = nil,
        onCopyCode: @escaping (String) -> Void = { _ in },
        onContentTap: (() -> Void)? = nil
    ) {
        _ = onCopyCode
        self.text = text
        self.isStreaming = isStreaming
        self.scaleOverride = scaleOverride
        self.onContentTap = onContentTap
        _displayedText = State(initialValue: text)
    }

    private var effectiveScale: CGFloat {
        (scaleOverride ?? envScale).zafiroClampedMarkdownScale
    }

    var body: some View {
        let scale = effectiveScale

        contentView(scale: scale)
            .frame(maxWidth: .infinity, alignment: .leading)
            .environment(
                \.openURL,
                OpenURLAction { _ in
                    tapCoordinator.markInteractiveTap()
                    return .systemAction
                }
            )
            .contentShape(Rectangle())
            .simultaneousGesture(
                TapGesture().onEnded {
                    guard let onContentTap else { return }
                    tapCoordinator.scheduleContentTap(onContentTap)
                },
                including: onContentTap == nil ? .subviews : .all
            )
            .onChange(of: text) { _, newValue in
                if isStreaming {
                    throttler.submit(newValue) { flushed in
                        displayedText = flushed
                    }
                } else {
                    throttler.cancel()
                    displayedText = newValue
                }
            }
            .onChange(of: isStreaming) { _, streaming in
                if !streaming {
                    throttler.cancel()
                    displayedText = text
                }
            }
            .onAppear {
                if displayedText != text {
                    displayedText = text
                }
            }
            .onDisappear {
                throttler.cancel()
                tapCoordinator.cancel()
            }
    }

    private func contentView(scale: CGFloat) -> some View {
        let renderedText = isStreaming ? displayedText : text
        let hideCopy = AssistantMarkdownParser.containsOnlyBlankCodeBlocks(in: renderedText)
        let style = AssistantMarkdownStyle(
            scale: scale,
            hideCodeCopyButton: hideCopy,
            tapCoordinator: tapCoordinator
        )

        return StructuredText(renderedText, parser: AssistantMarkdownParser.shared)
            .font(.system(size: AssistantMarkdownMetrics.bodySize(scale: scale)))
            .foregroundStyle(.primary)
            .textual.structuredTextStyle(style)
            .textual.highlighterTheme(AssistantMarkdownMetrics.plainHighlighterTheme)
            .textual.mathProperties(MathProperties(fontScale: 1.15, textAlignment: .center))
            .textual.textSelection(.enabled)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Leading + trailing throttler that coalesces rapid streaming token deltas (~70ms window).
@MainActor
private final class MarkdownStreamThrottler {
    private static let intervalSeconds: TimeInterval = 0.07

    private var lastEmitUptime: TimeInterval = 0
    private var pendingText: String?
    private var flushTask: Task<Void, Never>?

    func submit(_ text: String, onEmit: @escaping @MainActor (String) -> Void) {
        let now = ProcessInfo.processInfo.systemUptime
        let elapsed = now - lastEmitUptime

        if flushTask == nil && elapsed >= Self.intervalSeconds {
            lastEmitUptime = now
            pendingText = nil
            onEmit(text)
            return
        }

        pendingText = text
        guard flushTask == nil else { return }

        let remaining = max(0.01, Self.intervalSeconds - elapsed)
        flushTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(remaining))
            guard !Task.isCancelled, let self else { return }
            self.flushTask = nil
            guard let next = self.pendingText else { return }
            self.pendingText = nil
            self.lastEmitUptime = ProcessInfo.processInfo.systemUptime
            onEmit(next)
        }
    }

    func cancel() {
        flushTask?.cancel()
        flushTask = nil
        pendingText = nil
    }
}
