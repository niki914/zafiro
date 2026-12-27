import CoreGraphics
import Foundation
import Observation
@preconcurrency import ZafiroCore
#if os(iOS)
import UIKit
#endif

struct ChatConfigOption: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let name: String
    let provider: String
    let model: String
    let protocolId: String
    let thinkingLevel: String
    let availableModels: [AvailableModelEntry]

    var displayName: String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { return trimmed }
        let providerName = ProviderPresetItem.displayName(for: provider)
        if !providerName.isEmpty { return providerName }
        return String(localized: "home.active_model.unnamed")
    }

    var selectableModels: [AvailableModelEntry] {
        var result: [AvailableModelEntry] = []
        var seen: Set<String> = []
        let trimmedCurrent = model.trimmingCharacters(in: .whitespacesAndNewlines)
        for entry in availableModels {
            let trimmed = entry.id.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty, seen.insert(trimmed).inserted else { continue }
            result.append(AvailableModelEntry(id: trimmed, isRemote: entry.isRemote))
        }
        if !trimmedCurrent.isEmpty && seen.insert(trimmedCurrent).inserted {
            result.insert(AvailableModelEntry(id: trimmedCurrent, isRemote: false), at: 0)
        }
        return result
    }

    init(config: SavedLlmConfig) {
        self.id = config.id
        self.name = config.name
        self.provider = config.provider
        self.model = config.model
        self.protocolId = config.protocol
        self.thinkingLevel = config.thinkingLevel
        self.availableModels = config.availableModels.map(AvailableModelEntry.init(item:))
    }

    init(
        id: String,
        name: String,
        provider: String,
        model: String,
        protocolId: String,
        thinkingLevel: String,
        availableModels: [AvailableModelEntry]
    ) {
        self.id = id
        self.name = name
        self.provider = provider
        self.model = model
        self.protocolId = protocolId
        self.thinkingLevel = thinkingLevel
        self.availableModels = availableModels
    }
}

enum ChatActionSource: Equatable, Hashable, Sendable {
    case user
    case agent
}

enum ChatComposerSendMode: Equatable, Hashable, Sendable {
    case send
    case stop
    case steer
}

enum ChatToolState: Equatable, Hashable, Sendable {
    case running
    case succeeded
    case failed
}

struct ChatTurnBranch: Equatable, Hashable, Sendable {
    let current: Int
    let total: Int
    let variantConversationIds: [String]
}

struct ChatImageAttachment: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let path: String
    let mimeType: String?

    init(id: String? = nil, path: String, mimeType: String? = nil) {
        self.id = id ?? path
        self.path = path
        self.mimeType = mimeType
    }
}

struct ChatFileAttachment: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let path: String
    var displayName: String

    init(id: String? = nil, path: String, displayName: String? = nil) {
        self.id = id ?? path
        self.path = path
        if let displayName {
            self.displayName = displayName
        } else {
            let trimmed = path.hasSuffix("/") ? String(path.dropLast()) : path
            let name = (trimmed as NSString).lastPathComponent
            self.displayName = name.isEmpty ? path : name
        }
    }
}

struct ChatDraftImage: Identifiable, Equatable, Sendable {
    let id: String
    let uri: String?
    let path: String?
    let isPending: Bool

    var removalKey: String {
        if isPending {
            return uri ?? ""
        }
        return path ?? ""
    }

    var displayPath: String? {
        path ?? uri
    }
}

struct ChatPendingSteering: Equatable, Hashable, Sendable {
    let text: String
    let images: [ChatImageAttachment]
    let files: [ChatFileAttachment]

    var imageCount: Int { images.count }
    var fileCount: Int { files.count }

    var isEmpty: Bool {
        text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && images.isEmpty && files.isEmpty
    }

    init(
        text: String,
        images: [ChatImageAttachment] = [],
        files: [ChatFileAttachment] = []
    ) {
        self.text = text
        self.images = images
        self.files = files
    }
}

struct ChatErrorDisplay: Equatable, Hashable, Sendable {
    let titleKey: String
    let bodyKey: String?
    let rawDetail: String?
    let isMonospace: Bool
}

