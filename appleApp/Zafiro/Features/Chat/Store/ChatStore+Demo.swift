#if DEBUG
import Foundation
@preconcurrency import ZafiroCore

extension ChatStore {
    func exitDemoMode() {
        demoStreamTask?.cancel()
        demoStreamTask = nil
        isDemoMode = false
    }

    func loadStaticDemoConversation() {
        demoStreamTask?.cancel()
        demoStreamTask = nil
        isDemoMode = true
        demoBranchVariant = 1

        isLoadingConversation = false
        isGenerating = false
        currentConversationId = DebugChatDemo.staticConversationId
        currentConversationTitle = "Demo Conversation"
        userToggledKeys = [:]
        expandedActionTurnId = nil
        expandedActionSource = nil
        activeThinkingKey = nil
        lastPromotedSteeringTurnId = nil
        pendingSteering = nil
        pendingViewportAnchor = nil
        contextProgress = 0.42
        turns = DebugChatDemo.makeStaticTurns(branchVariant: 1)
        turnBranches = DebugChatDemo.staticBranches
        syncTurnSlots(reset: true)
        scrollToBottomToken += 1
    }

    func startStreamingDemo() {
        demoStreamTask?.cancel()
        isDemoMode = true
        isLoadingConversation = false
        expandedActionTurnId = nil
        expandedActionSource = nil
        pendingSteering = nil
        lastPromotedSteeringTurnId = nil

        let isNewDemoSession = currentConversationId != DebugChatDemo.streamingConversationId
        if isNewDemoSession {
            currentConversationId = DebugChatDemo.streamingConversationId
            currentConversationTitle = "Streaming Demo"
            userToggledKeys = [:]
            turnBranches = [:]
            turns = [
                ChatTurn(
                    id: 0,
                    turnKey: "demo_stream_t0",
                    userText: "Previous historical turn (remains untouched while Turn 1 streams).",
                    imageCount: 0,
                    fileCount: 0,
                    blocks: [
                        .text(
                            id: "demo_stream_t0_txt",
                            text: "This historical turn stays above the active Safe Zone so you can scroll up at any time during streaming to verify user-drag pause and the floating Scroll-to-Bottom button."
                        ),
                    ],
                    isCompactedDivider: false,
                    isCompacting: false
                ),
            ]
            syncTurnSlots(reset: true)
        }

        let targetTurnId = turns.count
        let initialTurn = ChatTurn(
            id: targetTurnId,
            turnKey: "demo_stream_t\(targetTurnId)",
            userText: "Run /demo-stream: top-anchor this prompt, stream Thinking + 2 tools, then auto-seal into Wrapped 3 steps.",
            imageCount: 0,
            fileCount: 0,
            blocks: [],
            isCompactedDivider: false,
            isCompacting: false
        )

        isGenerating = true
        contextProgress = 0.18
        pendingViewportAnchor = makeViewportAnchor(turnId: targetTurnId, followOnGeneration: true)
        turns.append(initialTurn)
        syncTurnSlots(reset: false)

        demoStreamTask = Task { [weak self] in
            await self?.runStreamingDemoScript(turnId: targetTurnId)
        }
    }

