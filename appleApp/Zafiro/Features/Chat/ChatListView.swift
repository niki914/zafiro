import SwiftUI
#if os(iOS)
import UIKit

struct ScrollToTopDisablerView: UIViewRepresentable {
    func makeUIView(context: Context) -> ScrollToTopDisablerUIView {
        ScrollToTopDisablerUIView()
    }

    func updateUIView(_ uiView: ScrollToTopDisablerUIView, context: Context) {
        uiView.disableEnclosingScrollView()
    }
}

final class ScrollToTopDisablerUIView: UIView {
    override init(frame: CGRect) {
        super.init(frame: frame)
        isUserInteractionEnabled = false
        backgroundColor = .clear
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        isUserInteractionEnabled = false
        backgroundColor = .clear
    }

    override func didMoveToSuperview() {
        super.didMoveToSuperview()
        disableEnclosingScrollView()
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        disableEnclosingScrollView()
        if window != nil {
            Task { @MainActor [weak self] in
                self?.disableEnclosingScrollView()
            }
        }
    }

    func disableEnclosingScrollView() {
        var current = superview
        while let view = current {
            if let scrollView = view as? UIScrollView {
                if scrollView.scrollsToTop {
                    scrollView.scrollsToTop = false
                }
                return
            }
            current = view.superview
        }
    }
}
#endif

struct ChatListView: View {
    let chatStore: ChatStore
    let containerSize: CGSize
    let restingComposerHeight: CGFloat
    let liveComposerHeight: CGFloat
    let shouldFollowBottom: Binding<Bool>
    let isAtBottom: Binding<Bool>
    let onScrollProxyAvailable: (ScrollViewProxy?) -> Void
    let onContentTap: () -> Void

    init(
        chatStore: ChatStore,
        containerSize: CGSize,
        restingComposerHeight: CGFloat = 0,
        liveComposerHeight: CGFloat = 0,
        shouldFollowBottom: Binding<Bool> = .constant(true),
        isAtBottom: Binding<Bool> = .constant(true),
        onScrollProxyAvailable: @escaping (ScrollViewProxy?) -> Void = { _ in },
        onContentTap: @escaping () -> Void
    ) {
        self.chatStore = chatStore
        self.containerSize = containerSize
        self.restingComposerHeight = restingComposerHeight
        self.liveComposerHeight = liveComposerHeight
        self.shouldFollowBottom = shouldFollowBottom
        self.isAtBottom = isAtBottom
        self.onScrollProxyAvailable = onScrollProxyAvailable
        self.onContentTap = onContentTap
    }

    var body: some View {
        ChatListContentView(
            turnSlots: chatStore.turnSlots,
            conversationId: chatStore.currentConversationId,
            isLoadingConversation: chatStore.isLoadingConversation,
            isGenerating: chatStore.isGenerating,
            lastPromotedSteeringTurnId: chatStore.lastPromotedSteeringTurnId,
            pendingViewportAnchor: chatStore.pendingViewportAnchor,
            scrollToBottomToken: chatStore.scrollToBottomToken,
            containerSize: containerSize,
            restingComposerHeight: restingComposerHeight,
            liveComposerHeight: liveComposerHeight,
            shouldFollowBottom: shouldFollowBottom,
            isAtBottom: isAtBottom,
            onScrollProxyAvailable: onScrollProxyAvailable,
            onConsumeViewportAnchor: { token in
                chatStore.send(.consumeViewportAnchor(token))
            },
            onContentTap: onContentTap,
            onToggleActionRow: { turnId, source in
                chatStore.send(.toggleActionRow(turnId: turnId, source: source))
            },
            onToggleActionKey: { key, isExpanded in
                chatStore.send(.toggleActionKey(key: key, isExpanded: isExpanded))
            },
            onCopyText: { text in
                chatStore.send(.copyText(text))
            },
            onRegenerate: { turnId in
                chatStore.send(.regenerateAt(turnId: turnId))
            },
            onFork: { turnId in
                chatStore.send(.forkAt(turnId: turnId))
            },
            onRewind: { turnId in
                chatStore.send(.rewindAt(turnId: turnId))
            },
            onSwitchBranch: { turnId, delta in
                chatStore.send(.switchTurnBranch(turnId: turnId, delta: delta))
            },
            onOpenPreview: { titleKey, content in
                chatStore.send(.openPreview(titleKey: titleKey, content: content))
            },
            onSelectImage: { image in
                chatStore.send(.openImagePreview(image))
            },
            onUndoSteering: {
                chatStore.send(.undoSteering)
            },
            onDismissSteering: {
                chatStore.send(.dismissSteering)
            }
        )
    }
}

