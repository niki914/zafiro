import SwiftUI

struct MemorySettingsView: View {
    @Bindable var store: MemorySettingsStore

    init(store: MemorySettingsStore) {
        self.store = store
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection("memory.description")

            ZafiroSettingsInlineErrorSection(
                message: store.editorValidationError ?? store.errorMessage,
                onDismiss: { store.dismissError() }
            )

            if store.isLoading && store.memories.isEmpty {
                Section {
                    HStack(spacing: 10) {
                        ProgressView()
                        Text("memory.loading")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                }
            } else if store.memories.isEmpty {
                Section {
                    ZafiroSettingsEmptyStateRow(
                        titleKey: "memory.empty_state",
                        actionTitleKey: "common.add",
                        onAction: { store.startAdd() }
                    )
                }
            } else {
                Section {
                    ForEach(Array(store.memories.enumerated()), id: \.offset) { index, item in
                        ZafiroSettingsActionRow(
                            verbatimTitle: item,
                            titleLineLimit: nil,
                            isDisabled: store.isSaving
                        ) {
                            store.startEdit(index: index)
                        }
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            Button(role: .destructive) {
                                store.requestDelete(index: index)
                            } label: {
                                Label("common.delete", systemImage: "trash")
                            }
                            .disabled(store.isSaving)
                        }
                        .contextMenu {
                            Button {
                                store.startEdit(index: index)
                            } label: {
                                Label("common.edit", systemImage: "pencil")
                            }

                            Button(role: .destructive) {
                                store.requestDelete(index: index)
                            } label: {
                                Label("common.delete", systemImage: "trash")
                            }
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
        .navigationTitle(Text("settings.memory.title"))
        .toolbar {
            ToolbarItem(placement: ZafiroToolbarPlacement.trailing) {
                Button {
                    store.startAdd()
                } label: {
                    Image(systemName: "plus")
                }
                .accessibilityLabel(Text("common.add"))
                .disabled(store.isSaving)
            }
        }
        .task {
            await store.load()
        }
        .alert(
            Text(editorTitleKey),
            isPresented: Binding(
                get: { store.editorMode != nil },
                set: { if !$0 { store.dismissEditor() } }
            ),
            presenting: store.editorMode
        ) { mode in
            TextField(
                "memory.editor.placeholder",
                text: Binding(
                    get: { store.draftText },
                    set: { store.updateDraftText($0) }
                )
            )

            Button("common.save") {
                let draft = store.draftText
                Task {
                    await store.saveDraft(mode: mode, text: draft)
                }
            }
            .disabled(store.isSaving || store.draftText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

            Button("common.cancel", role: .cancel) {
                store.dismissEditor()
            }
        }
        .alert(
            Text("memory.delete_dialog.title"),
            isPresented: Binding(
                get: { store.pendingDeleteIndex != nil },
                set: { if !$0 { store.cancelDelete() } }
            ),
            presenting: store.pendingDeleteIndex
        ) { index in
            Button(role: .destructive) {
                store.cancelDelete()
                Task {
                    await store.confirmDelete(index: index)
                }
            } label: {
                Text("common.delete")
            }

            Button(role: .cancel) {
                store.cancelDelete()
            } label: {
                Text("common.cancel")
            }
        } message: { index in
            if store.memories.indices.contains(index) {
                let format = String(localized: "memory.delete_dialog.message")
                Text(String(format: format, store.memories[index]))
            }
        }
    }

    private var editorTitleKey: LocalizedStringKey {
        switch store.editorMode {
        case .add, .none:
            return "memory.editor.title_add"
        case .edit:
            return "memory.editor.title_edit"
        }
    }
}
