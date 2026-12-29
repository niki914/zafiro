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
                    ForEach(store.state.items) { item in
                        ZafiroSettingsToggleRow(
                            verbatimTitle: item.name,
                            verbatimSummary: item.description.isEmpty ? nil : item.description,
                            isOn: Binding(
                                get: { item.enabled },
                                set: { enabled in
                                    Task { await store.setToolEnabled(name: item.name, enabled: enabled) }
                                }
                            ),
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
}