enum ChatTurnBlock: Identifiable, Equatable, Hashable, Sendable {
    case text(id: String, text: String)
    case thinking(id: String, text: String, isComplete: Bool)
    case tool(
        id: String,
        name: String,
        label: String,
        state: ChatToolState,
        argumentsJson: String?,
        resultText: String?,
        failedReason: String?
    )
    case error(id: String, display: ChatErrorDisplay)
    case retrying(id: String, attempt: Int, maxAttempts: Int, reason: String)

    var id: String {
        switch self {
        case .text(let id, _),
             .thinking(let id, _, _),
             .tool(let id, _, _, _, _, _, _),
             .error(let id, _),
             .retrying(let id, _, _, _):
            return id
        }
    }

    var isVisible: Bool {
        switch self {
        case .text(_, let text):
            return !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .thinking, .tool, .error, .retrying:
            return true
        }
    }
}

struct ChatTurn: Identifiable, Equatable, Hashable, Sendable {
    let id: Int
    let turnKey: String
    let userText: String
    let images: [ChatImageAttachment]
    let files: [ChatFileAttachment]
    let blocks: [ChatTurnBlock]
    let isCompactedDivider: Bool
    let isCompacting: Bool

    var imageCount: Int { images.count }
    var fileCount: Int { files.count }

    var allAssistantText: String {
        blocks.compactMap { block in
            if case .text(_, let text) = block, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                return text
            }
            return nil
        }.joined(separator: "\n\n")
    }

    init(
        id: Int,
        turnKey: String,
        userText: String,
        images: [ChatImageAttachment] = [],
        files: [ChatFileAttachment] = [],
        blocks: [ChatTurnBlock],
        isCompactedDivider: Bool,
        isCompacting: Bool
    ) {
        self.id = id
        self.turnKey = turnKey
        self.userText = userText
        self.images = images
        self.files = files
        self.blocks = blocks
        self.isCompactedDivider = isCompactedDivider
        self.isCompacting = isCompacting
    }

    #if DEBUG
    init(
        id: Int,
        turnKey: String,
        userText: String,
        imageCount: Int,
        fileCount: Int,
        blocks: [ChatTurnBlock],
        isCompactedDivider: Bool,
        isCompacting: Bool
    ) {
        self.id = id
        self.turnKey = turnKey
        self.userText = userText
        self.images = (0..<max(0, imageCount)).map {
            ChatImageAttachment(id: "\(turnKey):debug_img:\($0)", path: "")
        }
        self.files = (0..<max(0, fileCount)).map {
            ChatFileAttachment(id: "\(turnKey):debug_file:\($0)", path: "sample_\($0).txt")
        }
        self.blocks = blocks
        self.isCompactedDivider = isCompactedDivider
        self.isCompacting = isCompacting
    }
    #endif
}

struct ChatTextPreviewTarget: Identifiable, Equatable, Sendable {
    let id = UUID()
    let titleKey: String
    let content: String
}

enum ChatUserBubblePosition: Equatable, Hashable, Sendable {
    case single
    case groupFirst
    case groupMid
    case groupLast
}

struct ChatViewportAnchor: Equatable, Hashable, Sendable {
    let token: Int
    let turnId: Int
    let followOnGeneration: Bool
}

@MainActor
@Observable
final class ChatTurnSlot: Identifiable {
    let id: Int
    var turn: ChatTurn
    var bubblePosition: ChatUserBubblePosition
    var isLastTurn: Bool
    var isUserGroupTail: Bool
    var userGroupTailTurnId: Int
    var userGroupTappable: Bool
    var userGroupText: String
    var branch: ChatTurnBranch?
    var isPromotedSteering: Bool
    var pendingSteering: ChatPendingSteering?
    var isGeneratingThisTurn: Bool
    var isGeneratingAny: Bool
    var alwaysShowActions: Bool
    var alwaysShowDetailed: Bool
    var showUserActionRow: Bool
    var showAgentActionRow: Bool
    var activeThinkingKey: String?
    var turnUserToggledKeys: [String: Bool]
    var shouldMeasureContentHeight: Bool
    var topGap: CGFloat

