import SwiftUI

private enum ExecutionRuleEditableField: Hashable {
    case name
    case patterns
}

private struct ExecutionRuleFormSnapshot: Equatable {
    let name: String
    let enabledMode: ExecutionRuleEnabledMode
    let patterns: [String]
}

struct ExecutionRuleDetailView: View {
    let mode: ExecutionRuleDetailMode
    let store: ExecutionRulesSettingsStore
    let onComplete: () -> Void

    @State private var nameInput: String = ""
    @State private var enabledMode: ExecutionRuleEnabledMode = .always
    @State private var patternsInput: String = ""
    @State private var initialSnapshot: ExecutionRuleFormSnapshot? = nil

    @State private var nameErrorKey: String? = nil
    @State private var patternsErrorKey: String? = nil

    @State private var isDiscardAlertPresented: Bool = false
    @State private var isDeleteAlertPresented: Bool = false
    @State private var hasInitializedForm: Bool = false
    @State private var isMissingRecord: Bool = false
    @State private var expandedField: ExecutionRuleEditableField? = nil
    @State private var focusTask: Task<Void, Never>? = nil
    @State private var pendingScrollField: ExecutionRuleEditableField? = nil
    @State private var scrollRequestId: Int = 0

    @FocusState private var focusedField: ExecutionRuleEditableField?

