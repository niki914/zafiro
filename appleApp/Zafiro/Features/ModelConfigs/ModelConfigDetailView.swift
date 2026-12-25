import SwiftUI
@preconcurrency import ZafiroCore

struct ModelConfigDetailView: View {
    @State private var store: ModelConfigDetailStore
    @State private var expandedField: ModelConfigField? = nil
    @State private var focusTask: Task<Void, Never>? = nil
    @FocusState private var focusedField: ModelConfigField?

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
        ScrollViewReader { scrollProxy in
            Form {
                SettingsPageDescriptionSection("model_detail.description")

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
            .onChange(of: store.state.focusRequestId) { _, _ in
                guard let field = store.state.requestedFocusField else { return }
                withAnimation(.snappy(duration: 0.25)) {
                    expandedField = field
                    scrollProxy.scrollTo(field, anchor: .center)
                }
                scheduleFocus(for: field)
            }
        }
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
                        collapseExpandedField()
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
                        collapseExpandedField()
                        store.send(.save)
                    }
                    .fontWeight(.semibold)
                    .disabled(!store.state.isLoaded)
                }

                if !store.state.isCreating {
                    Menu {
                        if store.state.canDelete {
                            Button(role: .destructive) {
                                collapseExpandedField()
                                store.send(.requestDelete)
                            } label: {
                                Label("model_detail.action.delete", systemImage: "trash")
                            }
                        } else {
                            Button(role: .destructive) {
                            } label: {
                                Text("model_detail.action.delete")
                                Text("model_detail.delete.active_disabled_reason")
                                Image(systemName: "trash")
                            }
                            .disabled(true)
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
            focusTask?.cancel()
            focusTask = nil
            store.send(.onDisappear)
        }
    }

    // MARK: - Section 1: Identity (Name / Prompt / Proxy)

    private var identitySection: some View {
        Section("model_detail.section.identity") {
            ExpandableFormFieldRow(
                field: .name,
                titleKey: "model_detail.field.name",
                errorMessage: store.state.nameError,
                isExpanded: expandedField == .name,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.name) }
            ) {
                TextField(
                    "model_detail.placeholder.name",
                    text: Binding(
                        get: { store.state.nameInput },
                        set: { store.send(.updateName($0)) }
                    )
                )
                .focused($focusedField, equals: .name)
                .disabled(store.state.isSaving)
                .modifier(ExpandedEditorFieldStyle())
            }
            .id(ModelConfigField.name)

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

            ExpandableFormFieldRow(
                field: .proxy,
                titleKey: "model_detail.field.proxy",
                errorMessage: store.state.proxyError,
                isExpanded: expandedField == .proxy,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.proxy) }
            ) {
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
                .focused($focusedField, equals: .proxy)
                .disabled(store.state.isSaving)
                .modifier(ExpandedEditorFieldStyle())
            }
            .id(ModelConfigField.proxy)
        }
    }

    // MARK: - Section 2: Connection (API Key / Model + Catalog / Endpoint / Headers)

    private var connectionSection: some View {
        Section("model_detail.section.connection") {
            ExpandableFormFieldRow(
                field: .apiKey,
                titleKey: "model_detail.field.api_key",
                errorMessage: store.state.apiKeyError,
                isExpanded: expandedField == .apiKey,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.apiKey) }
            ) {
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
                    .focused($focusedField, equals: .apiKey)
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
                .modifier(ExpandedEditorFieldStyle())
            }
            .id(ModelConfigField.apiKey)

            ExpandableFormFieldRow(
                field: .model,
                titleKey: "model_detail.field.model",
                errorMessage: store.state.modelError,
                isExpanded: expandedField == .model,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.model) }
            ) {
                VStack(alignment: .leading, spacing: 6) {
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
                        .focused($focusedField, equals: .model)
                        .disabled(store.state.isSaving)
                        .modifier(ExpandedEditorFieldStyle())

                        Button {
                            collapseExpandedField()
                            store.send(.openModelCatalogSheet)
                        } label: {
                            Image(systemName: "list.bullet")
                                .font(.body.weight(.medium))
                                .foregroundStyle(Color.accentColor)
                                .frame(width: 34, height: 34)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.borderless)
                        .disabled(store.state.isSaving)
                        .accessibilityLabel(Text("model_detail.action.model_catalog"))
                    }

                    if trimmed(store.state.modelInput).isEmpty {
                        Text("model_detail.model.example \(store.state.exampleModelPlaceholder)")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .id(ModelConfigField.model)

            if store.state.showEndpointSection {
                ExpandableFormFieldRow(
                    field: .endpoint,
                    titleKey: "model_detail.field.endpoint",
                    isLocked: store.state.isPresetEndpointLocked,
                    errorMessage: store.state.endpointError,
                    isExpanded: expandedField == .endpoint,
                    isEnabled: !store.state.isSaving,
                    onToggle: { toggleField(.endpoint) }
                ) {
                    if store.state.isPresetEndpointLocked {
                        Text(store.state.endpointInput)
                            .font(.footnote.monospaced())
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .modifier(ExpandedEditorFieldStyle())
                    } else {
                        TextField(
                            "model_detail.placeholder.endpoint",
                            text: Binding(
                                get: { store.state.endpointInput },
                                set: { store.send(.updateEndpoint($0)) }
                            ),
                            axis: .vertical
                        )
                        .lineLimit(2...6)
                        .font(.body.monospaced())
                        .autocorrectionDisabled()
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                        #endif
                        .focused($focusedField, equals: .endpoint)
                        .disabled(store.state.isSaving)
                        .modifier(ExpandedEditorFieldStyle())
                    }
                }
                .id(ModelConfigField.endpoint)

                if store.state.showEndpointOverrideToggle {
                    HStack(alignment: .center, spacing: 12) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("model_detail.field.custom_endpoint")
                                .foregroundStyle(.primary)
                            Text(
                                store.state.isEndpointOverrideEnabled
                                    ? LocalizedStringKey("model_detail.custom_endpoint.on")
                                    : LocalizedStringKey("model_detail.custom_endpoint.off")
                            )
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        }

                        Spacer(minLength: 8)

                        Toggle(
                            "model_detail.field.custom_endpoint",
                            isOn: Binding(
                                get: { store.state.isEndpointOverrideEnabled },
                                set: { enabled in
                                    collapseExpandedField()
                                    store.send(.setEndpointOverride(enabled))
                                }
                            )
                        )
                        .labelsHidden()
                    }
                    .contentShape(Rectangle())
                    .onTapGesture {
                        guard !store.state.isSaving else { return }
                        collapseExpandedField()
                        store.send(.setEndpointOverride(!store.state.isEndpointOverrideEnabled))
                    }
                    .disabled(store.state.isSaving)
                }
            }

            ExpandableFormFieldRow(
                field: .headers,
                titleKey: "model_detail.field.headers",
                errorMessage: store.state.headersError,
                isExpanded: expandedField == .headers,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.headers) }
            ) {
                TextField(
                    "model_detail.placeholder.headers",
                    text: Binding(
                        get: { store.state.headersInput },
                        set: { store.send(.updateHeaders($0)) }
                    ),
                    axis: .vertical
                )
                .lineLimit(4...10)
                .font(.body.monospaced())
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                #endif
                .focused($focusedField, equals: .headers)
                .disabled(store.state.isSaving)
                .modifier(ExpandedEditorFieldStyle())
            }
            .id(ModelConfigField.headers)
        }
    }

    // MARK: - Section 3: Protocol & Capabilities (Vision / Protocol / Thinking / Max Tokens / Context Window)

    private var protocolSection: some View {
        Section("model_detail.section.protocol") {
            HStack(alignment: .center, spacing: 12) {
                Text("model_detail.field.supports_images")
                    .foregroundStyle(.primary)

                Spacer(minLength: 8)

                Toggle(
                    "model_detail.field.supports_images",
                    isOn: Binding(
                        get: { store.state.supportsImages },
                        set: { enabled in
                            collapseExpandedField()
                            store.send(.updateSupportsImages(enabled))
                        }
                    )
                )
                .labelsHidden()
            }
            .contentShape(Rectangle())
            .onTapGesture {
                guard !store.state.isSaving else { return }
                collapseExpandedField()
                store.send(.updateSupportsImages(!store.state.supportsImages))
            }
            .disabled(store.state.isSaving)

            HStack(alignment: .center, spacing: 12) {
                Text("model_detail.field.protocol")
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .layoutPriority(1)

                Spacer(minLength: 8)

                Menu {
                    ForEach(selectableProtocols, id: \.wireId) { protocolOption in
                        Button {
                            collapseExpandedField()
                            store.send(.selectProtocol(protocolOption))
                        } label: {
                            if protocolOption == store.state.selectedProtocol {
                                Label(protocolOption.wireId, systemImage: "checkmark")
                            } else {
                                Text(protocolOption.wireId)
                            }
                        }
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(store.state.selectedProtocol.wireId)
                            .font(.body)
                            .lineLimit(1)
                            .truncationMode(.tail)
                        Image(systemName: "chevron.up.chevron.down")
                            .font(.caption.weight(.medium))
                    }
                    .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
                .disabled(store.state.isSaving)
            }
            .disabled(store.state.isSaving)

            Picker(
                "model_detail.field.thinking_level",
                selection: Binding(
                    get: { store.state.thinkingLevelWire },
                    set: { newLevel in
                        collapseExpandedField()
                        store.send(.updateThinkingLevel(newLevel))
                    }
                )
            ) {
                ForEach(ThinkingLevelOption.allOptions) { option in
                    Text(LocalizedStringKey(option.localizationKey)).tag(option.wireValue)
                }
            }
            .disabled(store.state.isSaving)

            ExpandableFormFieldRow(
                field: .maxTokens,
                titleKey: "model_detail.field.max_tokens",
                errorMessage: store.state.maxTokensError,
                isExpanded: expandedField == .maxTokens,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.maxTokens) }
            ) {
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
                .focused($focusedField, equals: .maxTokens)
                .disabled(store.state.isSaving)
                .modifier(ExpandedEditorFieldStyle())
            }
            .id(ModelConfigField.maxTokens)

            ExpandableFormFieldRow(
                field: .contextWindow,
                titleKey: "model_detail.field.context_window",
                errorMessage: store.state.contextWindowError,
                isExpanded: expandedField == .contextWindow,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.contextWindow) }
            ) {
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
                .focused($focusedField, equals: .contextWindow)
                .disabled(store.state.isSaving)
                .modifier(ExpandedEditorFieldStyle())
            }
            .id(ModelConfigField.contextWindow)
        }
    }

    // MARK: - Helpers

    private func toggleField(_ field: ModelConfigField) {
        if expandedField == field {
            collapseExpandedField()
        } else {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = field
            }
            scheduleFocus(for: field)
        }
    }

    private func scheduleFocus(for field: ModelConfigField) {
        focusTask?.cancel()
        guard shouldAutoFocus(field) else {
            focusedField = nil
            return
        }
        focusTask = Task { @MainActor in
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

    private func shouldAutoFocus(_ field: ModelConfigField) -> Bool {
        if field == .endpoint && store.state.isPresetEndpointLocked { return false }
        return true
    }

    private var selectableProtocols: [LlmProtocol] {
        var cases = LlmProtocol.selectableCases
        if store.state.selectedProtocol == .deepSeek && !cases.contains(.deepSeek) {
            cases.append(.deepSeek)
        }
        return cases
    }

    private func trimmed(_ value: String) -> String {
        value.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var promptStateLabel: String {
        let value = trimmed(store.state.promptInput)
        return value.isEmpty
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
        let value = trimmed(store.state.nameInput)
        return value.isEmpty ? Text("model_detail.title.edit") : Text(value)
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

private struct ExpandedEditorFieldStyle: ViewModifier {
    func body(content: Content) -> some View {
        content
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(.quaternary.opacity(0.45), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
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
