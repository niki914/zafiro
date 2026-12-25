#if DEBUG
import Foundation
import SwiftUI

enum DebugChatDemo {
    static let staticConversationId = "debug_demo_static"
    static let streamingConversationId = "debug_demo_stream"

    static func makeStaticTurns(branchVariant: Int = 1) -> [ChatTurn] {
        let turn0Reply = branchVariant == 1
            ? "I inspected the workspace configuration and session runtime. Everything is healthy: the KMP core is initialized, the storage sandbox is writable, and no pending migrations remain.\n\nNotice how the 3 intermediate steps above (Thinking + Shell + Read Session) automatically sealed into a single \"Wrapped 3 steps\" card once this response text began."
            : "Alternative branch (2/2): I ran a second verification pass focusing on SwiftUI scroll stability. The Safe Zone reserves the viewport height on the active turn, and historical turns skip re-rendering on every streaming chunk."

        let longUserPrompt = """
        Here is a deliberately long user message to verify the 35% viewport height cap on the iOS deep-blue bubble.

        Paragraph 1: When a user pastes a lengthy prompt, log snippet, or specification into the chat, the bubble should stay right-aligned at 82% max width with crisp white text on iOS system blue (#007AFF light / #0A84FF dark).

        Paragraph 2: Rather than pushing the entire conversation off screen, the bubble caps its height at 35% of the viewport, applies a matching deep-blue horizontal fade across the bottom line, and places a high-contrast white "View" button in the bottom-trailing corner.

        Paragraph 3: Tapping "View" opens the full TextPreviewSheet where the complete message can be read and copied with native checkmark + haptic feedback instead of an Android-style floating toast.

        Paragraph 4: Extra lines to ensure overflow triggers reliably even on tall Pro Max displays and iPad windows. Line A, Line B, Line C, Line D, Line E, Line F, Line G, Line H, Line I, Line J.
        """

        return [
            ChatTurn(
                id: 0,
                turnKey: "demo_t0",
                userText: "Check the workspace status and verify how multi-step folding looks.",
                imageCount: 0,
                fileCount: 1,
                blocks: [
                    .thinking(
                        id: "demo_t0_think",
                        text: "Let me inspect the runtime environment, check shell diagnostics, and verify the active session metadata before summarizing the result for the user.",
                        isComplete: true
                    ),
                    .tool(
                        id: "demo_t0_tool_shell",
                        name: "shell",
                        label: "Shell",
                        state: .succeeded,
                        argumentsJson: #"{"command":"uname -a && df -h ."}"#,
                        resultText: "Darwin Zafiro-iOS 26.0 arm64\nFilesystem   Size   Used  Avail Capacity\n/dev/disk3  256Gi   92Gi  164Gi    36%",
                        failedReason: nil
                    ),
                    .tool(
                        id: "demo_t0_tool_read",
                        name: "read_session",
                        label: "Read Session",
                        state: .succeeded,
                        argumentsJson: #"{"path":"sandbox/state/app.json"}"#,
                        resultText: #"{"sandbox":"ready","activeBranch":1,"turns":5}"#,
                        failedReason: nil
                    ),
                    .text(
                        id: "demo_t0_text",
                        text: turn0Reply
                    ),
                ],
                isCompactedDivider: false,
                isCompacting: false
            ),
            ChatTurn(
                id: 1,
                turnKey: "demo_t1",
                userText: "First consecutive user message (GroupFirst — soft inner corner, no tail).",
                imageCount: 0,
                fileCount: 0,
                blocks: [],
                isCompactedDivider: false,
                isCompacting: false
            ),
            ChatTurn(
                id: 2,
                turnKey: "demo_t2",
                userText: longUserPrompt,
                imageCount: 0,
                fileCount: 0,
                blocks: [
                    .text(
                        id: "demo_t2_text",
                        text: "Got it — the two consecutive user bubbles above demonstrate grouped corner radii (`GroupFirst` + `GroupLast` with bottom-trailing tail), and the second bubble demonstrates the 35% height cap with the deep-blue fade and white View button."
                    ),
                ],
                isCompactedDivider: false,
                isCompacting: false
            ),
            ChatTurn(
                id: 3,
                turnKey: "demo_t3_compacted",
                userText: "",
                imageCount: 0,
                fileCount: 0,
                blocks: [],
                isCompactedDivider: true,
                isCompacting: false
            ),
            ChatTurn(
                id: 4,
                turnKey: "demo_t4",
                userText: "Show a single standalone tool step and a structured provider error card.",
                imageCount: 1,
                fileCount: 0,
                blocks: [
                    .tool(
                        id: "demo_t4_skill",
                        name: "load_skill",
                        label: "Load Skill",
                        state: .succeeded,
                        argumentsJson: #"{"skill":"diagnostics"}"#,
                        resultText: "Loaded diagnostics checklist: inspect HTTP status, retry budget, and JSON error payload.",
                        failedReason: nil
                    ),
                    .error(
                        id: "demo_t4_err",
                        display: ChatErrorDisplay(
                            titleKey: "chat.error.network.title",
                            bodyKey: nil,
                            rawDetail: """
                            {
                              "error": {
                                "code": "invalid_api_key",
                                "message": "Authentication fails: your API key is invalid or expired.",
                                "status": 401
                              }
                            }
                            """,
                            isMonospace: true
                        )
                    ),
                ],
                isCompactedDivider: false,
                isCompacting: false
            ),
            ChatTurn(
                id: 5,
                turnKey: "demo_t5",
                userText: "Also show a retrying state card and tap-to-reveal action rows.",
                imageCount: 0,
                fileCount: 0,
                blocks: [
                    .retrying(
                        id: "demo_t5_retry",
                        attempt: 2,
                        maxAttempts: 3,
                        reason: "Upstream rate limit (HTTP 429), backing off…"
                    ),
                    .text(
                        id: "demo_t5_text",
                        text: "Tap any user bubble or assistant message to reveal its action row (`alwaysShowMessageActions` defaults to `false`). Tap any copy icon to verify the in-place checkmark + haptic feedback with zero Android-style Toast."
                    ),
                ],
                isCompactedDivider: false,
                isCompacting: false
            ),
        ]
    }

