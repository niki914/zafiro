import SwiftUI

struct DevToolsSettingsView: View {
    let store: ToolsSettingsStore

    init(store: ToolsSettingsStore) {
        self.store = store
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection("tools.page_description")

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
            } else if !store.state.devToolsItems.isEmpty {
                Section {
                    ForEach(store.state.devToolsItems) { item in
                        let binding = Binding(
                            get: { item.enabled },
                            set: { enabled in
                                Task { await store.setToolEnabled(name: item.name, enabled: enabled) }
                            }
                        )
                        if let titleKey = TurnToolPresentation.displayNameKey(forTool: item.name) {
                            ZafiroSettingsToggleRow(
                                verbatimTitle: String(localized: String.LocalizationValue(titleKey)),
                                verbatimSummary: item.description.isEmpty ? nil : item.description,
                                isOn: binding,
                                isDisabled: store.state.isSaving
                            )
                        } else {
                            ZafiroSettingsToggleRow(
                                verbatimTitle: item.name,
                                verbatimSummary: item.description.isEmpty ? nil : item.description,
                                isOn: binding,
                                isDisabled: store.state.isSaving
                            )
                        }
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
        .navigationTitle(Text("tools.group.dev_tools.title"))
        .task {
            if !store.state.hasLoaded {
                await store.load()
            }
        }
    }
}