    init(
        turn: ChatTurn,
        bubblePosition: ChatUserBubblePosition,
        isLastTurn: Bool,
        isUserGroupTail: Bool,
        userGroupTailTurnId: Int,
        userGroupTappable: Bool,
        userGroupText: String,
        branch: ChatTurnBranch?,
        isPromotedSteering: Bool,
        pendingSteering: ChatPendingSteering?,
        isGeneratingThisTurn: Bool,
        isGeneratingAny: Bool,
        alwaysShowActions: Bool,
        alwaysShowDetailed: Bool,
        showUserActionRow: Bool,
        showAgentActionRow: Bool,
        activeThinkingKey: String?,
        turnUserToggledKeys: [String: Bool],
        shouldMeasureContentHeight: Bool,
        topGap: CGFloat
    ) {
        self.id = turn.id
        self.turn = turn
        self.bubblePosition = bubblePosition
        self.isLastTurn = isLastTurn
        self.isUserGroupTail = isUserGroupTail
        self.userGroupTailTurnId = userGroupTailTurnId
        self.userGroupTappable = userGroupTappable
        self.userGroupText = userGroupText
        self.branch = branch
        self.isPromotedSteering = isPromotedSteering
        self.pendingSteering = pendingSteering
        self.isGeneratingThisTurn = isGeneratingThisTurn
        self.isGeneratingAny = isGeneratingAny
        self.alwaysShowActions = alwaysShowActions
        self.alwaysShowDetailed = alwaysShowDetailed
        self.showUserActionRow = showUserActionRow
        self.showAgentActionRow = showAgentActionRow
        self.activeThinkingKey = activeThinkingKey
        self.turnUserToggledKeys = turnUserToggledKeys
        self.shouldMeasureContentHeight = shouldMeasureContentHeight
        self.topGap = topGap
    }

    func update(
        turn: ChatTurn,
        bubblePosition: ChatUserBubblePosition,
        isLastTurn: Bool,
        isUserGroupTail: Bool,
        userGroupTailTurnId: Int,
        userGroupTappable: Bool,
        userGroupText: String,
        branch: ChatTurnBranch?,
        isPromotedSteering: Bool,
        pendingSteering: ChatPendingSteering?,
        isGeneratingThisTurn: Bool,
        isGeneratingAny: Bool,
        alwaysShowActions: Bool,
        alwaysShowDetailed: Bool,
        showUserActionRow: Bool,
        showAgentActionRow: Bool,
        activeThinkingKey: String?,
        turnUserToggledKeys: [String: Bool],
        shouldMeasureContentHeight: Bool,
        topGap: CGFloat
    ) {
        if self.turn != turn { self.turn = turn }
        if self.bubblePosition != bubblePosition { self.bubblePosition = bubblePosition }
        if self.isLastTurn != isLastTurn { self.isLastTurn = isLastTurn }
        if self.isUserGroupTail != isUserGroupTail { self.isUserGroupTail = isUserGroupTail }
        if self.userGroupTailTurnId != userGroupTailTurnId { self.userGroupTailTurnId = userGroupTailTurnId }
        if self.userGroupTappable != userGroupTappable { self.userGroupTappable = userGroupTappable }
        if self.userGroupText != userGroupText { self.userGroupText = userGroupText }
        if self.branch != branch { self.branch = branch }
        if self.isPromotedSteering != isPromotedSteering { self.isPromotedSteering = isPromotedSteering }
        if self.pendingSteering != pendingSteering { self.pendingSteering = pendingSteering }
        if self.isGeneratingThisTurn != isGeneratingThisTurn { self.isGeneratingThisTurn = isGeneratingThisTurn }
        if self.isGeneratingAny != isGeneratingAny { self.isGeneratingAny = isGeneratingAny }
        if self.alwaysShowActions != alwaysShowActions { self.alwaysShowActions = alwaysShowActions }
        if self.alwaysShowDetailed != alwaysShowDetailed { self.alwaysShowDetailed = alwaysShowDetailed }
        if self.showUserActionRow != showUserActionRow { self.showUserActionRow = showUserActionRow }
        if self.showAgentActionRow != showAgentActionRow { self.showAgentActionRow = showAgentActionRow }
        if self.activeThinkingKey != activeThinkingKey { self.activeThinkingKey = activeThinkingKey }
        if self.turnUserToggledKeys != turnUserToggledKeys { self.turnUserToggledKeys = turnUserToggledKeys }
        if self.shouldMeasureContentHeight != shouldMeasureContentHeight {
            self.shouldMeasureContentHeight = shouldMeasureContentHeight
        }
        if self.topGap != topGap { self.topGap = topGap }
    }
}

