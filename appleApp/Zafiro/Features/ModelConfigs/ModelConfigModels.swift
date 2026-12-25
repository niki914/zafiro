import Foundation
import SwiftUI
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

    var iconAssetName: String {
        "Provider_\(id)"
    }

    var tintIcon: Bool {
        switch id {
        case "anthropic", "openai", "openrouter", "deepseek", "siliconflow", "opencode", "command-code":
            return true
        default:
            return false
        }
    }

    func badgeColors(for colorScheme: ColorScheme) -> (background: Color, foreground: Color?) {
        let isDark = colorScheme == .dark
        switch id {
        case "anthropic":
            return (
                background: Color(red: 0xD9 / 255.0, green: 0x77 / 255.0, blue: 0x57 / 255.0),
                foreground: Color(red: 0xFA / 255.0, green: 0xF9 / 255.0, blue: 0xF5 / 255.0)
            )
        case "openai", "opencode", "command-code":
            return (
                background: isDark ? .white : .black,
                foreground: isDark ? .black : .white
            )
        case "openrouter":
            return (
                background: isDark ? .white : .black,
                foreground: isDark
                    ? Color(red: 0x76 / 255.0, green: 0x24 / 255.0, blue: 0xF4 / 255.0)
                    : Color(red: 0xC8 / 255.0, green: 0xFF / 255.0, blue: 0x01 / 255.0)
            )
        case "deepseek":
            return (
                background: Color(red: 0x39 / 255.0, green: 0x64 / 255.0, blue: 0xFE / 255.0),
                foreground: .white
            )
        case "siliconflow":
            return (
                background: Color(red: 0x6E / 255.0, green: 0x29 / 255.0, blue: 0xF6 / 255.0),
                foreground: .white
            )
        default:
            return (
                background: Color.primary.opacity(0.06),
                foreground: nil
            )
        }
    }

    var summaryLocalizationKey: String? {
        switch id {
        case "anthropic", "openai":
            return "provider_picker.official_and_relay_summary"
        default:
            return nil
        }
    }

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
    // DeepSeek shares openai-chat-completions; excluded from new selections while kept valid for legacy stored configs.
    static var selectableCases: [LlmProtocol] {
        [
            .openAiChatCompletions,
            .googleOpenAi,
            .openAiResponses,
            .anthropicMessages,
        ]
    }

    static var orderedCases: [LlmProtocol] {
        selectableCases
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
    let headers: [String: String]
    let headersInputFallback: String
    let prompt: String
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

enum HeadersJsonCodec {
    enum ParseResult: Equatable, Sendable {
        case valid([String: String])
        case invalid(String)
    }

    static func parse(_ input: String) -> ParseResult {
        if input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return .valid([:])
        }
        guard let data = input.data(using: .utf8),
              let rawObject = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
        else {
            return .invalid(String(localized: "model_detail.error.headers_invalid_json"))
        }
        guard let dictionary = rawObject as? [String: Any] else {
            return .invalid(String(localized: "model_detail.error.headers_not_object"))
        }

        var headers: [String: String] = [:]
        for (rawKey, rawValue) in dictionary {
            let trimmedKey = rawKey.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmedKey.isEmpty {
                return .invalid(String(localized: "model_detail.error.headers_empty_key"))
            }
            guard let stringValue = rawValue as? String else {
                return .invalid(String(localized: "model_detail.error.headers_non_string"))
            }
            let trimmedValue = stringValue.trimmingCharacters(in: .whitespacesAndNewlines)
            if !LlmConfigSanitizer.shared.isValidHeaderName(name: trimmedKey) ||
                !LlmConfigSanitizer.shared.isValidHeaderValue(value: trimmedValue)
            {
                return .invalid(String(localized: "model_detail.error.headers_invalid_chars"))
            }
            headers[trimmedKey] = trimmedValue
        }

        return .valid(LlmConfigSanitizer.shared.sanitizeHeaders(raw: headers))
    }

    static func format(_ headers: [String: String]) -> String {
        guard !headers.isEmpty else { return "" }
        let sortedEntries = headers.sorted { $0.key < $1.key }
        var lines: [String] = ["{"]
        for (index, entry) in sortedEntries.enumerated() {
            let suffix = index < sortedEntries.count - 1 ? "," : ""
            lines.append("  \(encodeJSONString(entry.key)): \(encodeJSONString(entry.value))\(suffix)")
        }
        lines.append("}")
        return lines.joined(separator: "\n")
    }

    private static func encodeJSONString(_ value: String) -> String {
        if let data = try? JSONSerialization.data(withJSONObject: [value], options: [.withoutEscapingSlashes]),
           let arrayString = String(data: data, encoding: .utf8),
           arrayString.count >= 2
        {
            return String(arrayString.dropFirst().dropLast())
        }
        let escaped = value
            .replacingOccurrences(of: "\\", with: "\\\\")
            .replacingOccurrences(of: "\"", with: "\\\"")
            .replacingOccurrences(of: "\n", with: "\\n")
            .replacingOccurrences(of: "\r", with: "\\r")
            .replacingOccurrences(of: "\t", with: "\\t")
        return "\"\(escaped)\""
    }
}

extension View {
    @ViewBuilder
    func modelConfigSoftTopScrollEdge() -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            self.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            self
        }
    }
}
