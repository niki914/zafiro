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

            if let inlineError = store.state.inlineError {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(.red)
                        Text(inlineError)
                            .font(.subheadline)
                            .foregroundStyle(.red)
                        Spacer()
                        Button {
                            store.dismissError()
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
                Toggle(
                    isOn: Binding(
                        get: { store.state.enabled },
                        set: { enabled in
                            Task { await store.setMasterEnabled(enabled) }
                        }
                    )
                ) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("env_context.master.title")
                        Text("env_context.master.summary")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                .disabled(store.state.isLoading || store.state.isSaving)
            }

            Section("env_context.section.builtin") {
                Toggle(
                    "env_context.builtin.date",
                    isOn: Binding(
                        get: { store.state.includeDate },
                        set: { enabled in
                            Task { await store.setIncludeDate(enabled) }
                        }
                    )
                )
                .disabled(!controlsEnabled)

                Toggle(
                    "env_context.builtin.time",
                    isOn: Binding(
                        get: { store.state.includeTime },
                        set: { enabled in
                            Task { await store.setIncludeTime(enabled) }
                        }
                    )
                )
                .disabled(!controlsEnabled)

                Toggle(
                    "env_context.builtin.device",
                    isOn: Binding(
                        get: { store.state.includeDevice },
                        set: { enabled in
                            Task { await store.setIncludeDevice(enabled) }
                        }
                    )
                )
                .disabled(!controlsEnabled)
            }

            Section("env_context.section.custom") {
                if store.state.variables.isEmpty {
                    Text("env_context.empty_custom")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .padding(.vertical, 6)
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
        .modifier(EnvContextSoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.context_injection.title"))
        .refreshable {
            await store.load()
        }
        .toolbar {
            ToolbarItem(placement: trailingToolbarPlacement) {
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
        HStack(alignment: .center, spacing: 12) {
            Button {
                onEditVariable(variable.key)
            } label: {
                VStack(alignment: .leading, spacing: 3) {
                    Text("{{\(variable.key)}}")
                        .font(.body.monospaced())
                        .foregroundStyle(.primary)
                        .lineLimit(1)

                    Text(variable.value)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Toggle(
                variable.key,
                isOn: Binding(
                    get: { variable.enabled },
                    set: { enabled in
                        Task { await store.setVariableEnabled(key: variable.key, enabled: enabled) }
                    }
                )
            )
            .labelsHidden()
            .disabled(!controlsEnabled)
        }
        .padding(.vertical, 2)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                store.requestDelete(key: variable.key)
            } label: {
                Label("common.delete", systemImage: "trash")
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

private struct EnvContextSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
