import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class HomeStore {
    struct State: Equatable {
        var navigationPath: [RootRoute] = []
        var isConversationsDrawerPresented: Bool = false
        var activeModel: ModelConfigSummary? = nil
        var savedConfigCount: Int = 0
        var isLoadingModelSummary: Bool = false
    }

    enum Intent {
        case onAppear
        case refreshActiveModel
        case openConversationsDrawer
        case dismissConversationsDrawer
        case navigate(RootRoute)
        case setNavigationPath([RootRoute])
        case popLast
        case popToModelConfigs
    }

    private let runtime: ZafiroAppleRuntime
    private(set) var state = State()

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func send(_ intent: Intent) {
        switch intent {
        case .onAppear, .refreshActiveModel:
            Task { [weak self] in
                await self?.loadActiveModelSummary()
            }
        case .openConversationsDrawer:
            state.isConversationsDrawerPresented = true
        case .dismissConversationsDrawer:
            state.isConversationsDrawerPresented = false
        case .navigate(let route):
            state.navigationPath.append(route)
        case .setNavigationPath(let path):
            state.navigationPath = path
        case .popLast:
            if !state.navigationPath.isEmpty {
                state.navigationPath.removeLast()
            }
        case .popToModelConfigs:
            if let index = state.navigationPath.lastIndex(of: .modelConfigs) {
                state.navigationPath = Array(state.navigationPath.prefix(through: index))
            } else if !state.navigationPath.isEmpty {
                state.navigationPath.removeLast()
            }
        }
    }

    private func loadActiveModelSummary() async {
        state.isLoadingModelSummary = true
        defer { state.isLoadingModelSummary = false }

        do {
            let document = try await runtime.settings.loadLlmConfigs()
            state.savedConfigCount = document.configs.count
            if let active = document.activeConfig() {
                state.activeModel = ModelConfigSummary(
                    id: active.id,
                    name: active.name,
                    provider: active.provider,
                    model: active.model,
                    protocolId: active.protocol,
                    isActive: true
                )
            } else {
                state.activeModel = nil
            }
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_HomeStore",
                message: "Failed to load active model summary: \(error.localizedDescription)"
            )
            state.activeModel = nil
        }
    }
}
