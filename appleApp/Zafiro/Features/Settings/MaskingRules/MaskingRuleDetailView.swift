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

    @State private var isDiscardAlertPresented: Bool = false
    @State private var isDeleteAlertPresented: Bool = false
    @State private var hasInitializedForm: Bool = false
    @State private var isMissingRecord: Bool = false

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
        Form {
            SettingsPageDescriptionSection("masking_rules.editor.description")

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
                        HStack(spacing: 12) {
                            ProgressView()
                            Text("masking_rules.loading")
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 4)
                    }
                } else if isMissingRecord {
                    Section {
                        ContentUnavailableView {
                            Label("masking_rules.empty.title", systemImage: "eye.slash")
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
                        Text("masking_rules.field.name")
                            .font(.subheadline.weight(.medium))
                        TextField("masking_rules.field.name_hint", text: $nameInput)
                            .focused($focusedField, equals: .name)
                            .disabled(store.state.isSaving)
                            .onChange(of: nameInput) { _, _ in
                                nameErrorKey = nil
                                store.dismissError()
                            }
                        if let nameErrorKey {
                            Text(LocalizedStringKey(nameErrorKey))
                                .font(.caption)
                                .foregroundStyle(.red)
                        }
                    }

                    Toggle("masking_rules.field.enabled", isOn: $enabled)
                        .disabled(store.state.isSaving)
                        .onChange(of: enabled) { _, _ in
                            store.dismissError()
                        }
                }

                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("masking_rules.field.kind")
                            .font(.subheadline.weight(.medium))
                        TextField("masking_rules.field.kind_hint", text: $kindInput)
                            .font(.body.monospaced())
                            .autocorrectionDisabled()
                            #if os(iOS)
                            .textInputAutocapitalization(.characters)
                            #endif
                            .focused($focusedField, equals: .kind)
                            .disabled(store.state.isSaving)
                            .onChange(of: kindInput) { _, _ in
                                kindErrorKey = nil
                                store.dismissError()
                            }
                        if let kindErrorKey {
                            Text(LocalizedStringKey(kindErrorKey))
                                .font(.caption)
                                .foregroundStyle(.red)
                        } else {
                            Text("masking_rules.field.kind_description")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                Section {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("masking_rules.field.patterns")
                            .font(.subheadline.weight(.medium))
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
                        .onChange(of: patternsInput) { _, _ in
                            patternsErrorKey = nil
                            store.dismissError()
                        }
                        if let patternsErrorKey {
                            Text(LocalizedStringKey(patternsErrorKey))
                                .font(.caption)
                                .foregroundStyle(.red)
                        } else {
                            Text("masking_rules.field.patterns_description")
                                .font(.caption)
                                .foregroundStyle(.secondary)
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
                                Label("masking_rules.action.delete", systemImage: "trash")
                                Spacer()
                            }
                        }
                        .disabled(store.state.isSaving || !hasInitializedForm)
                    }
                }
            }
        }
        .formStyle(.grouped)
        .modifier(MaskingDetailSoftTopScrollEdgeModifier())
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
            Text("masking_rules.discard.title"),
            isPresented: $isDiscardAlertPresented
        ) {
            Button("masking_rules.discard.confirm", role: .destructive) {
                store.dismissError()
                onComplete()
            }
            Button("masking_rules.discard.keep_editing", role: .cancel) {}
        } message: {
            Text("masking_rules.discard.message")
        }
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
                focusedField = .name
            } else if nextKindError != nil {
                focusedField = .kind
            } else {
                focusedField = .patterns
            }
            return
        }

        focusedField = nil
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

private struct MaskingDetailSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
