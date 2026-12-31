import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class ExecutionRulesSettingsStore {
    struct State: Equatable {
        var items: [ExecutionRuleItem] = []
        var isLoading: Bool = false
        var hasLoaded: Bool = false
        var isSaving: Bool = false
        var inlineError: String? = nil
    }

    private let runtime: ZafiroAppleRuntime
    private static let logTag = "niki914_zafiro_ExecutionRulesSettingsStore"

    private(set) var state = State()

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func rule(id: String) -> ExecutionRuleItem? {
        state.items.first(where: { $0.id == id })
    }

    func dismissError() {
        state.inlineError = nil
    }

    func load() async {
        guard !state.isLoading else { return }
        state.isLoading = true
        state.inlineError = nil
        do {
            let loaded = try await runtime.settings.loadExecutionRules()
                .map(ExecutionRuleItem.init(runtime:))
            state.items = loaded
            state.hasLoaded = true
            state.isLoading = false
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "load failed: \(error.localizedDescription)"
            )
            state.isLoading = false
            state.inlineError = formatError(
                genericKey: "execution_rules.error.load_failed_generic",
                detailedKey: "execution_rules.error.load_failed",
                error: error
            )
        }
    }

    func createRule(
        name: String,
        enabledMode: ExecutionRuleEnabledMode,
        patterns: [String]
    ) async -> Bool {
        let rule = ExecutionRuleItem(
            id: ExecutionRuleValidation.newRuleId(),
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            enabledMode: enabledMode,
            patterns: patterns
        )
        state.isSaving = true
        state.inlineError = nil

        do {
            let savedItems = try await Self.mutateRules(using: runtime) { base in
                base + [rule]
            }
            state.items = savedItems
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "createRule succeeded id=\(rule.id)"
            )
            return true
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "createRule failed: \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "execution_rules.error.save_failed_generic",
                detailedKey: "execution_rules.error.save_failed",
                error: error
            )
            return false
        }
    }

    func updateRule(
        id: String,
        name: String,
        enabledMode: ExecutionRuleEnabledMode,
        patterns: [String]
    ) async -> Bool {
        let updatedRule = ExecutionRuleItem(
            id: id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            enabledMode: enabledMode,
            patterns: patterns
        )
        state.isSaving = true
        state.inlineError = nil

        do {
            let savedItems = try await Self.mutateRules(using: runtime) { base in
                var next = base
                if let index = next.firstIndex(where: { $0.id == id }) {
                    next[index] = updatedRule
                } else {
                    next.append(updatedRule)
                }
                return next
            }
            state.items = savedItems
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "updateRule succeeded id=\(id)"
            )
            return true
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "updateRule failed id=\(id): \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "execution_rules.error.save_failed_generic",
                detailedKey: "execution_rules.error.save_failed",
                error: error
            )
            return false
        }
    }

    func deleteRule(id: String) async -> Bool {
        state.isSaving = true
        state.inlineError = nil

        do {
            let savedItems = try await Self.mutateRules(using: runtime) { base in
                base.filter { $0.id != id }
            }
            state.items = savedItems
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "deleteRule succeeded id=\(id)"
            )
            return true
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "deleteRule failed id=\(id): \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "execution_rules.error.delete_failed_generic",
                detailedKey: "execution_rules.error.delete_failed",
                error: error
            )
            return false
        }
    }

    private nonisolated static func mutateRules(
        using runtime: ZafiroAppleRuntime,
        transform: @Sendable ([ExecutionRuleItem]) -> [ExecutionRuleItem]
    ) async throws -> [ExecutionRuleItem] {
        let base = try await runtime.settings.loadExecutionRules()
            .map(ExecutionRuleItem.init(runtime:))
        let updated = transform(base)
        let saved = try await runtime.settings.saveExecutionRules(
            rules: updated.map { $0.toRuntimeModel() }
        )
        return saved.map(ExecutionRuleItem.init(runtime:))
    }

    private func formatError(
        genericKey: String.LocalizationValue,
        detailedKey: String.LocalizationValue,
        error: Error
    ) -> String {
        let message = error.localizedDescription.trimmingCharacters(in: .whitespacesAndNewlines)
        if message.isEmpty {
            return String(localized: genericKey)
        }
        return String(format: String(localized: detailedKey), message)
    }
}
