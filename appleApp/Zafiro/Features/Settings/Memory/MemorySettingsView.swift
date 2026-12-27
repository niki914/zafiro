import SwiftUI

struct MemorySettingsView: View {
    @Bindable var store: MemorySettingsStore

    init(store: MemorySettingsStore) {
        self.store = store
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection(descriptionKey)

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
                    Text("memory.empty_state")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .padding(.vertical, 6)
                }
            } else {
                Section {
                    ForEach(Array(store.memories.enumerated()), id: \.offset) { index, item in
                        Button {
                            store.startEdit(index: index)
                        } label: {
                            Text(item)
                                .font(.body)
                                .foregroundStyle(.primary)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.vertical, 4)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .disabled(store.isSaving)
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

            if let errorMessage = store.errorMessage, !errorMessage.isEmpty {
                Section {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .modifier(MemorySoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.memory.title"))
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button {
                    store.startAdd()
                } label: {
                    Image(systemName: "plus")
                }
                .accessibilityLabel(Text("common.add"))
                .disabled(store.isSaving)
            }
        }
        .refreshable {
            await store.load()
        }
        .task {
            await store.load()
        }
        .sheet(
            isPresented: Binding(
                get: { store.editorMode != nil },
                set: { if !$0 { store.dismissEditor() } }
            )
        ) {
            MemoryEditorSheet(store: store)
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

    private var descriptionKey: LocalizedStringKey {
        if store.isLoading || !store.memories.isEmpty {
            return "memory.description"
        }
        return "memory.empty_description"
    }
}

private struct MemoryEditorSheet: View {
    @Bindable var store: MemorySettingsStore
    @FocusState private var isFocused: Bool

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(
                        "memory.editor.placeholder",
                        text: Binding(
                            get: { store.draftText },
                            set: { store.updateDraftText($0) }
                        ),
                        axis: .vertical
                    )
                    .lineLimit(5...12)
                    .focused($isFocused)
                    .disabled(store.isSaving)

                    if let validationError = store.editorValidationError {
                        Text(validationError)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                } header: {
                    Text("memory.editor.field_title")
                }

                if let errorMessage = store.errorMessage, !errorMessage.isEmpty {
                    Section {
                        Text(errorMessage)
                            .font(.footnote)
                            .foregroundStyle(.red)
                    }
                }
            }
            .navigationTitle(Text(editorTitleKey))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        store.dismissEditor()
                    } label: {
                        Text("common.cancel")
                    }
                    .disabled(store.isSaving)
                }

                ToolbarItem(placement: .confirmationAction) {
                    Button {
                        Task {
                            await store.saveDraft()
                        }
                    } label: {
                        if store.isSaving {
                            ProgressView()
                        } else {
                            Text("common.save")
                        }
                    }
                    .disabled(store.isSaving)
                }
            }
            .onAppear {
                isFocused = true
            }
        }
        #if os(macOS)
        .frame(minWidth: 420, minHeight: 280)
        #endif
        .interactiveDismissDisabled(store.isSaving)
    }

    private var editorTitleKey: String {
        switch store.editorMode {
        case .add, .none:
            return "memory.editor.title_add"
        case .edit:
            return "memory.editor.title_edit"
        }
    }
}

private struct MemorySoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
