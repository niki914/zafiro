import SwiftUI

private enum EnvContextEditableField: Hashable {
    case key
    case value
}

private struct EnvContextVariableFormSnapshot: Equatable {
    let key: String
    let value: String
    let enabled: Bool
}

struct EnvContextVariableDetailView: View {
    let mode: EnvContextVariableDetailMode
    let store: EnvContextSettingsStore
    let onComplete: () -> Void

    @State private var keyInput: String = ""
    @State private var valueInput: String = ""
    @State private var enabled: Bool = true
    @State private var initialSnapshot: EnvContextVariableFormSnapshot? = nil

    @State private var keyErrorKey: String? = nil
    @State private var valueErrorKey: String? = nil

    @State private var isDiscardAlertPresented: Bool = false
    @State private var isDeleteAlertPresented: Bool = false
    @State private var hasInitializedForm: Bool = false
    @State private var isMissingRecord: Bool = false

    @FocusState private var focusedField: EnvContextEditableField?

    init(
        mode: EnvContextVariableDetailMode,
        store: EnvContextSettingsStore,
        onComplete: @escaping () -> Void
    ) {
        self.mode = mode
        self.store = store
        self.onComplete = onComplete
    }

    private var isCreating: Bool {
        if case .create = mode { return true }
        return false
    }

    private var previousKey: String? {
        if case .edit(let key) = mode { return key }
        return nil
    }

    private var currentSnapshot: EnvContextVariableFormSnapshot {
        EnvContextVariableFormSnapshot(
            key: keyInput.trimmingCharacters(in: .whitespacesAndNewlines),
            value: valueInput.trimmingCharacters(in: .whitespacesAndNewlines),
            enabled: enabled
        )
    }

    private var hasUnsavedChanges: Bool {
        guard let initialSnapshot else { return false }
        return currentSnapshot != initialSnapshot
    }

