import SwiftUI

struct ModelConfigsView: View {
    let store: ModelSettingsStore
    let onAddConfig: () -> Void
    let onEditConfig: (String) -> Void

    init(
        store: ModelSettingsStore,
        onAddConfig: @escaping () -> Void,
        onEditConfig: @escaping (String) -> Void
    ) {
        self.store = store
        self.onAddConfig = onAddConfig
        self.onEditConfig = onEditConfig
    }

    var body: some View {
        List {
            if let errorMessage = store.state.errorMessage {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(.orange)
                        Text(errorMessage)
                            .font(.subheadline)
                        Spacer()
                        Button {
                            store.send(.dismissError)
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            Section {
                NavigationLink(value: RootRoute.globalPromptEditor) {
                    Text("model_configs.global_prompt.title")
                }
            }

            Section("model_configs.section.saved") {
                if store.state.configs.isEmpty {
                    ContentUnavailableView {
                        Label("model_configs.empty.title", systemImage: "cpu")
                    } description: {
                        Text("model_configs.empty.body")
                    } actions: {
                        Button("model_configs.action.add") {
                            onAddConfig()
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
                } else {
                    ForEach(store.state.configs) { config in
                        configRow(config)
                    }
                }
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        #else
        .listStyle(.inset)
        #endif
        .refreshable {
            await store.refresh()
        }
        .navigationTitle(Text("settings.model.title"))
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
        .modelConfigSoftTopScrollEdge()
        .toolbar {
            ToolbarItem(placement: trailingToolbarPlacement) {
                Button {
                    onAddConfig()
                } label: {
                    Label("model_configs.action.add", systemImage: "plus")
                }
            }
        }
        .alert(
            Text("model_configs.delete_confirm.title"),
            isPresented: Binding(
                get: { store.state.pendingDeleteConfigId != nil },
                set: { presented in
                    if !presented {
                        store.send(.cancelDeleteConfig)
                    }
                }
            )
        ) {
            Button("common.delete", role: .destructive) {
                store.send(.confirmDeleteConfig)
            }
            Button("common.cancel", role: .cancel) {
                store.send(.cancelDeleteConfig)
            }
        } message: {
            if let target = store.state.pendingDeleteConfig {
                Text("model_configs.delete_confirm.message \(target.displayName)")
            } else {
                Text("model_configs.delete_confirm.message_generic")
            }
        }
        .task {
            store.send(.onAppear)
        }
    }

    @ViewBuilder
    private func configRow(_ config: ModelConfigSummary) -> some View {
        let modelId = config.model.trimmingCharacters(in: .whitespacesAndNewlines)

        HStack(spacing: 12) {
            Button {
                store.send(.activateConfig(config.id))
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: config.isActive ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(config.isActive ? Color.accentColor : Color.secondary)

                    VStack(alignment: .leading, spacing: 2) {
                        Text(config.displayName)
                            .font(.body)
                            .foregroundStyle(.primary)
                            .lineLimit(1)

                        if !modelId.isEmpty {
                            Text(modelId)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }

                    Spacer(minLength: 8)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button {
                onEditConfig(config.id)
            } label: {
                Text("common.edit")
                    .font(.subheadline)
                    .foregroundStyle(Color.accentColor)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 6)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.borderless)
        }
        .padding(.vertical, 2)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if !config.isActive {
                Button(role: .destructive) {
                    store.send(.requestDeleteConfig(config.id))
                } label: {
                    Label("common.delete", systemImage: "trash")
                }
            }
        }
    }

    private var trailingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarTrailing
        #else
        .primaryAction
        #endif
    }
}
