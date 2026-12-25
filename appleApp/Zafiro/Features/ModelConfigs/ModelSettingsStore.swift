import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class ModelSettingsStore {
    struct State: Equatable {
        var configs: [ModelConfigSummary] = []
        var activeConfigId: String? = nil
        var globalPrompt: String = ""
        var isSavingGlobalPrompt: Bool = false
        var pendingDeleteConfigId: String? = nil
        var hasLoaded: Bool = false
        var isLoading: Bool = false
        var errorMessage: String? = nil

        var pendingDeleteConfig: ModelConfigSummary? {
            guard let id = pendingDeleteConfigId else { return nil }
            return configs.first { $0.id == id }
        }
    }

    enum Intent {
        case onAppear
        case refresh
        case activateConfig(String)
        case requestDeleteConfig(String)
        case cancelDeleteConfig
        case confirmDeleteConfig
        case dismissError
    }

    private let runtime: ZafiroAppleRuntime
    private let onConfigsChanged: () -> Void
    private(set) var state = State()

    init(
        runtime: ZafiroAppleRuntime,
        onConfigsChanged: @escaping () -> Void
    ) {
        self.runtime = runtime
        self.onConfigsChanged = onConfigsChanged
    }

    func send(_ intent: Intent) {
        switch intent {
        case .onAppear, .refresh:
            Task { [weak self] in
                await self?.loadConfigs()
            }
        case .activateConfig(let configId):
            Task { [weak self] in
                await self?.activateConfig(configId)
            }
        case .requestDeleteConfig(let configId):
            guard configId != state.activeConfigId else { return }
            state.pendingDeleteConfigId = configId
        case .cancelDeleteConfig:
            state.pendingDeleteConfigId = nil
        case .confirmDeleteConfig:
            guard let configId = state.pendingDeleteConfigId else { return }
            state.pendingDeleteConfigId = nil
            Task { [weak self] in
                await self?.deleteConfig(configId)
            }
        case .dismissError:
            state.errorMessage = nil
        }
    }

    func loadIfNeeded() async {
        guard !state.hasLoaded && !state.isLoading else { return }
        await loadConfigs()
    }

    func refresh() async {
        await loadConfigs()
    }

    func saveGlobalPrompt(_ rawPrompt: String) async -> Bool {
        guard !state.isSavingGlobalPrompt else { return false }
        state.isSavingGlobalPrompt = true
        defer { state.isSavingGlobalPrompt = false }

        do {
            let current = try await runtime.settings.loadLlmConfigs()
            let trimmedPrompt = rawPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
            let updatedDoc = LlmConfigsDocument(
                activeId: current.activeId,
                prompt: trimmedPrompt,
                envContext: current.envContext,
                configs: current.configs
            )
            let saved = try await runtime.settings.saveLlmConfigs(document: updatedDoc)
            apply(document: saved)
            onConfigsChanged()
            return true
        } catch {
            let message = error.localizedDescription
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_ModelSettingsStore",
                message: "Failed to save global prompt: \(message)"
            )
            state.errorMessage = message
            return false
        }
    }

    private func loadConfigs() async {
        state.isLoading = true
        defer { state.isLoading = false }

        do {
            let document = try await runtime.settings.loadLlmConfigs()
            apply(document: document)
            state.hasLoaded = true
        } catch {
            let message = error.localizedDescription
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_ModelSettingsStore",
                message: "Failed to load LLM configs: \(message)"
            )
            state.errorMessage = message
        }
    }

    private func activateConfig(_ configId: String) async {
        guard configId != state.activeConfigId else { return }
        do {
            let updated = try await runtime.settings.setActiveLlmConfig(configId: configId)
            apply(document: updated)
            onConfigsChanged()
        } catch {
            let message = error.localizedDescription
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_ModelSettingsStore",
                message: "Failed to activate config id=\(configId): \(message)"
            )
            state.errorMessage = message
        }
    }

    private func deleteConfig(_ configId: String) async {
        guard configId != state.activeConfigId else { return }
        do {
            let updated = try await runtime.settings.deleteLlmConfig(configId: configId)
            apply(document: updated)
            onConfigsChanged()
        } catch {
            let message = error.localizedDescription
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_ModelSettingsStore",
                message: "Failed to delete config id=\(configId): \(message)"
            )
            state.errorMessage = message
        }
    }

    private func apply(document: LlmConfigsDocument) {
        let activeId = document.activeId
        let sorted = document.configs.sorted { lhs, rhs in
            if lhs.createdAt != rhs.createdAt {
                return lhs.createdAt < rhs.createdAt
            }
            return lhs.id < rhs.id
        }
        state.configs = sorted.map { config in
            ModelConfigSummary(
                id: config.id,
                name: config.name,
                provider: config.provider,
                model: config.model,
                protocolId: config.protocol,
                isActive: config.id == activeId
            )
        }
        state.activeConfigId = activeId
        state.globalPrompt = document.prompt
        state.errorMessage = nil
    }
}
