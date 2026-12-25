import SwiftUI

struct ModelConfigsPlaceholderView: View {
    let store: SettingsStore

    var body: some View {
        Group {
            if store.state.savedConfigs.isEmpty {
                ContentUnavailableView {
                    Label("model_configs.placeholder.empty_title", systemImage: "cpu")
                } description: {
                    Text("model_configs.placeholder.empty_body")
                }
            } else {
                List {
                    Section {
                        ForEach(store.state.savedConfigs) { config in
                            HStack {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(config.displayName)
                                        .font(.headline)
                                    if !config.subtitle.isEmpty {
                                        Text(config.subtitle)
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                }

                                Spacer()

                                if config.isActive {
                                    Text("model_configs.placeholder.active_badge")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.tint)
                                }
                            }
                        }
                    } footer: {
                        Text("model_configs.placeholder.footer")
                    }
                }
            }
        }
        .navigationTitle(Text("settings.model.title"))
        .task {
            store.send(.refresh)
        }
    }
}
