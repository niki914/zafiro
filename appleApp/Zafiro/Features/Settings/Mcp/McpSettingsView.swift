import SwiftUI

struct McpSettingsView: View {
    let store: McpSettingsStore
    let onCreateServer: () -> Void
    let onEditServer: (String) -> Void

    init(
        store: McpSettingsStore,
        onCreateServer: @escaping () -> Void,
        onEditServer: @escaping (String) -> Void
    ) {
        self.store = store
        self.onCreateServer = onCreateServer
        self.onEditServer = onEditServer
    }

    private var descriptionKey: LocalizedStringKey {
        if store.state.isLoading || !store.state.items.isEmpty {
            return "mcp.page_description"
        }
        return "mcp.page_empty_description"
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
                        Text("mcp.loading")
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                }
            } else if !store.state.items.isEmpty {
                Section {
                    ForEach(store.state.items) { server in
                        ZafiroSettingsSplitToggleRow(
                            verbatimTitle: server.name,
                            isOn: Binding(
                                get: { server.enabled },
                                set: { enabled in
                                    Task {
                                        await store.setServerEnabled(name: server.name, enabled: enabled)
                                    }
                                }
                            ),
                            isToggleDisabled: store.state.isSaving,
                            onTap: { onEditServer(server.name) }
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
        .navigationTitle(Text("settings.mcp.title"))
        .toolbar {
            ToolbarItem(placement: ZafiroToolbarPlacement.trailing) {
                Button {
                    onCreateServer()
                } label: {
                    Label("mcp.editor.title_create", systemImage: "plus")
                }
            }
        }
        .task {
            await store.load()
        }
    }
}