    func runStreamingDemoScript(turnId: Int) async {
        func updateDemoTurn(_ blocks: [ChatTurnBlock]) {
            guard let idx = turns.firstIndex(where: { $0.id == turnId }) else { return }
            let existing = turns[idx]
            turns[idx] = ChatTurn(
                id: existing.id,
                turnKey: existing.turnKey,
                userText: existing.userText,
                imageCount: existing.imageCount,
                fileCount: existing.fileCount,
                blocks: blocks,
                isCompactedDivider: false,
                isCompacting: false
            )
            refreshActiveThinkingKey()
            syncTurnSlots(reset: false)
        }

        do {
            try await Task.sleep(for: .milliseconds(250))

            var thinkingText = ""
            for chunk in DebugChatDemo.streamingThinkingChunks {
                try Task.checkCancellation()
                thinkingText += chunk
                updateDemoTurn([
                    .thinking(id: "stream_\(turnId)_think", text: thinkingText, isComplete: false),
                ])
                try await Task.sleep(for: .milliseconds(320))
            }

            let completedThinking = ChatTurnBlock.thinking(
                id: "stream_\(turnId)_think",
                text: thinkingText,
                isComplete: true
            )

            let tool1Running = ChatTurnBlock.tool(
                id: "stream_\(turnId)_tool1",
                name: "shell",
                label: "Shell",
                state: .running,
                argumentsJson: #"{"command":"git status -sb && swift --version"}"#,
                resultText: nil,
                failedReason: nil,
                images: []
            )
            updateDemoTurn([completedThinking, tool1Running])
            contextProgress = 0.28
            try await Task.sleep(for: .milliseconds(900))

            let tool1Done = ChatTurnBlock.tool(
                id: "stream_\(turnId)_tool1",
                name: "shell",
                label: "Shell",
                state: .succeeded,
                argumentsJson: #"{"command":"git status -sb && swift --version"}"#,
                resultText: "## feature/swiftui-chat\nApple Swift version 6.2 (arm64-apple-ios26.0)",
                failedReason: nil,
                images: []
            )
            updateDemoTurn([completedThinking, tool1Done])
            try await Task.sleep(for: .milliseconds(450))

            let tool2Running = ChatTurnBlock.tool(
                id: "stream_\(turnId)_tool2",
                name: "read_file",
                label: "Read File",
                state: .running,
                argumentsJson: #"{"path":"appleApp/Zafiro/Features/Chat/ChatListView.swift"}"#,
                resultText: nil,
                failedReason: nil,
                images: []
            )
            updateDemoTurn([completedThinking, tool1Done, tool2Running])
            contextProgress = 0.36
            try await Task.sleep(for: .milliseconds(800))

            let tool2Done = ChatTurnBlock.tool(
                id: "stream_\(turnId)_tool2",
                name: "read_file",
                label: "Read File",
                state: .succeeded,
                argumentsJson: #"{"path":"appleApp/Zafiro/Features/Chat/ChatListView.swift"}"#,
                resultText: "Verified ScrollPosition + Safe Zone + TurnSectionMapper.",
                failedReason: nil,
                images: []
            )
            updateDemoTurn([completedThinking, tool1Done, tool2Done])
            try await Task.sleep(for: .milliseconds(400))

            var answerText = ""
            for paragraph in DebugChatDemo.streamingAnswerParagraphs {
                for word in paragraph.split(separator: " ", omittingEmptySubsequences: false) {
                    try Task.checkCancellation()
                    answerText += (answerText.isEmpty || answerText.hasSuffix("\n")) ? String(word) : " \(word)"
                    updateDemoTurn([
                        completedThinking,
                        tool1Done,
                        tool2Done,
                        .text(id: "stream_\(turnId)_text", text: answerText),
                    ])
                    try await Task.sleep(for: .milliseconds(45))
                }
            }

            contextProgress = 0.48
            isGenerating = false
            activeThinkingKey = nil
            syncTurnSlots(reset: false)

            if let queued = pendingSteering, !queued.isEmpty {
                pendingSteering = nil
                let nextId = turns.count
                lastPromotedSteeringTurnId = nextId
                turns.append(
                    ChatTurn(
                        id: nextId,
                        turnKey: "demo_stream_t\(nextId)",
                        userText: queued.text,
                        images: queued.images,
                        files: queued.files,
                        blocks: [
                            .text(
                                id: "demo_stream_t\(nextId)_reply",
                                text: "Promoted queued steering message cleanly with previous turn height subtracted from the Safe Zone."
                            ),
                        ],
                        isCompactedDivider: false,
                        isCompacting: false
                    )
                )
                syncTurnSlots(reset: false)
            }
        } catch is CancellationError {
            isGenerating = false
            activeThinkingKey = nil
            syncTurnSlots(reset: false)
        } catch {
            isGenerating = false
            activeThinkingKey = nil
            syncTurnSlots(reset: false)
        }
    }
}
#endif
