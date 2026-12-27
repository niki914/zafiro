import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class MaskingRulesSettingsStore {
    struct State: Equatable {
        var items: [MaskingRuleItem] = []
        var isLoading: Bool = false
        var hasLoaded: Bool = false
        var isSaving: Bool = false
        var inlineError: String? = nil
        var pendingDeleteRuleId: String? = nil

        var pendingDeleteRule: MaskingRuleItem? {
            guard let pendingDeleteRuleId else { return nil }
            return items.first(where: { $0.id == pendingDeleteRuleId })
        }
    }

    private let runtime: ZafiroAppleRuntime
    private static let logTag = "niki914_zafiro_MaskingRulesSettingsStore"

    private(set) var state = State()

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func rule(id: String) -> MaskingRuleItem? {
        state.items.first(where: { $0.id == id })
    }

    func dismissError() {
        state.inlineError = nil
    }

    func requestDelete(ruleId: String) {
        guard state.items.contains(where: { $0.id == ruleId }) else { return }
        state.pendingDeleteRuleId = ruleId
        state.inlineError = nil
    }

    func cancelDelete() {
        state.pendingDeleteRuleId = nil
    }

    func confirmDelete() async -> Bool {
        guard let ruleId = state.pendingDeleteRuleId else { return false }
        state.pendingDeleteRuleId = nil
        return await deleteRule(id: ruleId)
    }

    func load() async {
        guard !state.isLoading else { return }
        state.isLoading = true
        state.inlineError = nil
        do {
            let loaded = try await runtime.settings.loadMaskingRules().map(MaskingRuleItem.init(runtime:))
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
                genericKey: "masking_rules.error.load_failed_generic",
                detailedKey: "masking_rules.error.load_failed",
                error: error
            )
        }
    }

    func setRuleEnabled(id: String, enabled: Bool) async {
        guard let index = state.items.firstIndex(where: { $0.id == id }) else { return }
        let previousItems = state.items
        let current = state.items[index]
        guard current.enabled != enabled else { return }

        state.items[index] = MaskingRuleItem(
            id: current.id,
            name: current.name,
            enabled: enabled,
            kind: current.kind,
            patterns: current.patterns
        )
        state.isSaving = true
        state.inlineError = nil

        do {
            let itemsSnapshot = state.items
            let savedItems = try await Self.saveRuleItems(itemsSnapshot, using: runtime)
            state.items = savedItems
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "setRuleEnabled id=\(id) enabled=\(enabled)"
            )
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "setRuleEnabled failed id=\(id): \(error.localizedDescription)"
            )
            state.items = previousItems
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "masking_rules.error.save_failed_generic",
                detailedKey: "masking_rules.error.save_failed",
                error: error
            )
        }
    }

    func createRule(
        name: String,
        enabled: Bool,
        kind: String,
        patterns: [String]
    ) async -> Bool {
        let rule = MaskingRuleItem(
            id: MaskingRuleValidation.newRuleId(),
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            enabled: enabled,
            kind: kind.trimmingCharacters(in: .whitespacesAndNewlines),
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
                genericKey: "masking_rules.error.save_failed_generic",
                detailedKey: "masking_rules.error.save_failed",
                error: error
            )
            return false
        }
    }

    func updateRule(
        id: String,
        name: String,
        enabled: Bool,
        kind: String,
        patterns: [String]
    ) async -> Bool {
        let updatedRule = MaskingRuleItem(
            id: id,
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            enabled: enabled,
            kind: kind.trimmingCharacters(in: .whitespacesAndNewlines),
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
                genericKey: "masking_rules.error.save_failed_generic",
                detailedKey: "masking_rules.error.save_failed",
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
                genericKey: "masking_rules.error.delete_failed_generic",
                detailedKey: "masking_rules.error.delete_failed",
                error: error
            )
            return false
        }
    }

    private nonisolated static func saveRuleItems(
        _ items: [MaskingRuleItem],
        using runtime: ZafiroAppleRuntime
    ) async throws -> [MaskingRuleItem] {
        let saved = try await runtime.settings.saveMaskingRules(
            rules: items.map { $0.toRuntimeModel() }
        )
        return saved.map(MaskingRuleItem.init(runtime:))
    }

    private nonisolated static func mutateRules(
        using runtime: ZafiroAppleRuntime,
        transform: @Sendable ([MaskingRuleItem]) -> [MaskingRuleItem]
    ) async throws -> [MaskingRuleItem] {
        let base = try await runtime.settings.loadMaskingRules().map(MaskingRuleItem.init(runtime:))
        let updated = transform(base)
        let saved = try await runtime.settings.saveMaskingRules(
            rules: updated.map { $0.toRuntimeModel() }
        )
        return saved.map(MaskingRuleItem.init(runtime:))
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
