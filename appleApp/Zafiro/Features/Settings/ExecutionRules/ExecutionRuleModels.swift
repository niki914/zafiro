import Foundation
@preconcurrency import ZafiroCore

enum ExecutionRuleDetailMode: Hashable, Sendable {
    case create
    case edit(ruleId: String)
}

enum ExecutionRuleEnabledMode: String, CaseIterable, Identifiable, Hashable, Sendable {
    case always = "ALWAYS"
    case lockedOnly = "LOCKED_ONLY"
    case disabled = "DISABLED"
    case confirm = "CONFIRM"

    var id: String { rawValue }

    var titleKey: String {
        switch self {
        case .always:
            return "execution_rules.mode.always"
        case .lockedOnly:
            return "execution_rules.mode.locked_only"
        case .disabled:
            return "execution_rules.mode.disabled"
        case .confirm:
            return "execution_rules.mode.confirm"
        }
    }

    init(runtime: RuntimeExecutionRuleEnabledMode) {
        switch runtime {
        case .always:
            self = .always
        case .lockedOnly:
            self = .lockedOnly
        case .disabled:
            self = .disabled
        case .confirm:
            self = .confirm
        }
    }

    func toRuntimeModel() -> RuntimeExecutionRuleEnabledMode {
        switch self {
        case .always:
            return .always
        case .lockedOnly:
            return .lockedOnly
        case .disabled:
            return .disabled
        case .confirm:
            return .confirm
        }
    }
}

struct ExecutionRuleItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let name: String
    let enabledMode: ExecutionRuleEnabledMode
    let patterns: [String]

    init(
        id: String,
        name: String,
        enabledMode: ExecutionRuleEnabledMode = .always,
        patterns: [String]
    ) {
        self.id = id
        self.name = name
        self.enabledMode = enabledMode
        self.patterns = patterns
    }

    init(runtime: RuntimeExecutionRule) {
        self.init(
            id: runtime.id,
            name: runtime.name,
            enabledMode: ExecutionRuleEnabledMode(runtime: runtime.enabledMode),
            patterns: runtime.patterns
        )
    }

    func toRuntimeModel() -> RuntimeExecutionRule {
        RuntimeExecutionRule(
            id: id,
            name: name,
            enabledMode: enabledMode.toRuntimeModel(),
            patterns: patterns
        )
    }
}

enum ExecutionRuleValidation {
    static func normalizePatterns(_ input: String) -> [String] {
        input
            .components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
    }

    static func newRuleId() -> String {
        "execution-\(UUID().uuidString.lowercased())"
    }
}
