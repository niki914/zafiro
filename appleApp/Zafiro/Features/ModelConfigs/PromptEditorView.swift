import SwiftUI

struct PromptEditorView: View {
    private enum Mode {
        case global(store: ModelSettingsStore)
        case perConfig(onSave: (String) -> Void)
    }

    private let mode: Mode
    private let onDone: () -> Void

    @State private var draftText: String
    @State private var initialBaseline: String
    @State private var isDiscardConfirmationPresented = false
    @State private var isSaving = false
    @State private var inlineError: String? = nil
    @FocusState private var isEditorFocused: Bool

    private init(mode: Mode, initialText: String, onDone: @escaping () -> Void) {
        self.mode = mode
        self.onDone = onDone
        _draftText = State(initialValue: initialText)
        _initialBaseline = State(initialValue: initialText)
    }

    static func global(
        store: ModelSettingsStore,
        onDone: @escaping () -> Void
    ) -> PromptEditorView {
        PromptEditorView(
            mode: .global(store: store),
            initialText: store.state.globalPrompt,
            onDone: onDone
        )
    }

    static func perConfig(
        initialText: String,
        onSave: @escaping (String) -> Void,
        onDone: @escaping () -> Void
    ) -> PromptEditorView {
        PromptEditorView(
            mode: .perConfig(onSave: onSave),
            initialText: initialText,
            onDone: onDone
        )
    }

    var body: some View {
        Form {
            if let inlineError, !inlineError.isEmpty {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(.red)
                        Text(inlineError)
                            .font(.subheadline)
                            .foregroundStyle(.red)
                    }
                }
            }

            Section {
                TextField(
                    "prompt_editor.placeholder",
                    text: $draftText,
                    axis: .vertical
                )
                .lineLimit(12...)
                .focused($isEditorFocused)
                .disabled(isSaving)
            } header: {
                Text(descriptionKey)
                    .textCase(nil)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
        .formStyle(.grouped)
        .navigationTitle(Text(titleKey))
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
        .modelConfigSoftTopScrollEdge()
        .navigationBarBackButtonHidden(hasUnsavedChanges)
        .toolbar {
            if hasUnsavedChanges {
                ToolbarItem(placement: leadingToolbarPlacement) {
                    Button {
                        isDiscardConfirmationPresented = true
                    } label: {
                        Label("common.back", systemImage: "chevron.backward")
                    }
                }
            }

            ToolbarItem(placement: trailingToolbarPlacement) {
                if isSaving {
                    ProgressView()
                } else {
                    Button("common.save") {
                        handleSave()
                    }
                    .fontWeight(.semibold)
                }
            }
        }
        .alert(
            Text("model_detail.discard.title"),
            isPresented: $isDiscardConfirmationPresented
        ) {
            Button("model_detail.discard.confirm", role: .destructive) {
                onDone()
            }
            Button("model_detail.discard.keep_editing", role: .cancel) {}
        } message: {
            Text("model_detail.discard.message")
        }
        .task {
            if case .global(let store) = mode {
                await store.loadIfNeeded()
                syncLoadedGlobalPrompt(store.state.globalPrompt)
            }
        }
        .onChange(of: observedGlobalPrompt) { _, updated in
            if let updated {
                syncLoadedGlobalPrompt(updated)
            }
        }
    }

    private var hasUnsavedChanges: Bool {
        draftText != initialBaseline
    }

    private var observedGlobalPrompt: String? {
        if case .global(let store) = mode {
            return store.state.globalPrompt
        }
        return nil
    }

    private var titleKey: LocalizedStringKey {
        switch mode {
        case .global:
            return "prompt_editor.title.global"
        case .perConfig:
            return "prompt_editor.title.per_config"
        }
    }

    private var descriptionKey: LocalizedStringKey {
        switch mode {
        case .global:
            return "prompt_editor.description.global"
        case .perConfig:
            return "prompt_editor.description.per_config"
        }
    }

    private var leadingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarLeading
        #else
        .navigation
        #endif
    }

    private var trailingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarTrailing
        #else
        .confirmationAction
        #endif
    }

    private func syncLoadedGlobalPrompt(_ loadedPrompt: String) {
        guard draftText == initialBaseline else { return }
        draftText = loadedPrompt
        initialBaseline = loadedPrompt
    }

    private func handleSave() {
        isEditorFocused = false
        inlineError = nil

        switch mode {
        case .perConfig(let onSave):
            onSave(draftText)
            initialBaseline = draftText
            onDone()

        case .global(let store):
            guard !isSaving else { return }
            isSaving = true
            Task {
                let succeeded = await store.saveGlobalPrompt(draftText)
                isSaving = false
                if succeeded {
                    initialBaseline = draftText
                    onDone()
                } else {
                    inlineError = store.state.errorMessage
                }
            }
        }
    }
}
