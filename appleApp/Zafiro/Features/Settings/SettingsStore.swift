import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class SettingsStore {
    struct State: Equatable {
        var activeModel: ModelConfigSummary? = nil
        var savedConfigs: [ModelConfigSummary] = []
        var dataDir: String
        var logsDir: String
        var isLoading: Bool = false
    }

    enum Intent {
        case onAppear
        case refresh
    }

    private let runtime: ZafiroAppleRuntime
    private(set) var state: State

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
        self.state = State(
            dataDir: runtime.paths.dataDir,
            logsDir: runtime.paths.logsDir
        )
    }

    func send(_ intent: Intent) {
        switch intent {
        case .onAppear, .refresh:
            Task { [weak self] in
                await self?.loadSettingsSummary()
            }
        }
    }

    private func loadSettingsSummary() async {
        state.isLoading = true
        defer { state.isLoading = false }

        do {
            let document = try await runtime.settings.loadLlmConfigs()
            let activeId = document.activeId
            let summaries = document.configs.map { config in
                ModelConfigSummary(
                    id: config.id,
                    name: config.name,
                    provider: config.provider,
                    model: config.model,
                    protocolId: config.protocol,
                    isActive: config.id == activeId
                )
            }
            state.savedConfigs = summaries
            state.activeModel = summaries.first(where: \.isActive)
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_SettingsStore",
                message: "Failed to load settings summary: \(error.localizedDescription)"
            )
        }
    }
}