@MainActor
enum ChatHaptics {
    static func impactLight() {
        #if os(iOS)
        let generator = UIImpactFeedbackGenerator(style: .light)
        generator.impactOccurred()
        #endif
    }

    static func warning() {
        #if os(iOS)
        let generator = UINotificationFeedbackGenerator()
        generator.notificationOccurred(.warning)
        #endif
    }
}

enum ChatTurnGrouping {
    private static func isUserOnly(_ turn: ChatTurn) -> Bool {
        !turn.isCompactedDivider && turn.blocks.isEmpty && !turn.userText.isEmpty
    }

    static func bubblePosition(in turns: [ChatTurn], at index: Int) -> ChatUserBubblePosition {
        guard turns.indices.contains(index), !turns[index].isCompactedDivider else {
            return .single
        }
        let prevJoins = index > 0 && isUserOnly(turns[index - 1])
        let nextJoins = isUserOnly(turns[index]) &&
            index + 1 < turns.count &&
            !turns[index + 1].isCompactedDivider &&
            !turns[index + 1].userText.isEmpty
        switch (prevJoins, nextJoins) {
        case (false, false):
            return .single
        case (false, true):
            return .groupFirst
        case (true, true):
            return .groupMid
        case (true, false):
            return .groupLast
        }
    }

    static func userGroupTailIndex(in turns: [ChatTurn], at index: Int) -> Int {
        var cursor = index
        while cursor + 1 < turns.count &&
                isUserOnly(turns[cursor]) &&
                !turns[cursor + 1].isCompactedDivider &&
                !turns[cursor + 1].userText.isEmpty {
            cursor += 1
        }
        return cursor
    }

    static func userGroupText(in turns: [ChatTurn], at index: Int) -> String {
        var start = index
        while start > 0 && isUserOnly(turns[start - 1]) {
            start -= 1
        }
        let end = userGroupTailIndex(in: turns, at: index)
        return turns[start...end]
            .map(\.userText)
            .filter { !$0.isEmpty }
            .joined(separator: "\n")
    }
}

enum ChatConversationMapper {
    static func mapTurns(from conversation: Conversation, chatHelper: AppleChatHelper) -> [ChatTurn] {
        conversation.turns.enumerated().map { index, turn in
            let rawTurnKey = chatHelper.turnId(turn: turn)
            let turnKey = rawTurnKey.isEmpty ? "t\(index)" : rawTurnKey
            let mappedBlocks: [ChatTurnBlock] = turn.blocks.enumerated().map { blockIndex, block in
                let fallbackId = "\(turnKey):\(blockIndex)"
                switch onEnum(of: block) {
                case .text(let textBlock):
                    return .text(id: textBlock.id.isEmpty ? fallbackId : textBlock.id, text: textBlock.text)
                case .thinking(let thinkingBlock):
                    return .thinking(
                        id: thinkingBlock.id.isEmpty ? fallbackId : thinkingBlock.id,
                        text: thinkingBlock.text,
                        isComplete: thinkingBlock.isComplete
                    )
                case .tool(let toolBlock):
                    let invocation = toolBlock.invocation
                    let state: ChatToolState
                    let resultText: String?
                    let failedReason: String?
                    if let outcome = toolBlock.outcome {
                        switch onEnum(of: outcome) {
                        case .succeeded(let succeeded):
                            state = .succeeded
                            resultText = succeeded.resultText
                            failedReason = nil
                        case .failed(let failed):
                            state = .failed
                            resultText = failed.resultText
                            failedReason = failed.message
                        }
                    } else {
                        state = .running
                        resultText = nil
                        failedReason = nil
                    }
                    let displayLabel = invocation.label.trimmingCharacters(in: .whitespacesAndNewlines)
                    return .tool(
                        id: toolBlock.id.isEmpty ? fallbackId : toolBlock.id,
                        name: invocation.name,
                        label: displayLabel.isEmpty ? invocation.name : displayLabel,
                        state: state,
                        argumentsJson: invocation.argumentsJson,
                        resultText: resultText,
                        failedReason: failedReason
                    )
                case .failure(let failureBlock):
                    let display = mapError(
                        code: failureBlock.code,
                        message: failureBlock.message,
                        attempts: failureBlock.attempts?.intValue
                    )
                    return .error(
                        id: failureBlock.id.isEmpty ? fallbackId : failureBlock.id,
                        display: display
                    )
                case .retrying(let retryingBlock):
                    return .retrying(
                        id: retryingBlock.id.isEmpty ? fallbackId : retryingBlock.id,
                        attempt: Int(retryingBlock.attempt),
                        maxAttempts: Int(retryingBlock.maxAttempts),
                        reason: retryingBlock.reason
                    )
                }
            }

            let mappedImages = turn.images.enumerated().map { imageIndex, image in
                ChatImageAttachment(
                    id: "\(turnKey):img:\(imageIndex):\(image.path)",
                    path: image.path,
                    mimeType: image.mimeType
                )
            }
            let mappedFiles = turn.files.enumerated().map { fileIndex, file in
                ChatFileAttachment(
                    id: "\(turnKey):file:\(fileIndex):\(file.path)",
                    path: file.path
                )
            }

            return ChatTurn(
                id: index,
                turnKey: turnKey,
                userText: turn.userText,
                images: mappedImages,
                files: mappedFiles,
                blocks: mappedBlocks,
                isCompactedDivider: turn.isCompactedDivider,
                isCompacting: turn.isCompacting
            )
        }
    }