@MainActor
final class TurnHeightCache {
    var heights: [Int: CGFloat] = [:]
}

struct ChatListContentView: View {
    let turnSlots: [ChatTurnSlot]
    let conversationId: String?
    let isLoadingConversation: Bool
    var isGenerating: Bool = false
    let lastPromotedSteeringTurnId: Int?
    let pendingViewportAnchor: ChatViewportAnchor?
    let scrollToBottomToken: Int
    var containerSize: CGSize = .zero
    var restingComposerHeight: CGFloat = 0
    var liveComposerHeight: CGFloat = 0
    @Binding var shouldFollowBottom: Bool
    @Binding var isAtBottom: Bool
    let onScrollProxyAvailable: (ScrollViewProxy?) -> Void
    let onConsumeViewportAnchor: (Int) -> Void
    let onContentTap: () -> Void
    let onToggleActionRow: (Int, ChatActionSource) -> Void
    let onToggleActionKey: (String, Bool) -> Void
    let onCopyText: (String) -> Void
    let onRegenerate: (Int) -> Void
    let onFork: (Int) -> Void
    let onRewind: (Int) -> Void
    let onSwitchBranch: (Int, Int) -> Void
    let onOpenPreview: (String, String) -> Void
    var onSelectImage: (ChatImageAttachment) -> Void = { _ in }
    let onUndoSteering: () -> Void
    let onDismissSteering: () -> Void

    init(
        turnSlots: [ChatTurnSlot],
        conversationId: String?,
        isLoadingConversation: Bool,
        isGenerating: Bool = false,
        lastPromotedSteeringTurnId: Int?,
        pendingViewportAnchor: ChatViewportAnchor?,
        scrollToBottomToken: Int,
        containerSize: CGSize = .zero,
        restingComposerHeight: CGFloat = 0,
        liveComposerHeight: CGFloat = 0,
        shouldFollowBottom: Binding<Bool> = .constant(true),
        isAtBottom: Binding<Bool> = .constant(true),
        onScrollProxyAvailable: @escaping (ScrollViewProxy?) -> Void = { _ in },
        onConsumeViewportAnchor: @escaping (Int) -> Void,
        onContentTap: @escaping () -> Void,
        onToggleActionRow: @escaping (Int, ChatActionSource) -> Void,
        onToggleActionKey: @escaping (String, Bool) -> Void,
        onCopyText: @escaping (String) -> Void,
        onRegenerate: @escaping (Int) -> Void,
        onFork: @escaping (Int) -> Void,
        onRewind: @escaping (Int) -> Void,
        onSwitchBranch: @escaping (Int, Int) -> Void,
        onOpenPreview: @escaping (String, String) -> Void,
        onSelectImage: @escaping (ChatImageAttachment) -> Void = { _ in },
        onUndoSteering: @escaping () -> Void,
        onDismissSteering: @escaping () -> Void
    ) {
        self.turnSlots = turnSlots
        self.conversationId = conversationId
        self.isLoadingConversation = isLoadingConversation
        self.isGenerating = isGenerating
        self.lastPromotedSteeringTurnId = lastPromotedSteeringTurnId
        self.pendingViewportAnchor = pendingViewportAnchor
        self.scrollToBottomToken = scrollToBottomToken
        self.containerSize = containerSize
        self.restingComposerHeight = restingComposerHeight
        self.liveComposerHeight = liveComposerHeight
        self._shouldFollowBottom = shouldFollowBottom
        self._isAtBottom = isAtBottom
        self.onScrollProxyAvailable = onScrollProxyAvailable
        self.onConsumeViewportAnchor = onConsumeViewportAnchor
        self.onContentTap = onContentTap
        self.onToggleActionRow = onToggleActionRow
        self.onToggleActionKey = onToggleActionKey
        self.onCopyText = onCopyText
        self.onRegenerate = onRegenerate
        self.onFork = onFork
        self.onRewind = onRewind
        self.onSwitchBranch = onSwitchBranch
        self.onOpenPreview = onOpenPreview
        self.onSelectImage = onSelectImage
        self.onUndoSteering = onUndoSteering
        self.onDismissSteering = onDismissSteering
    }

