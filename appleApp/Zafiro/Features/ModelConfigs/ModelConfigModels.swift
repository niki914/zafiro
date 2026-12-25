import Foundation
@preconcurrency import ZafiroCore

enum ModelConfigDetailMode: Hashable, Sendable {
    case create(presetId: String?)
    case edit(configId: String)
}

struct ProviderPresetItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let brandName: String
    let officialEndpoint: String
    let exampleModelId: String
    let initialModelId: String?
    let allowsCustomEndpointInNewConfig: Bool
    let defaultProtocol: LlmProtocol

    init(preset: LlmProviderPreset) {
        self.id = preset.id
        self.brandName = preset.brandName
        self.officialEndpoint = preset.officialEndpoint
        self.exampleModelId = preset.exampleModelId
        self.initialModelId = preset.initialModelId
        self.allowsCustomEndpointInNewConfig = preset.allowsCustomEndpointInNewConfig
        self.defaultProtocol = preset.defaultLlmProtocol
    }

    static func allPresets() -> [ProviderPresetItem] {
        LlmProviderPresets.shared.all.map(ProviderPresetItem.init(preset:))
    }

    static func find(id: String?) -> ProviderPresetItem? {
        guard let preset = LlmProviderPresets.shared.findOrNull(providerId: id) else {
            return nil
        }
        return ProviderPresetItem(preset: preset)
    }

    static func displayName(for providerId: String) -> String {
        let trimmed = providerId.trimmingCharacters(in: .whitespacesAndNewlines)
        if let preset = LlmProviderPresets.shared.findOrNull(providerId: trimmed) {
            return preset.brandName
        }
        if trimmed.isEmpty || trimmed.caseInsensitiveCompare("custom") == .orderedSame {
            return String(localized: "provider_picker.custom.title")
        }
        return trimmed
    }
}

extension LlmProtocol {
    static var orderedCases: [LlmProtocol] {
        [
            .openAiResponses,
            .openAiChatCompletions,
            .anthropicMessages,
            .googleOpenAi,
            .deepSeek,
        ]
    }

    var displayName: String {
        switch self {
        case .openAiResponses:
            return "OpenAI Responses"
        case .openAiChatCompletions:
            return "OpenAI Chat Completions"
        case .anthropicMessages:
            return "Anthropic Messages"
        case .googleOpenAi:
            return "Google OpenAI"
        case .deepSeek:
            return "DeepSeek"
        }
    }
}

struct ThinkingLevelOption: Identifiable, Equatable, Hashable, Sendable {
    let wireValue: String
    let localizationKey: String

    var id: String { wireValue }

    static let allOptions: [ThinkingLevelOption] = [
        ThinkingLevelOption(wireValue: "", localizationKey: "thinking_level.default"),
        ThinkingLevelOption(wireValue: "none", localizationKey: "thinking_level.off"),
        ThinkingLevelOption(wireValue: "minimal", localizationKey: "thinking_level.minimal"),
        ThinkingLevelOption(wireValue: "low", localizationKey: "thinking_level.low"),
        ThinkingLevelOption(wireValue: "medium", localizationKey: "thinking_level.medium"),
        ThinkingLevelOption(wireValue: "high", localizationKey: "thinking_level.high"),
        ThinkingLevelOption(wireValue: "xhigh", localizationKey: "thinking_level.xhigh"),
        ThinkingLevelOption(wireValue: "max", localizationKey: "thinking_level.max"),
    ]

    static func normalizedWireValue(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if allOptions.contains(where: { $0.wireValue == trimmed }) {
            return trimmed
        }
        switch trimmed {
        case "off", "disabled":
            return "none"
        case "x-high", "extra_high", "extra-high":
            return "xhigh"
        default:
            return ""
        }
    }
}

struct HeaderDraftRow: Identifiable, Equatable, Hashable, Sendable {
    let id: UUID
    var key: String
    var value: String

    init(id: UUID = UUID(), key: String = "", value: String = "") {
        self.id = id
        self.key = key
        self.value = value
    }
}

struct AvailableModelEntry: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let isRemote: Bool

    var source: AvailableModelSource {
        isRemote ? .remote : .custom
    }

    init(id: String, isRemote: Bool) {
        self.id = id
        self.isRemote = isRemote
    }

    init(item: AvailableModelItem) {
        self.id = item.id
        self.isRemote = item.source == .remote
    }

    func toKotlin() -> AvailableModelItem {
        AvailableModelItem(id: id, source: source)
    }
}

struct ModelFactsValue: Equatable, Hashable, Sendable {
    let windowTokens: Int64?
    let maxOutputTokens: Int64?

    init?(facts: CloudModelFacts) {
        let window = facts.windowTokens?.int64Value
        let maxOut = facts.maxOutputTokens?.int64Value
        guard window != nil || maxOut != nil else { return nil }
        self.windowTokens = window
        self.maxOutputTokens = maxOut
    }

    var badgeText: String {
        var parts: [String] = []
        if let windowTokens {
            parts.append("ctx \(TokenCountValidator.formatCompact(windowTokens))")
        }
        if let maxOutputTokens {
            parts.append("out \(TokenCountValidator.formatCompact(maxOutputTokens))")
        }
        return parts.joined(separator: " · ")
    }
}

