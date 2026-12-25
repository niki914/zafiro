import Foundation
import Observation

@MainActor
@Observable
final class HomeStore {
    struct State: Equatable {
        var navigationPath: [RootRoute] = []
        var isConversationsDrawerPresented: Bool = false
    }

    enum Intent {
        case openConversationsDrawer
        case dismissConversationsDrawer
        case navigate(RootRoute)
        case setNavigationPath([RootRoute])
        case popLast
        case popToModelConfigs
    }

    private(set) var state = State()

    func send(_ intent: Intent) {
        switch intent {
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
}