    @State var scrollPhase: ScrollPhase = .idle
    @State var hasPendingUserScrollDecision: Bool = false
    @State var isApplyingAnchor: Bool = false
    @State var applyingAnchorToken: Int? = nil
    @State var anchorTask: Task<Void, Never>? = nil
    @State var followBottomTask: Task<Void, Never>? = nil
    @State var localOuterSize: CGSize = .zero
    @State var heightCache = TurnHeightCache()
    @State var lastFollowedConversationId: String? = nil

    let contentTopPadding: CGFloat = 14
    let contentBottomPadding: CGFloat = 20
    let contentHorizontalPadding: CGFloat = 18
    let maxContentColumnWidth: CGFloat = 720
    let bottomAnchorHeight: CGFloat = 1
    static let bottomAnchorID = "bottom_anchor"

    struct ScrollMetrics: Equatable {
        let isNearBottom: Bool
        let hasOverflow: Bool
        let contentHeightPx: Int
    }

    struct AnchorTrigger: Equatable {
        let anchor: ChatViewportAnchor?
        let turnCount: Int
        let isLoading: Bool
        let conversationId: String?
        let hasViewportHeight: Bool
    }

    var resolvedOuterWidth: CGFloat {
        containerSize.width > 0 ? containerSize.width : localOuterSize.width
    }

    var resolvedContainerHeight: CGFloat {
        containerSize.height > 0 ? containerSize.height : localOuterSize.height
    }

    var effectiveViewportHeight: CGFloat {
        max(0, resolvedContainerHeight - restingComposerHeight)
    }

    var maxBubbleWidth: CGFloat {
        let columnWidth = min(resolvedOuterWidth, maxContentColumnWidth)
        let innerWidth = max(0, columnWidth - contentHorizontalPadding * 2)
        return innerWidth > 0 ? innerWidth * 0.82 : 300
    }

    var userMessageMaxHeight: CGFloat? {
        effectiveViewportHeight > 0 ? effectiveViewportHeight * 0.35 : nil
    }

    var canFollowBottomBase: Bool {
        shouldFollowBottom &&
            scrollPhase == .idle &&
            !hasPendingUserScrollDecision &&
            !isApplyingAnchor &&
            pendingViewportAnchor == nil &&
            !isLoadingConversation &&
            !turnSlots.isEmpty
    }

    var canAutoFollowBottom: Bool {
        isGenerating && canFollowBottomBase
    }

    var body: some View {
        ScrollViewReader { scrollProxy in
            ZStack(alignment: .bottom) {
                scrollViewWithEdgeStyle(proxy: scrollProxy)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .onGeometryChange(for: CGSize.self) { proxy in
                        CGSize(width: round(proxy.size.width), height: round(proxy.size.height))
                    } action: { _, newSize in
                        if localOuterSize != newSize {
                            localOuterSize = newSize
                        }
                    }
            }
            .onAppear {
                onScrollProxyAvailable(scrollProxy)
            }
        }
        .onDisappear {
            onScrollProxyAvailable(nil)
            anchorTask?.cancel()
            anchorTask = nil
            followBottomTask?.cancel()
            followBottomTask = nil
            isApplyingAnchor = false
            applyingAnchorToken = nil
        }
    }
}
