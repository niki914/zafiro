import SwiftUI

struct ToolsSettingsView: View {
    let store: ToolsSettingsStore

    init(store: ToolsSettingsStore) {
        self.store = store
    }

    private var descriptionKey: LocalizedStringKey {
        if store.state.hasLoaded && store.state.items.isEmpty {
            return "tools.empty"
        }
        return "tools.page_description"
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection(descriptionKey)

            ZafiroSettingsInlineErrorSection(
                message: store.state.inlineError,
                onDismiss: { store.dismissError() }
            )

            if store.state.isLoading && !store.state.hasLoaded {
                Section {
                    HStack(spacing: 12) {
                        ProgressView()
                        Text("tools.loading")
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                }
            } else if !store.state.items.isEmpty {
                Section {
                    if let codemode = store.state.codemodeItem {
                        ZafiroSettingsToggleRow(
                            titleKey: "tools.codemode.title",
                            summaryKey: "tools.codemode.summary",
                            isOn: toggleBinding(for: codemode),
                            isDisabled: store.state.isSaving
                        )
                    }

                    if !store.state.devToolsItems.isEmpty {
                        ZafiroSettingsNavigationRow(
                            value: RootRoute.devTools,
                            titleKey: "tools.group.dev_tools.title",
                            summaryKey: "tools.group.dev_tools.summary"
                        )
                        .disabled(store.state.isSaving)
                    }

                    ForEach(store.state.standaloneItems) { item in
                        ZafiroSettingsToggleRow(
                            verbatimTitle: item.name,
                            verbatimSummary: item.description.isEmpty ? nil : item.description,
                            isOn: toggleBinding(for: item),
                            isDisabled: store.state.isSaving
                        )
                    }
                }
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .zafiroSoftTopScrollEdge()
        .navigationTitle(Text("settings.tools.title"))
        .task {
            await store.load()
        }
    }

    private func toggleBinding(for item: ToolSettingItem) -> Binding<Bool> {
        Binding(
            get: { item.enabled },
            set: { enabled in
                Task { await store.setToolEnabled(name: item.name, enabled: enabled) }
            }
        )
    }
}
