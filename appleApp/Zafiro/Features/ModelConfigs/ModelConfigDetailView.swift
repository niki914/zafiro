import SwiftUI
@preconcurrency import ZafiroCore

struct ModelConfigDetailView: View {
    @State private var store: ModelConfigDetailStore

    init(
        mode: ModelConfigDetailMode,
        container: AppContainer,
        onComplete: @escaping (ModelConfigDetailStore.CompletionAction) -> Void
    ) {
        _store = State(
            initialValue: container.makeModelConfigDetailStore(
                mode: mode,
                onComplete: onComplete
            )
        )
    }

    var body: some View {
        Form {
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

            if let factsBanner = store.state.factsAutoFilledBanner {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "sparkles")
                            .foregroundStyle(.tint)
                        VStack(alignment: .leading, spacing: 2) {
                            Text("model_detail.facts.autofilled_title")
                                .font(.caption.weight(.semibold))
                            Text(factsBanner)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Button {
                            store.send(.dismissFactsBanner)
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            identitySection
            connectionSection
            protocolSection
        }
        .formStyle(.grouped)
        .navigationTitle(navigationTitle)
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
        .modelConfigSoftTopScrollEdge()
        .navigationBarBackButtonHidden(store.state.hasUnsavedChanges)
        .toolbar {
            if store.state.hasUnsavedChanges {
                ToolbarItem(placement: leadingToolbarPlacement) {
                    Button {
                        store.send(.requestNavigateBack)
                    } label: {
                        Label("common.back", systemImage: "chevron.backward")
                    }
                }
            }

            ToolbarItemGroup(placement: trailingToolbarPlacement) {
                if store.state.isSaving {
                    ProgressView()
                } else {
                    Button("common.save") {
                        store.send(.save)
                    }
                    .fontWeight(.semibold)
                    .disabled(!store.state.isLoaded)
                }

                if store.state.canDelete {
                    Menu {
                        Button(role: .destructive) {
                            store.send(.requestDelete)
                        } label: {
                            Label("model_detail.action.delete", systemImage: "trash")
                        }
                    } label: {
                        Image(systemName: "ellipsis")
                            .accessibilityLabel(Text("chat.toolbar.more"))
                    }
                    .disabled(store.state.isSaving)
                }
            }
        }
        .sheet(
            isPresented: Binding(
                get: { store.state.isModelCatalogSheetPresented },
                set: { presented in
                    if !presented {
                        store.send(.dismissModelCatalogSheet)
                    }
                }
            ),
            onDismiss: {
                store.send(.modelCatalogSheetDidDismiss)
            }
        ) {
            ModelCatalogSheet(store: store)
        }
        .alert(
            Text("model_detail.endpoint_mismatch.title"),
            isPresented: Binding(
                get: { store.state.pendingEndpointMismatch != nil },
                set: { presented in
                    if !presented {
                        store.send(.cancelEndpointMismatch)
                    }
                }
            )
        ) {
            if let mismatch = store.state.pendingEndpointMismatch {
                Button(
                    mismatch.origin == .save
                        ? LocalizedStringKey("model_detail.endpoint_mismatch.rewrite_and_save")
                        : LocalizedStringKey("model_detail.endpoint_mismatch.rewrite_and_switch")
                ) {
                    store.send(.confirmEndpointMismatchRewrite)
                }
                Button(
                    mismatch.origin == .save
                        ? LocalizedStringKey("model_detail.endpoint_mismatch.keep_and_save")
                        : LocalizedStringKey("model_detail.endpoint_mismatch.keep_and_switch")
                ) {
                    store.send(.keepEndpointOnMismatch)
                }
                Button("common.cancel", role: .cancel) {
                    store.send(.cancelEndpointMismatch)
                }
            }
        } message: {
            if let mismatch = store.state.pendingEndpointMismatch {
                Text(
                    "model_detail.endpoint_mismatch.message \(mismatch.targetProtocol.wireId) \(mismatch.currentEndpoint) \(mismatch.expectedEndpoint)"
                )
            }
        }
        .alert(
            Text("model_detail.facts.overwrite_title"),
            isPresented: Binding(
                get: { store.state.pendingFactsBackfillPrompt != nil },
                set: { presented in
                    if !presented {
                        store.send(.cancelFactsBackfill)
                    }
                }
            )
        ) {
            Button("model_detail.facts.overwrite_confirm") {
                store.send(.confirmFactsBackfill)
            }
            Button("common.cancel", role: .cancel) {
                store.send(.cancelFactsBackfill)
            }
        } message: {
            if let prompt = store.state.pendingFactsBackfillPrompt {
                Text(factsPromptMessage(prompt))
            }
        }
        .alert(
            Text("model_detail.discard.title"),
            isPresented: Binding(
                get: { store.state.isDiscardConfirmationPresented },
                set: { presented in
                    if !presented {
                        store.send(.cancelDiscardChanges)
                    }
                }
            )
        ) {
            Button("model_detail.discard.confirm", role: .destructive) {
                store.send(.confirmDiscardChanges)
            }
            Button("model_detail.discard.keep_editing", role: .cancel) {
                store.send(.cancelDiscardChanges)
            }
        } message: {
            Text("model_detail.discard.message")
        }
        .alert(
            Text("model_configs.delete_confirm.title"),
            isPresented: Binding(
                get: { store.state.isDeleteConfirmationPresented },
                set: { presented in
                    if !presented {
                        store.send(.cancelDelete)
                    }
                }
            )
        ) {
            Button("common.delete", role: .destructive) {
                store.send(.confirmDelete)
            }
            Button("common.cancel", role: .cancel) {
                store.send(.cancelDelete)
            }
        } message: {
            let displayName = store.state.nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
            if displayName.isEmpty {
                Text("model_configs.delete_confirm.message_generic")
            } else {
                Text("model_configs.delete_confirm.message \(displayName)")
            }
        }
        .task {
            store.send(.onAppear)
        }
        .onDisappear {
            store.send(.onDisappear)
        }
    }

    // MARK: - Section 1: Identity (Name / Prompt / Proxy)

    private var identitySection: some View {
        Section("model_detail.section.identity") {
            VStack(alignment: .leading, spacing: 4) {
                Text("model_detail.field.name")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                TextField(
                    "model_detail.placeholder.name",
                    text: Binding(
                        get: { store.state.nameInput },
                        set: { store.send(.updateName($0)) }
                    )
                )
                .disabled(store.state.isSaving)
                errorLabel(store.state.nameError)
            }

            NavigationLink {
                PerConfigPromptEditorDestination(
                    initialText: store.state.promptInput,
                    onSave: { newPrompt in
                        store.send(.updatePrompt(newPrompt))
                    }
                )
            } label: {
                LabeledContent("model_detail.field.prompt", value: promptStateLabel)
            }
            .disabled(store.state.isSaving)

            VStack(alignment: .leading, spacing: 4) {
                Text("model_detail.field.proxy")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                TextField(
                    "model_detail.placeholder.proxy",
                    text: Binding(
                        get: { store.state.proxyInput },
                        set: { store.send(.updateProxy($0)) }
                    )
                )
                .font(.body.monospaced())
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                .keyboardType(.URL)
                #endif
                .disabled(store.state.isSaving)
                errorLabel(store.state.proxyError)
            }
        }
    }

    // MARK: - Section 2: Connection (API Key / Model + Catalog / Endpoint / Headers)

    private var connectionSection: some View {
        Section("model_detail.section.connection") {
            VStack(alignment: .leading, spacing: 4) {
                Text("model_detail.field.api_key")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                HStack(spacing: 8) {
                    Group {
                        if store.state.isApiKeyVisible {
                            TextField(
                                "model_detail.placeholder.api_key",
                                text: Binding(
                                    get: { store.state.apiKeyInput },
                                    set: { store.send(.updateApiKey($0)) }
                                )
                            )
                        } else {
                            SecureField(
                                "model_detail.placeholder.api_key",
                                text: Binding(
                                    get: { store.state.apiKeyInput },
                                    set: { store.send(.updateApiKey($0)) }
                                )
                            )
                        }
                    }
                    .font(.body.monospaced())
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .disabled(store.state.isSaving)

                    Button {
                        store.send(.toggleApiKeyVisibility)
                    } label: {
                        Image(systemName: store.state.isApiKeyVisible ? "eye.slash" : "eye")
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .disabled(store.state.isSaving)
                    .accessibilityLabel(
                        Text(
                            store.state.isApiKeyVisible
                                ? "model_detail.api_key.hide"
                                : "model_detail.api_key.show"
                        )
                    )
                }
                errorLabel(store.state.apiKeyError)
            }

            VStack(alignment: .leading, spacing: 4) {
                Text("model_detail.field.model")
                    .font(.caption)
                    .foregroundStyle(.secondary)

                HStack(spacing: 8) {
                    TextField(
                        store.state.exampleModelPlaceholder,
                        text: Binding(
                            get: { store.state.modelInput },
                            set: { store.send(.updateModel($0)) }
                        )
                    )
                    .font(.body.monospaced())
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .disabled(store.state.isSaving)

                    Button {
                        store.send(.openModelCatalogSheet)
                    } label: {
                        Image(systemName: "list.bullet")
                            .font(.body.weight(.medium))
                            .foregroundStyle(Color.accentColor)
                    }
                    .buttonStyle(.borderless)
                    .disabled(store.state.isSaving)
                    .accessibilityLabel(Text("model_detail.action.model_catalog"))
                }

                if let modelError = store.state.modelError {
                    errorLabel(modelError)
                } else if store.state.modelInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Text("model_detail.model.example \(store.state.exampleModelPlaceholder)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }

            if store.state.showEndpointSection {
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text("model_detail.field.endpoint")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        if store.state.isPresetEndpointLocked {
                            Image(systemName: "lock.fill")
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                        }
                    }

                    if store.state.isPresetEndpointLocked {
                        Text(store.state.endpointInput)
                            .font(.footnote.monospaced())
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                            .padding(.vertical, 2)
                    } else {
                        TextField(
                            "model_detail.placeholder.endpoint",
                            text: Binding(
                                get: { store.state.endpointInput },
                                set: { store.send(.updateEndpoint($0)) }
                            ),
                            axis: .vertical
                        )
                        .lineLimit(1...4)
                        .font(.body.monospaced())
                        .autocorrectionDisabled()
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                        #endif
                        .disabled(store.state.isSaving)
                    }
                    errorLabel(store.state.endpointError)
                }

                if store.state.showEndpointOverrideToggle {
                    Toggle(
                        isOn: Binding(
                            get: { store.state.isEndpointOverrideEnabled },
                            set: { store.send(.setEndpointOverride($0)) }
                        )
                    ) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("model_detail.field.custom_endpoint")
                            Text(
                                store.state.isEndpointOverrideEnabled
                                    ? LocalizedStringKey("model_detail.custom_endpoint.on")
                                    : LocalizedStringKey("model_detail.custom_endpoint.off")
                            )
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        }
                    }
                    .disabled(store.state.isSaving)
                }
            }

            headersEditor
        }
    }

    // MARK: - Section 3: Protocol & Capabilities (Vision / Protocol / Thinking / Max Tokens / Context Window)

    private var protocolSection: some View {
        Section("model_detail.section.protocol") {
            Toggle(
                "model_detail.field.supports_images",
                isOn: Binding(
                    get: { store.state.supportsImages },
                    set: { store.send(.updateSupportsImages($0)) }
                )
            )
            .disabled(store.state.isSaving)

            VStack(alignment: .leading, spacing: 4) {
                LabeledContent("model_detail.field.protocol") {
                    Menu {
                        ForEach(LlmProtocol.selectableCases, id: \.wireId) { protocolOption in
                            Button {
                                store.send(.selectProtocol(protocolOption))
                            } label: {
                                if store.state.selectedProtocol == protocolOption {
                                    Label(protocolOption.wireId, systemImage: "checkmark")
                                } else {
                                    Text(protocolOption.wireId)
                                }
                            }
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Text(store.state.selectedProtocol.wireId)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                            Image(systemName: "chevron.up.chevron.down")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                    }
                    .disabled(store.state.isSaving)
                }
                Text("model_detail.protocol.hint")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            VStack(alignment: .leading, spacing: 4) {
                Picker(
                    "model_detail.field.thinking_level",
                    selection: Binding(
                        get: { store.state.thinkingLevelWire },
                        set: { store.send(.updateThinkingLevel($0)) }
                    )
                ) {
                    ForEach(ThinkingLevelOption.allOptions) { option in
                        Text(LocalizedStringKey(option.localizationKey)).tag(option.wireValue)
                    }
                }
                .disabled(store.state.isSaving)
                Text("model_detail.thinking.hint")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }

            VStack(alignment: .leading, spacing: 4) {
                Text("model_detail.field.max_tokens")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                TextField(
                    "model_detail.placeholder.max_tokens",
                    text: Binding(
                        get: { store.state.maxTokensInput },
                        set: { store.send(.updateMaxTokens($0)) }
                    )
                )
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                #endif
                .disabled(store.state.isSaving)
                errorLabel(store.state.maxTokensError)
            }

            VStack(alignment: .leading, spacing: 4) {
                Text("model_detail.field.context_window")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                TextField(
                    "model_detail.placeholder.context_window",
                    text: Binding(
                        get: { store.state.contextWindowInput },
                        set: { store.send(.updateContextWindow($0)) }
                    )
                )
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                #endif
                .disabled(store.state.isSaving)
                errorLabel(store.state.contextWindowError)
            }
        }
    }

    // MARK: - Helpers

    private var headersEditor: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("model_detail.field.headers")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Spacer()
                Button {
                    store.send(.addHeaderRow)
                } label: {
                    Label("model_detail.action.add_header", systemImage: "plus.circle")
                        .font(.caption.weight(.medium))
                }
                .buttonStyle(.borderless)
                .disabled(store.state.isSaving)
            }

            if store.state.headerRows.isEmpty {
                Text("model_detail.headers.empty")
                    .font(.caption)
                    .foregroundStyle(.tertiary)
            } else {
                ForEach(store.state.headerRows) { row in
                    HStack(alignment: .center, spacing: 8) {
                        VStack(spacing: 6) {
                            TextField(
                                "model_detail.placeholder.header_key",
                                text: Binding(
                                    get: { row.key },
                                    set: { store.send(.updateHeaderKey(id: row.id, value: $0)) }
                                )
                            )
                            .font(.footnote.monospaced())
                            .autocorrectionDisabled()
                            #if os(iOS)
                            .textInputAutocapitalization(.never)
                            #endif
                            .disabled(store.state.isSaving)

                            TextField(
                                "model_detail.placeholder.header_value",
                                text: Binding(
                                    get: { row.value },
                                    set: { store.send(.updateHeaderValue(id: row.id, value: $0)) }
                                )
                            )
                            .font(.footnote.monospaced())
                            .autocorrectionDisabled()
                            #if os(iOS)
                            .textInputAutocapitalization(.never)
                            #endif
                            .disabled(store.state.isSaving)
                        }

                        Button(role: .destructive) {
                            store.send(.removeHeaderRow(id: row.id))
                        } label: {
                            Image(systemName: "minus.circle.fill")
                                .foregroundStyle(.red)
                        }
                        .buttonStyle(.plain)
                        .disabled(store.state.isSaving)
                        .accessibilityLabel(Text("common.delete"))
                    }
                    .padding(10)
                    .background(.quaternary.opacity(0.45), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                }
            }

            errorLabel(store.state.headersError)
        }
    }

    @ViewBuilder
    private func errorLabel(_ message: String?) -> some View {
        if let message, !message.isEmpty {
            Text(message)
                .font(.caption)
                .foregroundStyle(.red)
        }
    }

    private var promptStateLabel: String {
        let trimmed = store.state.promptInput.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty
            ? String(localized: "model_detail.prompt.state_global")
            : String(localized: "model_detail.prompt.state_custom")
    }

    private var navigationTitle: Text {
        if store.state.isCreating {
            if let preset = store.state.preset {
                return Text(preset.brandName)
            }
            return Text("model_detail.title.new")
        }
        let trimmed = store.state.nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? Text("model_detail.title.edit") : Text(trimmed)
    }

    private func factsPromptMessage(_ prompt: PendingFactsBackfillPrompt) -> String {
        var parts: [String] = []
        if let windowTokens = prompt.windowTokens {
            parts.append(
                String(localized: "model_detail.facts.context_window_part \(TokenCountValidator.formatCompact(windowTokens))")
            )
        }
        if let maxOutputTokens = prompt.maxOutputTokens {
            parts.append(
                String(localized: "model_detail.facts.max_tokens_part \(TokenCountValidator.formatCompact(maxOutputTokens))")
            )
        }
        return String(localized: "model_detail.facts.overwrite_message \(prompt.modelId) \(parts.joined(separator: " · "))")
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

private struct PerConfigPromptEditorDestination: View {
    @Environment(\.dismiss) private var dismiss

    let initialText: String
    let onSave: (String) -> Void

    var body: some View {
        PromptEditorView.perConfig(
            initialText: initialText,
            onSave: onSave,
            onDone: { dismiss() }
        )
    }
}
