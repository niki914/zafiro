import SwiftUI

private enum MaskingRuleEditableField: Hashable {
    case name
    case kind
    case patterns
}

private struct MaskingRuleFormSnapshot: Equatable {
    let name: String
    let enabled: Bool
    let kind: String
    let patterns: [String]
}

struct MaskingRuleDetailView: View {
    let mode: MaskingRuleDetailMode
    let store: MaskingRulesSettingsStore
    let onComplete: () -> Void

    @State private var nameInput: String = ""
    @State private var enabled: Bool = true
    @State private var kindInput: String = ""
    @State private var patternsInput: String = ""
    @State private var initialSnapshot: MaskingRuleFormSnapshot? = nil

    @State private var nameErrorKey: String? = nil
    @State private var kindErrorKey: String? = nil
    @State private var patternsErrorKey: String? = nil

    @State private var isDeleteAlertPresented: Bool = false
    @State private var hasInitializedForm: Bool = false
    @State private var isMissingRecord: Bool = false
    @State private var expandedField: MaskingRuleEditableField? = nil
    @State private var focusTask: Task<Void, Never>? = nil
    @State private var pendingScrollField: MaskingRuleEditableField? = nil
    @State private var scrollRequestId: Int = 0

    @FocusState private var focusedField: MaskingRuleEditableField?