    static var staticBranches: [Int: ChatTurnBranch] {
        [
            0: ChatTurnBranch(
                current: 1,
                total: 2,
                variantConversationIds: ["debug_demo_static_b1", "debug_demo_static_b2"]
            ),
        ]
    }

    static let streamingThinkingChunks: [String] = [
        "Breaking down the request step by step.\n",
        "1. First, verify Safe Zone top-anchoring: the new user bubble should sit right at the top of the viewport without jumping.\n",
        "2. Next, watch this Thinking block auto-scroll to its bottom edge as reasoning lines stream in. If you drag inside it, auto-scroll immediately yields to your finger.\n",
        "3. Once I invoke the first shell tool, this Thinking card will see a successor block and automatically collapse!\n",
        "4. Finally, after two tool calls complete and the final answer begins streaming, all three steps will seal into a single \"Wrapped 3 steps\" container.\n",
        "Ready to run the first diagnostic command."
    ]

    static let streamingAnswerParagraphs: [String] = [
        "All three intermediate steps (Thinking, Shell, and Read File) just sealed automatically into the \"Wrapped 3 steps\" card above as soon as this answer started streaming.\n\n",
        "Notice two key scroll guarantees working together:\n",
        "• While this turn is shorter than the Safe Zone, your prompt remains anchored cleanly at the top of the screen with zero layout jitter.\n",
        "• Once this response grows past the Safe Zone height, the scroll view follows the streaming tail smoothly without fighting your finger.\n\n",
        "Try dragging upward right now while tokens are still arriving: ScrollPosition yields immediately on `.interacting` and shows the floating Liquid Glass scroll-to-bottom button.\n\n",
        "Scroll back down to the bottom edge (or tap the button) and follow-bottom resumes seamlessly.\n\n",
        "Additional streaming lines to verify overflow follow-bottom behavior across all iPhone and iPad viewport heights:\n",
        "1. Historical turns are backed by per-turn `@Observable` `ChatTurnSlot` instances, so streaming tokens into this turn never triggers body re-evaluation on previous turns.\n",
        "2. User bubbles render in iOS deep blue (`#007AFF` light / `#0A84FF` dark) with crisp white text, 82% max width, grouped corner radii, and a 35% height cap.\n",
        "3. Every copy control provides native in-place checkmark + haptic feedback — zero Android-style floating Toast anywhere in the app.\n\n",
        "Streaming demo complete."
    ]
}

// MARK: - SwiftUI Previews

private struct StaticChatPreviewHost: View {
    @State private var expandedTurnId: Int? = 0
    @State private var expandedSource: ChatActionSource? = .agent
    @State private var toggledKeys: [String: Bool] = [:]
    @State private var previewTarget: ChatTextPreviewTarget? = nil

