import SwiftUI

enum RootRoute: Hashable {
    case settings
    case modelConfigs
    case providerPicker
    case modelConfigDetail(ModelConfigDetailMode)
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
            HomeView(homeStore: homeStore, chatStore: container.chatStore)
                .navigationDestination(for: RootRoute.self) { route in
                    switch route {
                    case .settings:
                        SettingsView(
                            store: container.settingsStore,
                            onNavigate: { homeStore.send(.navigate($0)) }
                        )
                    case .modelConfigs:
                        ModelConfigsView(
                            store: container.modelSettingsStore,
                            onAddConfig: { homeStore.send(.navigate(.providerPicker)) },
                            onEditConfig: { configId in
                                homeStore.send(.navigate(.modelConfigDetail(.edit(configId: configId))))
                            }
                        )
                    case .providerPicker:
                        ProviderPickerView(
                            onSelectProvider: { presetId in
                                homeStore.send(.navigate(.modelConfigDetail(.create(presetId: presetId))))
                            }
                        )
                    case .modelConfigDetail(let mode):
                        ModelConfigDetailView(
                            mode: mode,
                            container: container,
                            onComplete: { action in
                                switch action {
                                case .saved(let createdNew):
                                    if createdNew {
                                        homeStore.send(.popToModelConfigs)
                                    } else {
                                        homeStore.send(.popLast)
                                    }
                                case .deleted, .discarded:
                                    homeStore.send(.popLast)
                                }
                            }
                        )
                        .id(mode)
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