    static func mapError(
        code: TurnFailureCode?,
        message: String?,
        attempts: Int?
    ) -> ChatErrorDisplay {
        let trimmedMessage = message?.trimmingCharacters(in: .whitespacesAndNewlines)
        let formattedDetail = prettyPrintIfJson(trimmedMessage)
        let isMonospace = formattedDetail.map {
            $0.contains("\n") || $0.hasPrefix("{") || $0.hasPrefix("[")
        } ?? false

        switch code {
        case .configRequired:
            return ChatErrorDisplay(
                titleKey: "chat.error.config_required.title",
                bodyKey: "chat.error.config_required.body",
                rawDetail: nil,
                isMonospace: false
            )
        case .retryExhausted where attempts != nil:
            return ChatErrorDisplay(
                titleKey: "chat.error.retry_exhausted.title",
                bodyKey: formattedDetail == nil ? "chat.error.retry_body" : nil,
                rawDetail: formattedDetail,
                isMonospace: isMonospace
            )
        case .auth, .quota, .rateLimit, .overloaded, .transport, .parse, .retryExhausted:
            return ChatErrorDisplay(
                titleKey: "chat.error.network.title",
                bodyKey: formattedDetail == nil ? "chat.error.retry_body" : nil,
                rawDetail: formattedDetail,
                isMonospace: isMonospace
            )
        case .idleTimeout:
            return ChatErrorDisplay(
                titleKey: "chat.error.idle_timeout.title",
                bodyKey: formattedDetail == nil ? "chat.error.retry_body" : nil,
                rawDetail: formattedDetail,
                isMonospace: isMonospace
            )
        case .outputTruncated:
            return ChatErrorDisplay(
                titleKey: "chat.error.output_truncated.title",
                bodyKey: "chat.error.output_truncated.body",
                rawDetail: nil,
                isMonospace: false
            )
        case .repetition:
            return ChatErrorDisplay(
                titleKey: "chat.error.repetition.title",
                bodyKey: "chat.error.repetition.body",
                rawDetail: nil,
                isMonospace: false
            )
        case .hookFailed, .toolExecutionFailed, .none:
            return ChatErrorDisplay(
                titleKey: "chat.error.internal.title",
                bodyKey: formattedDetail == nil ? "chat.error.retry_body" : nil,
                rawDetail: formattedDetail,
                isMonospace: isMonospace
            )
        }
    }

    static func thinkingPreview(of text: String, maxLength: Int = 60) -> String? {
        let collapsed = text
            .replacingOccurrences(of: "\r\n", with: " ")
            .replacingOccurrences(of: "\n", with: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !collapsed.isEmpty else { return nil }
        if collapsed.count <= maxLength {
            return collapsed
        }
        return String(collapsed.prefix(maxLength)) + "…"
    }

    static func prettyPrintIfJson(_ raw: String?) -> String? {
        guard let raw, !raw.isEmpty else { return nil }
        guard raw.hasPrefix("{") || raw.hasPrefix("["),
              let data = raw.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data),
              let prettyData = try? JSONSerialization.data(
                  withJSONObject: object,
                  options: [.prettyPrinted, .sortedKeys]
              ),
              let pretty = String(data: prettyData, encoding: .utf8)
        else {
            return raw
        }
        return pretty
    }
}