struct EndpointMismatchPrompt: Equatable, Sendable {
    enum Origin: Equatable, Sendable {
        case switchProtocol
        case save
    }

    let targetProtocol: LlmProtocol
    let currentEndpoint: String
    let expectedEndpoint: String
    let origin: Origin
}

struct PendingFactsBackfillPrompt: Equatable, Sendable {
    let modelId: String
    let windowTokens: Int64?
    let maxOutputTokens: Int64?
}

enum CatalogFetchStatus: Equatable, Sendable {
    case idle
    case loading
    case success(count: Int)
    case failure(message: String)
}

struct ModelConfigFormSnapshot: Equatable, Sendable {
    let name: String
    let providerId: String
    let endpoint: String
    let isEndpointOverrideEnabled: Bool
    let apiKey: String
    let protocolWireId: String
    let model: String
    let availableModels: [AvailableModelEntry]
    let supportsImages: Bool
    let thinkingLevelWire: String
    let maxTokensText: String
    let contextWindowText: String
    let proxy: String
    let headers: [NormalizedHeaderPair]
    let prompt: String
}

struct NormalizedHeaderPair: Equatable, Sendable {
    let key: String
    let value: String
}

enum TokenCountValidator {
    static let minMaxTokens: Int64 = 256
    static let minContextWindow: Int64 = 1_000

    static func parse(_ raw: String) -> Int64? {
        let normalized = raw
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: ",", with: "")
            .replacingOccurrences(of: "_", with: "")
            .replacingOccurrences(of: " ", with: "")
            .lowercased()
        guard !normalized.isEmpty else { return nil }

        let multiplier: Int64
        let digitsPart: Substring
        switch normalized.last {
        case "k":
            multiplier = 1_000
            digitsPart = normalized.dropLast()
        case "m":
            multiplier = 1_000_000
            digitsPart = normalized.dropLast()
        case "b":
            multiplier = 1_000_000_000
            digitsPart = normalized.dropLast()
        default:
            multiplier = 1
            digitsPart = Substring(normalized)
        }

        guard !digitsPart.isEmpty, digitsPart.allSatisfy(\.isNumber),
              let number = Int64(digitsPart)
        else {
            return nil
        }

        let (result, overflow) = number.multipliedReportingOverflow(by: multiplier)
        guard !overflow, result > 0 else { return nil }
        return result
    }

    static func isValidMaxTokens(_ raw: String) -> Bool {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return true }
        guard let parsed = parse(trimmed) else { return false }
        return parsed >= minMaxTokens && parsed <= Int64(Int32.max)
    }

    static func isValidContextWindow(_ raw: String) -> Bool {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return true }
        guard let parsed = parse(trimmed) else { return false }
        return parsed >= minContextWindow
    }

    static func formatCompact(_ count: Int64) -> String {
        if count >= 1_000_000 && count % 1_000_000 == 0 {
            return "\(count / 1_000_000)M"
        }
        if count >= 1_000 && count % 1_000 == 0 {
            return "\(count / 1_000)K"
        }
        return "\(count)"
    }
}

enum ProxyUrlValidator {
    static func isValid(_ raw: String) -> Bool {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return true }
        guard let components = URLComponents(string: trimmed),
              let scheme = components.scheme, !scheme.isEmpty,
              let host = components.host, !host.isEmpty
        else {
            return false
        }
        return true
    }
}

enum HeaderDraftValidator {
    enum ValidationResult: Equatable, Sendable {
        case valid([String: String])
        case invalid(String)
    }

    static func validate(_ rows: [HeaderDraftRow]) -> ValidationResult {
        var sanitized: [String: String] = [:]
        var seenLowerKeys: Set<String> = []

        for row in rows {
            let trimmedKey = row.key
                .replacingOccurrences(of: "\r", with: "")
                .replacingOccurrences(of: "\n", with: "")
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let trimmedValue = row.value
                .replacingOccurrences(of: "\r", with: "")
                .replacingOccurrences(of: "\n", with: "")
                .trimmingCharacters(in: .whitespacesAndNewlines)

            if trimmedKey.isEmpty && trimmedValue.isEmpty {
                continue
            }
            if trimmedKey.isEmpty {
                return .invalid(String(localized: "model_detail.error.header_key_required"))
            }
            if !LlmConfigSanitizer.shared.isValidHeaderName(name: trimmedKey) {
                return .invalid(String(localized: "model_detail.error.header_key_invalid"))
            }
            if !LlmConfigSanitizer.shared.isValidHeaderValue(value: trimmedValue) {
                return .invalid(String(localized: "model_detail.error.header_value_invalid"))
            }
            let lower = trimmedKey.lowercased()
            if !seenLowerKeys.insert(lower).inserted {
                return .invalid(String(localized: "model_detail.error.header_duplicate"))
            }
            sanitized[trimmedKey] = trimmedValue
        }

        return .valid(LlmConfigSanitizer.shared.sanitizeHeaders(raw: sanitized))
    }
}