    private let turns = DebugChatDemo.makeStaticTurns()

    var body: some View {
        let slots: [ChatTurnSlot] = turns.enumerated().map { index, turn in
            let position = ChatTurnGrouping.bubblePosition(in: turns, at: index)
            let tailIndex = ChatTurnGrouping.userGroupTailIndex(in: turns, at: index)
            let tailTurn = turns[tailIndex]
            let isLast = index == turns.count - 1
            let prefix = "\(turn.id)_"
            let scopedKeys = toggledKeys.filter { $0.key.hasPrefix(prefix) }
            let topGap: CGFloat = {
                if index == 0 || turn.isCompactedDivider { return 0 }
                if position == .groupMid || position == .groupLast { return TurnSpacing.continuousUserBubble }
                return TurnSpacing.turnSeparator
            }()
            return ChatTurnSlot(
                turn: turn,
                bubblePosition: position,
                isLastTurn: isLast,
                isUserGroupTail: turn.id == tailTurn.id,
                userGroupTailTurnId: tailTurn.id,
                userGroupTappable: !tailTurn.blocks.isEmpty || tailIndex == turns.count - 1,
                userGroupText: ChatTurnGrouping.userGroupText(in: turns, at: index),
                branch: DebugChatDemo.staticBranches[turn.id],
                isPromotedSteering: false,
                pendingSteering: nil,
                isGeneratingThisTurn: false,
                isGeneratingAny: false,
                alwaysShowActions: false,
                alwaysShowDetailed: false,
                showUserActionRow: expandedTurnId == turn.id && expandedSource == .user,
                showAgentActionRow: expandedTurnId == turn.id && expandedSource == .agent,
                activeThinkingKey: nil,
                turnUserToggledKeys: scopedKeys,
                shouldMeasureContentHeight: index >= turns.count - 2,
                topGap: topGap
            )
        }

        NavigationStack {
            ChatListContentView(
                turnSlots: slots,
                conversationId: DebugChatDemo.staticConversationId,
                isLoadingConversation: false,
                lastPromotedSteeringTurnId: nil,
                pendingViewportAnchor: nil,
                scrollToBottomToken: 0,
                onConsumeViewportAnchor: { _ in },
                onContentTap: {},
                onToggleActionRow: { turnId, source in
                    if expandedTurnId == turnId && expandedSource == source {
                        expandedTurnId = nil
                        expandedSource = nil
                    } else {
                        expandedTurnId = turnId
                        expandedSource = source
                    }
                },
                onToggleActionKey: { key, expanded in
                    toggledKeys[key] = expanded
                },
                onCopyText: { _ in },
                onRegenerate: { _ in },
                onFork: { _ in },
                onRewind: { _ in },
                onSwitchBranch: { _, _ in },
                onOpenPreview: { titleKey, content in
                    previewTarget = ChatTextPreviewTarget(titleKey: titleKey, content: content)
                },
                onUndoSteering: {},
                onDismissSteering: {}
            )
            .navigationTitle("Demo Chat")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
        }
        .sheet(item: $previewTarget) { target in
            TextPreviewSheet(
                target: target,
                onCopy: { _ in },
                onClose: { previewTarget = nil }
            )
        }
    }
}

#Preview("Chat Stream — Static Demo (Light)") {
    StaticChatPreviewHost()
        .preferredColorScheme(.light)
}

#Preview("Chat Stream — Static Demo (Dark)") {
    StaticChatPreviewHost()
        .preferredColorScheme(.dark)
}

#Preview("User Bubble — Deep Blue Overflow & Grouping") {
    ScrollView {
        VStack(spacing: 3) {
            UserMessageBubbleView(
                text: "First message in group",
                position: .groupFirst,
                maxWidth: 300,
                maxHeight: 220,
                onTap: {},
                onViewFullText: {}
            )
            UserMessageBubbleView(
                text: "Middle message in group",
                position: .groupMid,
                maxWidth: 300,
                maxHeight: 220,
                onTap: {},
                onViewFullText: {}
            )
            UserMessageBubbleView(
                text: String(repeating: "Overflowing user prompt line with crisp white text over iOS deep blue.\n", count: 14),
                position: .groupLast,
                maxWidth: 300,
                maxHeight: 160,
                onTap: {},
                onViewFullText: {}
            )
        }
        .padding(18)
    }
}
#endif