    init(
        mode: MaskingRuleDetailMode,
        store: MaskingRulesSettingsStore,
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

    private var editingRuleId: String? {
        if case .edit(let ruleId) = mode { return ruleId }
        return nil
    }

    private var currentSnapshot: MaskingRuleFormSnapshot {
        MaskingRuleFormSnapshot(
            name: nameInput.trimmingCharacters(in: .whitespacesAndNewlines),
            enabled: enabled,
            kind: kindInput.trimmingCharacters(in: .whitespacesAndNewlines),
            patterns: MaskingRuleValidation.normalizePatterns(patternsInput)
        )
    }

    private var hasUnsavedChanges: Bool {
        guard let initialSnapshot else { return false }
        return currentSnapshot != initialSnapshot
    }

    var body: some View {
        ScrollViewReader { scrollProxy in
            Form {
                SettingsPageDescriptionSection("masking_rules.editor.description")

                ZafiroSettingsInlineErrorSection(message: store.state.inlineError)

                if !isCreating && !hasInitializedForm {
                    if store.state.isLoading {
                        Section {
                            HStack(spacing: 12) {
                                ProgressView()
                                Text("masking_rules.loading")
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.vertical, 4)
                        }
                    } else if isMissingRecord {
                        Section {
                            ZafiroSettingsEmptyStateRow(
                                titleKey: "masking_rules.empty.title",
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
                            titleKey: "masking_rules.field.name",
                            errorMessage: localizedError(nameErrorKey),
                            isExpanded: expandedField == .name,
                            isEnabled: !store.state.isSaving,
                            onToggle: { toggleField(.name) }
                        ) {
                            TextField("masking_rules.field.name_hint", text: $nameInput)
                                .focused($focusedField, equals: .name)
                                .disabled(store.state.isSaving)
                                .zafiroExpandedEditorFieldStyle()
                                .onChange(of: nameInput) { _, _ in
                                    nameErrorKey = nil
                                    store.dismissError()
                                }
                        }
                        .id(MaskingRuleEditableField.name)

                        ZafiroSettingsToggleRow(
                            titleKey: "masking_rules.field.enabled",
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
                            titleKey: "masking_rules.field.kind",
                            helperKey: "masking_rules.field.kind_description",
                            errorMessage: localizedError(kindErrorKey),
                            isExpanded: expandedField == .kind,
                            isEnabled: !store.state.isSaving,
                            onToggle: { toggleField(.kind) }
                        ) {
                            TextField("masking_rules.field.kind_hint", text: $kindInput)
                                .font(.body.monospaced())
                                .autocorrectionDisabled()
                                #if os(iOS)
                                .textInputAutocapitalization(.characters)
                                #endif
                                .focused($focusedField, equals: .kind)
                                .disabled(store.state.isSaving)
                                .zafiroExpandedEditorFieldStyle()
                                .onChange(of: kindInput) { _, _ in
                                    kindErrorKey = nil
                                    store.dismissError()
                                }
                        }
                        .id(MaskingRuleEditableField.kind)
                    }

                    Section {
                        ZafiroSettingsExpandableFieldRow(
                            titleKey: "masking_rules.field.patterns",
                            helperKey: "masking_rules.field.patterns_description",
                            errorMessage: localizedError(patternsErrorKey),
                            isExpanded: expandedField == .patterns,
                            isEnabled: !store.state.isSaving,
                            onToggle: { toggleField(.patterns) }
                        ) {
                            TextField(
                                "masking_rules.field.patterns_hint",
                                text: $patternsInput,
                                axis: .vertical
                            )
                            .lineLimit(4...10)
                            .font(.body.monospaced())
                            .autocorrectionDisabled()
                            #if os(iOS)
                            .textInputAutocapitalization(.never)
                            #endif
                            .focused($focusedField, equals: .patterns)
                            .disabled(store.state.isSaving)
                            .zafiroExpandedEditorFieldStyle()
                            .onChange(of: patternsInput) { _, _ in
                                patternsErrorKey = nil
                                store.dismissError()
                            }
                        }
                        .id(MaskingRuleEditableField.patterns)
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
            discardTitleKey: "masking_rules.discard.title",
            discardMessageKey: "masking_rules.discard.message",
            discardConfirmKey: "masking_rules.discard.confirm",
            discardCancelKey: "masking_rules.discard.keep_editing",
            deleteAction: isCreating
                ? nil
                : ZafiroSettingsDeleteAction(
                    titleKey: "masking_rules.action.delete",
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
            Text("masking_rules.delete_dialog.title"),
            isPresented: $isDeleteAlertPresented
        ) {
            Button("common.delete", role: .destructive) {
                Task { await handleDelete() }
            }
            Button("common.cancel", role: .cancel) {}
        } message: {
            let trimmedName = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmedName.isEmpty {
                Text("masking_rules.delete_dialog.message_generic")
            } else {
                Text("masking_rules.delete_dialog.message \(trimmedName)")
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

    private func toggleField(_ field: MaskingRuleEditableField) {
        if expandedField == field {
            collapseExpandedField()
        } else {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = field
            }
            scheduleFocus(for: field)
        }
    }

    private func scheduleFocus(for field: MaskingRuleEditableField) {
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
            return Text("masking_rules.editor.title_create")
        }
        let trimmed = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? Text("masking_rules.editor.title_edit") : Text(trimmed)
    }

    private func initializeFormIfNeeded() async {
        guard !hasInitializedForm else { return }
        store.dismissError()

        switch mode {
        case .create:
            nameInput = ""
            enabled = true
            kindInput = ""
            patternsInput = ""
            initialSnapshot = currentSnapshot
            isMissingRecord = false
            hasInitializedForm = true
        case .edit(let ruleId):
            if !store.state.hasLoaded {
                await store.load()
            }
            guard store.state.hasLoaded else {
                isMissingRecord = false
                hasInitializedForm = false
                return
            }
            guard let existing = store.rule(id: ruleId) else {
                isMissingRecord = true
                hasInitializedForm = false
                return
            }
            nameInput = existing.name
            enabled = existing.enabled
            kindInput = existing.kind
            patternsInput = existing.patterns.joined(separator: "\n")
            initialSnapshot = currentSnapshot
            isMissingRecord = false
            hasInitializedForm = true
        }
    }

    private func handleSave() async {
        let normalizedName = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedKind = kindInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedPatterns = MaskingRuleValidation.normalizePatterns(patternsInput)

        nameInput = normalizedName
        kindInput = normalizedKind
        patternsInput = normalizedPatterns.joined(separator: "\n")

        let nextNameError: String? = normalizedName.isEmpty
            ? "masking_rules.error.name_required"
            : nil
        let nextKindError: String?
        if normalizedKind.isEmpty {
            nextKindError = "masking_rules.error.kind_required"
        } else if !MaskingRuleValidation.isValidKind(normalizedKind) {
            nextKindError = "masking_rules.error.kind_invalid"
        } else {
            nextKindError = nil
        }
        let nextPatternsError: String? = normalizedPatterns.isEmpty
            ? "masking_rules.error.patterns_required"
            : nil

        nameErrorKey = nextNameError
        kindErrorKey = nextKindError
        patternsErrorKey = nextPatternsError

        if nextNameError != nil || nextKindError != nil || nextPatternsError != nil {
            if nextNameError != nil {
                pendingScrollField = .name
            } else if nextKindError != nil {
                pendingScrollField = .kind
            } else {
                pendingScrollField = .patterns
            }
            scrollRequestId &+= 1
            return
        }

        collapseExpandedField()
        let succeeded: Bool
        switch mode {
        case .create:
            succeeded = await store.createRule(
                name: normalizedName,
                enabled: enabled,
                kind: normalizedKind,
                patterns: normalizedPatterns
            )
        case .edit(let ruleId):
            succeeded = await store.updateRule(
                id: ruleId,
                name: normalizedName,
                enabled: enabled,
                kind: normalizedKind,
                patterns: normalizedPatterns
            )
        }

        if succeeded {
            initialSnapshot = currentSnapshot
            onComplete()
        }
    }

    private func handleDelete() async {
        guard let editingRuleId else { return }
        let succeeded = await store.deleteRule(id: editingRuleId)
        if succeeded {
            onComplete()
        }
    }
}