    init(
        mode: ExecutionRuleDetailMode,
        store: ExecutionRulesSettingsStore,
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

    private var currentSnapshot: ExecutionRuleFormSnapshot {
        ExecutionRuleFormSnapshot(
            name: nameInput.trimmingCharacters(in: .whitespacesAndNewlines),
            enabledMode: enabledMode,
            patterns: ExecutionRuleValidation.normalizePatterns(patternsInput)
        )
    }

    private var hasUnsavedChanges: Bool {
        guard let initialSnapshot else { return false }
        return currentSnapshot != initialSnapshot
    }

    private var dirtyFieldLabels: [String] {
        guard let initialSnapshot else { return [] }
        let current = currentSnapshot
        var labels: [String] = []
        if current.name != initialSnapshot.name {
            labels.append(String(localized: "execution_rules.field.name"))
        }
        if current.enabledMode != initialSnapshot.enabledMode {
            labels.append(String(localized: "execution_rules.field.enabled_mode"))
        }
        if current.patterns != initialSnapshot.patterns {
            labels.append(String(localized: "execution_rules.field.patterns"))
        }
        return labels
    }

    private var discardMessage: String {
        dirtyFieldLabels.map { "• \($0)" }.joined(separator: "\n")
    }

    var body: some View {
        ScrollViewReader { scrollProxy in
            Form {
                ZafiroSettingsInlineErrorSection(message: store.state.inlineError)

                if !isCreating && !hasInitializedForm {
                    if store.state.isLoading {
                        Section {
                            HStack(spacing: 12) {
                                ProgressView()
                                Text("execution_rules.loading")
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.vertical, 4)
                        }
                    } else if isMissingRecord {
                        Section {
                            ZafiroSettingsEmptyStateRow(
                                titleKey: "execution_rules.empty_description",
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
                            titleKey: "execution_rules.field.name",
                            errorMessage: localizedError(nameErrorKey),
                            isExpanded: expandedField == .name,
                            isEnabled: !store.state.isSaving,
                            onToggle: { toggleField(.name) }
                        ) {
                            TextField("execution_rules.field.name_hint", text: $nameInput)
                                .focused($focusedField, equals: .name)
                                .disabled(store.state.isSaving)
                                .zafiroExpandedEditorFieldStyle()
                                .onChange(of: nameInput) { _, _ in
                                    nameErrorKey = nil
                                    store.dismissError()
                                }
                        }
                        .id(ExecutionRuleEditableField.name)

                        ZafiroMenuPickerRow(
                            titleKey: "execution_rules.field.enabled_mode",
                            selection: enabledMode,
                            options: ExecutionRuleEnabledMode.allCases.map {
                                ZafiroMenuPickerOption(
                                    value: $0,
                                    localizationKey: $0.titleKey
                                )
                            },
                            isDisabled: store.state.isSaving,
                            onSelect: { value in
                                collapseExpandedField()
                                enabledMode = value
                                store.dismissError()
                            }
                        )
                    }

                    Section {
                        ZafiroSettingsExpandableFieldRow(
                            titleKey: "execution_rules.field.patterns",
                            helperKey: "execution_rules.field.patterns_description",
                            errorMessage: localizedError(patternsErrorKey),
                            isExpanded: expandedField == .patterns,
                            isEnabled: !store.state.isSaving,
                            onToggle: { toggleField(.patterns) }
                        ) {
                            TextField(
                                "execution_rules.field.patterns_hint",
                                text: $patternsInput,
                                axis: .vertical
                            )
                            .lineLimit(4...6)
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
                        .id(ExecutionRuleEditableField.patterns)
                    }

                    Section {
                        Button {
                            collapseExpandedField()
                            Task { await handleSave() }
                        } label: {
                            HStack(spacing: 8) {
                                if store.state.isSaving {
                                    ProgressView()
                                        .controlSize(.small)
                                }
                                Text("execution_rules.action.save")
                                    .fontWeight(.semibold)
                            }
                            .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(store.state.isSaving || !hasInitializedForm)
                        .listRowBackground(Color.clear)
                        .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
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
        .navigationBarBackButtonHidden(hasUnsavedChanges)
        .toolbar {
            if hasUnsavedChanges {
                ToolbarItem(placement: ZafiroToolbarPlacement.leading) {
                    Button {
                        collapseExpandedField()
                        isDiscardAlertPresented = true
                    } label: {
                        Label("common.back", systemImage: "chevron.backward")
                    }
                    .disabled(store.state.isSaving)
                }
            }

            if !isCreating {
                ToolbarItem(placement: ZafiroToolbarPlacement.trailing) {
                    Button(role: .destructive) {
                        collapseExpandedField()
                        isDeleteAlertPresented = true
                    } label: {
                        Label("common.delete", systemImage: "trash")
                    }
                    .disabled(!hasInitializedForm || store.state.isSaving)
                }
            }
        }
        .alert(
            Text("execution_rules.discard.title"),
            isPresented: $isDiscardAlertPresented
        ) {
            Button("execution_rules.discard.confirm", role: .destructive) {
                store.dismissError()
                onComplete()
            }
            Button("execution_rules.discard.keep_editing", role: .cancel) {}
        } message: {
            Text(verbatim: discardMessage)
        }
        .alert(
            Text("execution_rules.delete_dialog.title"),
            isPresented: $isDeleteAlertPresented
        ) {
            Button("common.delete", role: .destructive) {
                Task { await handleDelete() }
            }
            Button("common.cancel", role: .cancel) {}
        } message: {
            let trimmedName = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
            Text("execution_rules.delete_dialog.message \(trimmedName)")
        }
        .task {
            await initializeFormIfNeeded()
        }
        .onDisappear {
            focusTask?.cancel()
            focusTask = nil
        }
    }

    private func toggleField(_ field: ExecutionRuleEditableField) {
        if expandedField == field {
            collapseExpandedField()
        } else {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = field
            }
            scheduleFocus(for: field)
        }
    }

    private func scheduleFocus(for field: ExecutionRuleEditableField) {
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
            return Text("execution_rules.editor.title_create")
        }
        let trimmed = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? Text("settings.execution_rules.title") : Text(verbatim: trimmed)
    }

    private func initializeFormIfNeeded() async {
        guard !hasInitializedForm else { return }
        store.dismissError()

        switch mode {
        case .create:
            nameInput = ""
            enabledMode = .always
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
            enabledMode = existing.enabledMode
            patternsInput = existing.patterns.joined(separator: "\n")
            initialSnapshot = currentSnapshot
            isMissingRecord = false
            hasInitializedForm = true
        }
    }

    private func handleSave() async {
        let normalizedName = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedPatterns = ExecutionRuleValidation.normalizePatterns(patternsInput)

        nameInput = normalizedName
        patternsInput = normalizedPatterns.joined(separator: "\n")

        let nextNameError: String? = normalizedName.isEmpty
            ? "execution_rules.error.name_required"
            : nil
        let nextPatternsError: String? = normalizedPatterns.isEmpty
            ? "execution_rules.error.patterns_required"
            : nil

        nameErrorKey = nextNameError
        patternsErrorKey = nextPatternsError

        if nextNameError != nil || nextPatternsError != nil {
            pendingScrollField = nextNameError != nil ? .name : .patterns
            scrollRequestId &+= 1
            return
        }

        collapseExpandedField()
        let succeeded: Bool
        switch mode {
        case .create:
            succeeded = await store.createRule(
                name: normalizedName,
                enabledMode: enabledMode,
                patterns: normalizedPatterns
            )
        case .edit(let ruleId):
            succeeded = await store.updateRule(
                id: ruleId,
                name: normalizedName,
                enabledMode: enabledMode,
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
