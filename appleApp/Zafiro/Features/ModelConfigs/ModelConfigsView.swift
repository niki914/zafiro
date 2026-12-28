import SwiftUI

struct ModelConfigsView: View {
    let store: ModelSettingsStore
    let onAddConfig: () -> Void
    let onEditConfig: (String) -> Void

    @State private var hapticTrigger = 0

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
            ZafiroSettingsInlineErrorSection(
                message: store.state.errorMessage,
                tone: .orange,
                onDismiss: { store.send(.dismissError) }
            )

            Section {
                ZafiroSettingsNavigationRow(
                    value: RootRoute.globalPromptEditor,
                    titleKey: "model_configs.global_prompt.title"
                )
            }

            Section("model_configs.section.saved") {
                if store.state.configs.isEmpty {
                    ZafiroSettingsEmptyStateRow(
                        titleKey: "model_configs.empty.title",
                        messageKey: "model_configs.empty.body",
                        actionTitleKey: "model_configs.action.add",
                        onAction: onAddConfig
                    )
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
        .navigationTitle(Text("settings.model.title"))
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
        .zafiroSoftTopScrollEdge()
        .toolbar {
            ToolbarItem(placement: ZafiroToolbarPlacement.trailing) {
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
        .zafiroSelectionHaptic(trigger: hapticTrigger)
    }

    @ViewBuilder
    private func configRow(_ config: ModelConfigSummary) -> some View {
        let modelId = config.model.trimmingCharacters(in: .whitespacesAndNewlines)

        HStack(spacing: 0) {
            Button {
                hapticTrigger &+= 1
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
                .padding(.leading, ZafiroSettingsRowMetrics.horizontalInset)
                .padding(.trailing, 8)
                .padding(.vertical, ZafiroSettingsRowMetrics.verticalInset)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button {
                hapticTrigger &+= 1
                onEditConfig(config.id)
            } label: {
                Text("common.edit")
                    .font(.subheadline)
                    .foregroundStyle(Color.accentColor)
                    .padding(.leading, 12)
                    .padding(.trailing, ZafiroSettingsRowMetrics.horizontalInset)
                    .padding(.vertical, ZafiroSettingsRowMetrics.verticalInset)
                    .frame(maxHeight: .infinity, alignment: .center)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        .frame(maxWidth: .infinity, minHeight: ZafiroSettingsRowMetrics.minHeight)
        .fixedSize(horizontal: false, vertical: true)
        .listRowInsets(EdgeInsets())
        .alignmentGuide(.listRowSeparatorLeading) { _ in
            ZafiroSettingsRowMetrics.horizontalInset
        }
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
}
