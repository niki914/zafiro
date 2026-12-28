import SwiftUI

struct EnvContextSettingsView: View {
    let store: EnvContextSettingsStore
    let onCreateVariable: () -> Void
    let onEditVariable: (String) -> Void

    init(
        store: EnvContextSettingsStore,
        onCreateVariable: @escaping () -> Void,
        onEditVariable: @escaping (String) -> Void
    ) {
        self.store = store
        self.onCreateVariable = onCreateVariable
        self.onEditVariable = onEditVariable
    }

    private var controlsEnabled: Bool {
        store.state.enabled && !store.state.isLoading && !store.state.isSaving
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection("env_context.description")

            ZafiroSettingsInlineErrorSection(
                message: store.state.inlineError,
                onDismiss: { store.dismissError() }
            )

            Section {
                ZafiroSettingsToggleRow(
                    titleKey: "env_context.master.title",
                    summaryKey: "env_context.master.summary",
                    isOn: Binding(
                        get: { store.state.enabled },
                        set: { enabled in
                            Task { await store.setMasterEnabled(enabled) }
                        }
                    ),
                    isDisabled: store.state.isLoading || store.state.isSaving
                )
            }

            Section("env_context.section.builtin") {
                ZafiroSettingsToggleRow(
                    titleKey: "env_context.builtin.date",
                    isOn: Binding(
                        get: { store.state.includeDate },
                        set: { enabled in
                            Task { await store.setIncludeDate(enabled) }
                        }
                    ),
                    isDisabled: !controlsEnabled
                )

                ZafiroSettingsToggleRow(
                    titleKey: "env_context.builtin.time",
                    isOn: Binding(
                        get: { store.state.includeTime },
                        set: { enabled in
                            Task { await store.setIncludeTime(enabled) }
                        }
                    ),
                    isDisabled: !controlsEnabled
                )

                ZafiroSettingsToggleRow(
                    titleKey: "env_context.builtin.device",
                    isOn: Binding(
                        get: { store.state.includeDevice },
                        set: { enabled in
                            Task { await store.setIncludeDevice(enabled) }
                        }
                    ),
                    isDisabled: !controlsEnabled
                )
            }

            Section("env_context.section.custom") {
                if store.state.variables.isEmpty {
                    ZafiroSettingsEmptyStateRow(
                        titleKey: "env_context.empty_custom",
                        actionTitleKey: "env_context.action.add",
                        onAction: onCreateVariable
                    )
                } else {
                    ForEach(store.state.variables) { variable in
                        variableRow(variable)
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
        .navigationTitle(Text("settings.context_injection.title"))
        .toolbar {
            ToolbarItem(placement: ZafiroToolbarPlacement.trailing) {
                Button {
                    onCreateVariable()
                } label: {
                    Label("env_context.action.add", systemImage: "plus")
                }
            }
        }
        .alert(
            Text("env_context.delete_dialog.title"),
            isPresented: Binding(
                get: { store.state.pendingDeleteKey != nil },
                set: { presented in
                    if !presented {
                        store.cancelDelete()
                    }
                }
            ),
            presenting: store.state.pendingDeleteKey
        ) { key in
            Button("common.delete", role: .destructive) {
                store.cancelDelete()
                Task { _ = await store.deleteVariable(key: key) }
            }
            Button("common.cancel", role: .cancel) {
                store.cancelDelete()
            }
        } message: { key in
            Text("env_context.delete_dialog.message \(key)")
        }
        .task {
            await store.load()
        }
    }

    @ViewBuilder
    private func variableRow(_ variable: EnvContextVariableItem) -> some View {
        ZafiroSettingsSplitToggleRow(
            verbatimTitle: "{{\(variable.key)}}",
            isTitleMonospaced: true,
            isOn: Binding(
                get: { variable.enabled },
                set: { enabled in
                    Task { await store.setVariableEnabled(key: variable.key, enabled: enabled) }
                }
            ),
            isToggleDisabled: !controlsEnabled,
            onTap: { onEditVariable(variable.key) }
        ) {
            Text(variable.value)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .lineLimit(2)
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                store.requestDelete(key: variable.key)
            } label: {
                Label("common.delete", systemImage: "trash")
            }
        }
    }
}
