import CoreGraphics
import Foundation
@preconcurrency import ZafiroCore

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
        failedReason: String?,
        images: [ChatImageAttachment]
    )
    case error(id: String, display: ChatErrorDisplay)
    case retrying(id: String, attempt: Int, maxAttempts: Int, reason: String)

    var id: String {
        switch self {
        case .text(let id, _),
             .thinking(let id, _, _),
             .tool(let id, _, _, _, _, _, _, _),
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