    var body: some View {
        Form {
            SettingsPageDescriptionSection("env_context.variable.description")

            if let inlineError = store.state.inlineError {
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

            if !isCreating && !hasInitializedForm {
                if store.state.isLoading {
                    Section {
                        HStack {
                            Spacer()
                            ProgressView()
                            Spacer()
                        }
                        .padding(.vertical, 8)
                    }
                } else if isMissingRecord {
                    Section {
                        ContentUnavailableView {
                            Label("env_context.empty_custom", systemImage: "curlybraces")
                        } actions: {
                            Button("common.back") {
                                store.dismissError()
                                onComplete()
                            }
                            .buttonStyle(.borderedProminent)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 16)
                    }
                } else {
                    Section {
                        Button("common.retry") {
                            Task { await initializeFormIfNeeded() }
                        }
                    }
                }
            } else {
                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("env_context.field.key")
                            .font(.subheadline.weight(.medium))
                        TextField("role", text: $keyInput)
                            .font(.body.monospaced())
                            .autocorrectionDisabled()
                            #if os(iOS)
                            .textInputAutocapitalization(.never)
                            #endif
                            .focused($focusedField, equals: .key)
                            .disabled(store.state.isSaving)
                            .onChange(of: keyInput) { _, _ in
                                keyErrorKey = nil
                                store.dismissError()
                            }
                        if let keyErrorKey {
                            Text(LocalizedStringKey(keyErrorKey))
                                .font(.caption)
                                .foregroundStyle(.red)
                        } else {
                            Text("env_context.field.key_hint")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }

                    Toggle("env_context.field.enabled", isOn: $enabled)
                        .disabled(store.state.isSaving)
                        .onChange(of: enabled) { _, _ in
                            store.dismissError()
                        }
                }

                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("env_context.field.value")
                            .font(.subheadline.weight(.medium))
                        TextField(
                            "env_context.field.value_hint",
                            text: $valueInput,
                            axis: .vertical
                        )
                        .lineLimit(3...8)
                        .focused($focusedField, equals: .value)
                        .disabled(store.state.isSaving)
                        .onChange(of: valueInput) { _, _ in
                            valueErrorKey = nil
                            store.dismissError()
                        }
                        if let valueErrorKey {
                            Text(LocalizedStringKey(valueErrorKey))
                                .font(.caption)
                                .foregroundStyle(.red)
                        }
                    }
                }

                if !isCreating {
                    Section {
                        Button(role: .destructive) {
                            focusedField = nil
                            isDeleteAlertPresented = true
                        } label: {
                            HStack {
                                Spacer()
                                Label("env_context.action.delete", systemImage: "trash")
                                Spacer()
                            }
                        }
                        .disabled(store.state.isSaving || !hasInitializedForm)
                    }
                }
            }
        }
        .formStyle(.grouped)
        .modifier(EnvContextDetailSoftTopScrollEdgeModifier())
        .navigationTitle(navigationTitle)
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
        .navigationBarBackButtonHidden(hasUnsavedChanges)
        .toolbar {
            if hasUnsavedChanges {
                ToolbarItem(placement: leadingToolbarPlacement) {
                    Button {
                        focusedField = nil
                        isDiscardAlertPresented = true
                    } label: {
                        Label("common.back", systemImage: "chevron.backward")
                    }
                }
            }

            ToolbarItem(placement: trailingToolbarPlacement) {
                if store.state.isSaving {
                    ProgressView()
                } else {
                    Button("common.save") {
                        Task { await handleSave() }
                    }
                    .fontWeight(.semibold)
                    .disabled(!hasInitializedForm)
                }
            }
        }
        .alert(
            Text("env_context.discard.title"),
            isPresented: $isDiscardAlertPresented
        ) {
            Button("env_context.discard.confirm", role: .destructive) {
                store.dismissError()
                onComplete()
            }
            Button("env_context.discard.keep_editing", role: .cancel) {}
        } message: {
            Text("env_context.discard.message")
        }
        .alert(
            Text("env_context.delete_dialog.title"),
            isPresented: $isDeleteAlertPresented
        ) {
            Button("common.delete", role: .destructive) {
                Task { await handleDelete() }
            }
            Button("common.cancel", role: .cancel) {}
        } message: {
            let targetKey = previousKey ?? keyInput.trimmingCharacters(in: .whitespacesAndNewlines)
            if targetKey.isEmpty {
                Text("env_context.delete_dialog.message_generic")
            } else {
                Text("env_context.delete_dialog.message \(targetKey)")
            }
        }
        .task {
            await initializeFormIfNeeded()
        }
    }

    private var navigationTitle: Text {
        if isCreating {
            return Text("env_context.variable.title_create")
        }
        let trimmed = (previousKey ?? keyInput).trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? Text("env_context.variable.title_edit") : Text(trimmed)
    }

    private func initializeFormIfNeeded() async {
        guard !hasInitializedForm else { return }
        store.dismissError()

        switch mode {
        case .create:
            keyInput = ""
            valueInput = ""
            enabled = true
            initialSnapshot = currentSnapshot
            isMissingRecord = false
            hasInitializedForm = true
        case .edit(let key):
            if !store.state.hasLoaded {
                await store.load()
            }
            guard store.state.hasLoaded else {
                isMissingRecord = false
                hasInitializedForm = false
                return
            }
            guard let existing = store.variable(key: key) else {
                isMissingRecord = true
                hasInitializedForm = false
                return
            }
            keyInput = existing.key
            valueInput = existing.value
            enabled = existing.enabled
            initialSnapshot = currentSnapshot
            isMissingRecord = false
            hasInitializedForm = true
        }
    }

    private func handleSave() async {
        let normalizedKey = keyInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedValue = valueInput.trimmingCharacters(in: .whitespacesAndNewlines)

        keyInput = normalizedKey
        valueInput = normalizedValue

        let existingKeys = store.state.variables.map(\.key)
        let nextKeyError: String?
        if normalizedKey.isEmpty {
            nextKeyError = "env_context.error.key_required"
        } else if EnvContextValidation.isReservedKey(normalizedKey) {
            nextKeyError = "env_context.error.key_reserved"
        } else if !EnvContextValidation.isValidKeyFormat(normalizedKey) {
            nextKeyError = "env_context.error.key_invalid_format"
        } else if EnvContextValidation.isDuplicateKey(
            normalizedKey,
            previousKey: previousKey,
            existingKeys: existingKeys
        ) {
            nextKeyError = "env_context.error.key_duplicate"
        } else {
            nextKeyError = nil
        }

        let nextValueError: String? = normalizedValue.isEmpty
            ? "env_context.error.value_required"
            : nil

        keyErrorKey = nextKeyError
        valueErrorKey = nextValueError

        if nextKeyError != nil || nextValueError != nil {
            focusedField = nextKeyError != nil ? .key : .value
            return
        }

        focusedField = nil
        let succeeded: Bool
        switch mode {
        case .create:
            succeeded = await store.createVariable(
                key: normalizedKey,
                value: normalizedValue,
                enabled: enabled
            )
        case .edit(let previousKey):
            succeeded = await store.updateVariable(
                previousKey: previousKey,
                key: normalizedKey,
                value: normalizedValue,
                enabled: enabled
            )
        }

        if succeeded {
            initialSnapshot = currentSnapshot
            onComplete()
        }
    }

    private func handleDelete() async {
        guard let previousKey else { return }
        let succeeded = await store.deleteVariable(key: previousKey)
        if succeeded {
            onComplete()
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
}

private struct EnvContextDetailSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
