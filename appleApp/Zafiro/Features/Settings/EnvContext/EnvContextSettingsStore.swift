import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class EnvContextSettingsStore {
    struct State: Equatable {
        var enabled: Bool = false
        var includeDate: Bool = false
        var includeTime: Bool = false
        var includeDevice: Bool = false
        var variables: [EnvContextVariableItem] = []
        var isLoading: Bool = false
        var hasLoaded: Bool = false
        var isSaving: Bool = false
        var inlineError: String? = nil
        var pendingDeleteKey: String? = nil
    }

    private let runtime: ZafiroAppleRuntime
    private static let logTag = "niki914_zafiro_EnvContextSettingsStore"

    private(set) var state = State()

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func variable(key: String) -> EnvContextVariableItem? {
        state.variables.first(where: { $0.key == key })
    }

    func dismissError() {
        state.inlineError = nil
    }

    func requestDelete(key: String) {
        guard state.variables.contains(where: { $0.key == key }) else { return }
        state.pendingDeleteKey = key
        state.inlineError = nil
    }

    func cancelDelete() {
        state.pendingDeleteKey = nil
    }

    func confirmDelete() async -> Bool {
        guard let key = state.pendingDeleteKey else { return false }
        state.pendingDeleteKey = nil
        return await deleteVariable(key: key)
    }

    func load() async {
        guard !state.isLoading else { return }
        state.isLoading = true
        state.inlineError = nil
        do {
            let config = try await runtime.settings.loadLlmConfigs().envContext
            apply(config: config)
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
                genericKey: "env_context.error.load_failed_generic",
                detailedKey: "env_context.error.load_failed",
                error: error
            )
        }
    }

    func setMasterEnabled(_ enabled: Bool) async {
        guard state.enabled != enabled else { return }
        let previous = state.enabled
        state.enabled = enabled
        state.isSaving = true
        state.inlineError = nil

        do {
            let base = try await runtime.settings.loadLlmConfigs().envContext
            let next = RuntimeEnvContextConfig(
                enabled: enabled,
                keys: base.keys,
                variables: base.variables
            )
            let updated = try await runtime.settings.saveEnvContext(config: next)
            apply(config: updated.envContext)
            state.hasLoaded = true
            state.isSaving = false
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "setMasterEnabled failed: \(error.localizedDescription)"
            )
            state.enabled = previous
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "env_context.error.save_failed_generic",
                detailedKey: "env_context.error.save_failed",
                error: error
            )
        }
    }

    func setIncludeDate(_ enabled: Bool) async {
        await setKeyEnabled(RuntimeEnvContextConfig.companion.KEY_DATE, enabled: enabled)
    }

    func setIncludeTime(_ enabled: Bool) async {
        await setKeyEnabled(RuntimeEnvContextConfig.companion.KEY_TIME, enabled: enabled)
    }

    func setIncludeDevice(_ enabled: Bool) async {
        await setKeyEnabled(RuntimeEnvContextConfig.companion.KEY_DEVICE, enabled: enabled)
    }

    func setVariableEnabled(key: String, enabled: Bool) async {
        await setKeyEnabled(key, enabled: enabled)
    }

    func createVariable(key: String, value: String, enabled: Bool) async -> Bool {
        await saveVariable(previousKey: nil, key: key, value: value, enabled: enabled)
    }

    func updateVariable(
        previousKey: String,
        key: String,
        value: String,
        enabled: Bool
    ) async -> Bool {
        await saveVariable(previousKey: previousKey, key: key, value: value, enabled: enabled)
    }

    func deleteVariable(key: String) async -> Bool {
        state.isSaving = true
        state.inlineError = nil

        do {
            let base = try await runtime.settings.loadLlmConfigs().envContext
            var nextVariables = base.variables
            nextVariables.removeValue(forKey: key)
            var nextKeys = base.keys
            nextKeys.remove(key)

            let next = RuntimeEnvContextConfig(
                enabled: base.enabled,
                keys: nextKeys,
                variables: nextVariables
            )
            let updated = try await runtime.settings.saveEnvContext(config: next)
            apply(config: updated.envContext)
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "deleteVariable succeeded key=\(key)"
            )
            return true
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "deleteVariable failed key=\(key): \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "env_context.error.delete_failed_generic",
                detailedKey: "env_context.error.delete_failed",
                error: error
            )
            return false
        }
    }

    private func setKeyEnabled(_ key: String, enabled: Bool) async {
        let previousEnabled = currentKeyEnabled(key)
        applyLocalKeyToggle(key, enabled: enabled)
        state.isSaving = true
        state.inlineError = nil

        do {
            let base = try await runtime.settings.loadLlmConfigs().envContext
            var nextKeys = base.keys
            if enabled {
                nextKeys.insert(key)
            } else {
                nextKeys.remove(key)
            }
            let next = RuntimeEnvContextConfig(
                enabled: base.enabled,
                keys: nextKeys,
                variables: base.variables
            )
            let updated = try await runtime.settings.saveEnvContext(config: next)
            apply(config: updated.envContext)
            state.hasLoaded = true
            state.isSaving = false
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "setKeyEnabled failed key=\(key): \(error.localizedDescription)"
            )
            applyLocalKeyToggle(key, enabled: previousEnabled)
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "env_context.error.save_failed_generic",
                detailedKey: "env_context.error.save_failed",
                error: error
            )
        }
    }

    private func saveVariable(
        previousKey: String?,
        key: String,
        value: String,
        enabled: Bool
    ) async -> Bool {
        let normalizedKey = key.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedValue = value.trimmingCharacters(in: .whitespacesAndNewlines)

        state.isSaving = true
        state.inlineError = nil

        do {
            let base = try await runtime.settings.loadLlmConfigs().envContext
            var nextVariables = base.variables
            var nextKeys = base.keys

            if let previousKey, previousKey != normalizedKey {
                nextVariables.removeValue(forKey: previousKey)
                nextKeys.remove(previousKey)
            }

            nextVariables[normalizedKey] = normalizedValue
            if enabled {
                nextKeys.insert(normalizedKey)
            } else {
                nextKeys.remove(normalizedKey)
            }

            let next = RuntimeEnvContextConfig(
                enabled: base.enabled,
                keys: nextKeys,
                variables: nextVariables
            )
            let updated = try await runtime.settings.saveEnvContext(config: next)
            apply(config: updated.envContext)
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "saveVariable succeeded key=\(normalizedKey)"
            )
            return true
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "saveVariable failed key=\(normalizedKey): \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "env_context.error.save_failed_generic",
                detailedKey: "env_context.error.save_failed",
                error: error
            )
            return false
        }
    }

    private func apply(config: RuntimeEnvContextConfig) {
        let keys = config.keys
        state.enabled = config.enabled
        state.includeDate = keys.contains(RuntimeEnvContextConfig.companion.KEY_DATE)
        state.includeTime = keys.contains(RuntimeEnvContextConfig.companion.KEY_TIME)
        state.includeDevice = keys.contains(RuntimeEnvContextConfig.companion.KEY_DEVICE)
        state.variables = config.variables
            .map { key, value in
                EnvContextVariableItem(
                    key: key,
                    value: value,
                    enabled: keys.contains(key)
                )
            }
            .sorted { $0.key.localizedCaseInsensitiveCompare($1.key) == .orderedAscending }
    }

    private func currentKeyEnabled(_ key: String) -> Bool {
        if key == RuntimeEnvContextConfig.companion.KEY_DATE {
            return state.includeDate
        } else if key == RuntimeEnvContextConfig.companion.KEY_TIME {
            return state.includeTime
        } else if key == RuntimeEnvContextConfig.companion.KEY_DEVICE {
            return state.includeDevice
        } else {
            return state.variables.first(where: { $0.key == key })?.enabled ?? false
        }
    }

    private func applyLocalKeyToggle(_ key: String, enabled: Bool) {
        if key == RuntimeEnvContextConfig.companion.KEY_DATE {
            state.includeDate = enabled
        } else if key == RuntimeEnvContextConfig.companion.KEY_TIME {
            state.includeTime = enabled
        } else if key == RuntimeEnvContextConfig.companion.KEY_DEVICE {
            state.includeDevice = enabled
        } else if let index = state.variables.firstIndex(where: { $0.key == key }) {
            let item = state.variables[index]
            state.variables[index] = EnvContextVariableItem(
                key: item.key,
                value: item.value,
                enabled: enabled
            )
        }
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
