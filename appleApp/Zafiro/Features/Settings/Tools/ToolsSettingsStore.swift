import Foundation
import Observation
@preconcurrency import ZafiroCore

struct ToolSettingItem: Identifiable, Equatable, Sendable {
    var id: String { name }
    let name: String
    let description: String
    let enabled: Bool

    init(name: String, description: String, enabled: Bool) {
        self.name = name
        self.description = description
        self.enabled = enabled
    }

    init(runtime: RuntimeBuiltinToolSetting) {
        self.name = runtime.name
        self.description = runtime.description_
        self.enabled = runtime.enabled
    }
}

@MainActor
@Observable
final class ToolsSettingsStore {
    nonisolated static let devToolsMemberOrder: [String] = ["execute_js"]
    private nonisolated static let devToolsMemberSet: Set<String> = Set(devToolsMemberOrder)

    struct State: Equatable {
        var items: [ToolSettingItem] = []
        var isLoading: Bool = false
        var hasLoaded: Bool = false
        var isSaving: Bool = false
        var inlineError: String? = nil

        var codemodeItem: ToolSettingItem? {
            items.first { $0.name == "codemode" }
        }

        var devToolsItems: [ToolSettingItem] {
            let byName = Dictionary(uniqueKeysWithValues: items.map { ($0.name, $0) })
            return ToolsSettingsStore.devToolsMemberOrder.compactMap { byName[$0] }
        }

        var standaloneItems: [ToolSettingItem] {
            items
                .filter { $0.name != "codemode" && !ToolsSettingsStore.devToolsMemberSet.contains($0.name) }
                .sorted { $0.name < $1.name }
        }
    }

    private let runtime: ZafiroAppleRuntime
    private static let logTag = "niki914_zafiro_ToolsSettingsStore"

    private(set) var state = State()

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func dismissError() {
        state.inlineError = nil
    }

    func load() async {
        guard !state.isLoading else { return }
        state.isLoading = true
        state.inlineError = nil
        do {
            let loaded = sortTools(
                try await runtime.settings.loadBuiltinTools()
                    .map(ToolSettingItem.init(runtime:))
            )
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
                genericKey: "tools.error.load_failed_generic",
                detailedKey: "tools.error.load_failed",
                error: error
            )
        }
    }

    func setToolEnabled(name: String, enabled: Bool) async {
        guard let index = state.items.firstIndex(where: { $0.name == name }) else { return }
        let previousItems = state.items
        let current = state.items[index]
        guard current.enabled != enabled else { return }

        state.items[index] = ToolSettingItem(
            name: current.name,
            description: current.description,
            enabled: enabled
        )
        state.isSaving = true
        state.inlineError = nil

        do {
            let updated = sortTools(
                try await runtime.settings.setBuiltinToolEnabled(
                    name: name,
                    enabled: enabled
                )
                .map(ToolSettingItem.init(runtime:))
            )
            state.items = updated
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "setToolEnabled name=\(name) enabled=\(enabled)"
            )
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "setToolEnabled failed name=\(name): \(error.localizedDescription)"
            )
            state.items = previousItems
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "tools.error.save_failed_generic",
                detailedKey: "tools.error.save_failed",
                error: error
            )
        }
    }

    private func sortTools(_ items: [ToolSettingItem]) -> [ToolSettingItem] {
        let codemode = items.filter { $0.name == "codemode" }
        let others = items
            .filter { $0.name != "codemode" }
            .sorted { $0.name < $1.name }
        return codemode + others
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
