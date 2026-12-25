import SwiftUI

enum RootRoute: Hashable {
    case settings
    case modelConfigs
    case logs
    case logDetail(fileName: String)
}

struct RootShellView: View {
    let container: AppContainer

    var body: some View {
        let homeStore = container.homeStore

        NavigationStack(
            path: Binding(
                get: { homeStore.state.navigationPath },
                set: { homeStore.send(.setNavigationPath($0)) }
            )
        ) {
            HomeView(store: homeStore)
                .navigationDestination(for: RootRoute.self) { route in
                    switch route {
                    case .settings:
                        SettingsView(
                            store: container.settingsStore,
                            onNavigate: { homeStore.send(.navigate($0)) }
                        )
                    case .modelConfigs:
                        ModelConfigsPlaceholderView(store: container.settingsStore)
                    case .logs:
                        LogsView(
                            store: container.logsStore,
                            onOpenFile: { fileName in
                                homeStore.send(.navigate(.logDetail(fileName: fileName)))
                            }
                        )
                    case .logDetail(let fileName):
                        LogDetailView(
                            fileName: fileName,
                            store: container.logsStore
                        )
                    }
                }
        }
        .sheet(
            isPresented: Binding(
                get: { homeStore.state.isConversationsDrawerPresented },
                set: { isPresented in
                    homeStore.send(isPresented ? .openConversationsDrawer : .dismissConversationsDrawer)
                }
            )
        ) {
            ConversationsDrawerView(
                onClose: { homeStore.send(.dismissConversationsDrawer) }
            )
            .presentationDetents([.large])
            .presentationDragIndicator(.visible)
        }
    }
}
