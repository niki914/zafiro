import Foundation
@preconcurrency import ZafiroCore

enum MaskingRuleDetailMode: Hashable, Sendable {
    case create
    case edit(ruleId: String)
}

struct MaskingRuleItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let name: String
    let enabled: Bool
    let kind: String
    let patterns: [String]

    init(
        id: String,
        name: String,
        enabled: Bool = true,
        kind: String = "API_KEY",
        patterns: [String]
    ) {
        self.id = id
        self.name = name
        self.enabled = enabled
        self.kind = kind
        self.patterns = patterns
    }

    init(runtime: RuntimeMaskingRule) {
        self.init(
            id: runtime.id,
            name: runtime.name,
            enabled: runtime.enabled,
            kind: runtime.kind,
            patterns: runtime.patterns
        )
    }

    func toRuntimeModel() -> RuntimeMaskingRule {
        RuntimeMaskingRule(
            id: id,
            name: name,
            enabled: enabled,
            kind: kind,
            patterns: patterns
        )
    }
}

enum MaskingRuleValidation {
    static func normalizePatterns(_ input: String) -> [String] {
        input
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    static func isValidKind(_ rawKind: String) -> Bool {
        let trimmed = rawKind.trimmingCharacters(in: .whitespacesAndNewlines)
        return RuntimeMaskingRule.companion.isValidKind(kind: trimmed)
    }

    static func newRuleId() -> String {
        "masking-\(UUID().uuidString.lowercased())"
    }
}
