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

    @State private var isDeleteAlertPresented: Bool = false
    @State private var hasInitializedForm: Bool = false
    @State private var isMissingRecord: Bool = false
    @State private var expandedField: EnvContextEditableField? = nil
    @State private var focusTask: Task<Void, Never>? = nil
    @State private var pendingScrollField: EnvContextEditableField? = nil
    @State private var scrollRequestId: Int = 0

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
        ScrollViewReader { scrollProxy in
            Form {
                SettingsPageDescriptionSection("env_context.variable.description")

                ZafiroSettingsInlineErrorSection(message: store.state.inlineError)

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
                            ZafiroSettingsEmptyStateRow(
                                titleKey: "env_context.empty_custom",
                                actionTitleKey: "common.back",
                                actionSystemImage: "chevron.backward",
                                onAction: {
                                    store.dismissError()
                                    onComplete()
                                }
                            )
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
                        ZafiroSettingsExpandableFieldRow(
                            titleKey: "env_context.field.key",
                            helperKey: "env_context.field.key_hint",
                            errorMessage: localizedError(keyErrorKey),
                            isExpanded: expandedField == .key,
                            isEnabled: !store.state.isSaving,
                            onToggle: { toggleField(.key) }
                        ) {
                            TextField("role", text: $keyInput)
                                .font(.body.monospaced())
                                .autocorrectionDisabled()
                                #if os(iOS)
                                .textInputAutocapitalization(.never)
                                #endif
                                .focused($focusedField, equals: .key)
                                .disabled(store.state.isSaving)
                                .zafiroExpandedEditorFieldStyle()
                                .onChange(of: keyInput) { _, _ in
                                    keyErrorKey = nil
                                    store.dismissError()
                                }
                        }
                        .id(EnvContextEditableField.key)

                        ZafiroSettingsToggleRow(
                            titleKey: "env_context.field.enabled",
                            isOn: Binding(
                                get: { enabled },
                                set: { value in
                                    collapseExpandedField()
                                    enabled = value
                                    store.dismissError()
                                }
                            ),
                            isDisabled: store.state.isSaving
                        )
                    }

                    Section {
                        ZafiroSettingsExpandableFieldRow(
                            titleKey: "env_context.field.value",
                            errorMessage: localizedError(valueErrorKey),
                            isExpanded: expandedField == .value,
                            isEnabled: !store.state.isSaving,
                            onToggle: { toggleField(.value) }
                        ) {
                            TextField(
                                "env_context.field.value_hint",
                                text: $valueInput,
                                axis: .vertical
                            )
                            .lineLimit(3...8)
                            .focused($focusedField, equals: .value)
                            .disabled(store.state.isSaving)
                            .zafiroExpandedEditorFieldStyle()
                            .onChange(of: valueInput) { _, _ in
                                valueErrorKey = nil
                                store.dismissError()
                            }
                        }
                        .id(EnvContextEditableField.value)
                    }
                }
            }
            .formStyle(.grouped)
            .scrollDismissesKeyboard(.interactively)
            .zafiroDismissExpandedFieldOnOutsideTap(
                isActive: expandedField != nil || focusedField != nil
            ) {
                collapseExpandedField()
            }
            .onChange(of: focusedField) { oldValue, newValue in
                if let oldValue, newValue == nil, expandedField == oldValue, focusTask == nil {
                    collapseExpandedField()
                }
            }
            .onChange(of: scrollRequestId) { _, _ in
                guard let field = pendingScrollField else { return }
                withAnimation(.snappy(duration: 0.25)) {
                    expandedField = field
                    scrollProxy.scrollTo(field, anchor: .center)
                }
                scheduleFocus(for: field)
            }
        }
        .zafiroSoftTopScrollEdge()
        .navigationTitle(navigationTitle)
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
        .zafiroEditableDetailChrome(
            hasUnsavedChanges: hasUnsavedChanges,
            isSaving: store.state.isSaving,
            isSaveDisabled: !hasInitializedForm,
            discardTitleKey: "env_context.discard.title",
            discardMessageKey: "env_context.discard.message",
            discardConfirmKey: "env_context.discard.confirm",
            discardCancelKey: "env_context.discard.keep_editing",
            deleteAction: isCreating
                ? nil
                : ZafiroSettingsDeleteAction(
                    titleKey: "env_context.action.delete",
                    isEnabled: hasInitializedForm && !store.state.isSaving,
                    onRequestDelete: { isDeleteAlertPresented = true }
                ),
            onBeforeToolbarAction: { collapseExpandedField() },
            onSave: { Task { await handleSave() } },
            onDiscard: {
                store.dismissError()
                onComplete()
            }
        )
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
        .onDisappear {
            focusTask?.cancel()
            focusTask = nil
        }
    }

    private func toggleField(_ field: EnvContextEditableField) {
        if expandedField == field {
            collapseExpandedField()
        } else {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = field
            }
            scheduleFocus(for: field)
        }
    }

    private func scheduleFocus(for field: EnvContextEditableField) {
        focusTask?.cancel()
        focusTask = Task { @MainActor in
            defer {
                if !Task.isCancelled {
                    focusTask = nil
                }
            }
            await Task.yield()
            try? await Task.sleep(for: .milliseconds(50))
            guard !Task.isCancelled, expandedField == field else { return }
            focusedField = field
        }
    }

    private func collapseExpandedField() {
        focusTask?.cancel()
        focusTask = nil
        focusedField = nil
        if expandedField != nil {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = nil
            }
        }
    }

    private func localizedError(_ errorKey: String?) -> String? {
        errorKey.map { String(localized: String.LocalizationValue($0)) }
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
            pendingScrollField = nextKeyError != nil ? .key : .value
            scrollRequestId &+= 1
            return
        }

        collapseExpandedField()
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
}
