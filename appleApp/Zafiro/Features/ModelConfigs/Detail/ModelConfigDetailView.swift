import SwiftUI
@preconcurrency import ZafiroCore

struct ModelConfigDetailView: View {
    @State var store: ModelConfigDetailStore
    @State var expandedField: ModelConfigField? = nil
    @State var focusTask: Task<Void, Never>? = nil
    @FocusState var focusedField: ModelConfigField?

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

                ZafiroSettingsInlineErrorSection(message: store.state.inlineError)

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
                                ZafiroOutsideTapDismissGate.markInteractiveTap()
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
        .zafiroSoftTopScrollEdge()
        .zafiroEditableDetailChrome(
            hasUnsavedChanges: store.state.hasUnsavedChanges,
            isSaving: store.state.isSaving,
            isSaveDisabled: !store.state.isLoaded,
            discardTitleKey: "model_detail.discard.title",
            discardMessageKey: "model_detail.discard.message",
            discardConfirmKey: "model_detail.discard.confirm",
            discardCancelKey: "model_detail.discard.keep_editing",
            deleteAction: store.state.isCreating
                ? nil
                : ZafiroSettingsDeleteAction(
                    titleKey: "model_detail.action.delete",
                    isEnabled: store.state.canDelete,
                    disabledReasonKey: store.state.canDelete
                        ? nil
                        : "model_detail.delete.active_disabled_reason",
                    onRequestDelete: { store.send(.requestDelete) }
                ),
            onBeforeToolbarAction: { collapseExpandedField() },
            onSave: { store.send(.save) },
            onDiscard: { store.send(.confirmDiscardChanges) }
        )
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

    func toggleField(_ field: ModelConfigField) {
        if expandedField == field {
            collapseExpandedField()
        } else {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = field
            }
            scheduleFocus(for: field)
        }
    }

    func scheduleFocus(for field: ModelConfigField) {
        focusTask?.cancel()
        guard shouldAutoFocus(field) else {
            focusedField = nil
            return
        }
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

    func collapseExpandedField() {
        focusTask?.cancel()
        focusTask = nil
        focusedField = nil
        if expandedField != nil {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = nil
            }
        }
    }

    func trimmed(_ value: String) -> String {
        value.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func shouldAutoFocus(_ field: ModelConfigField) -> Bool {
        if field == .endpoint && store.state.isPresetEndpointLocked { return false }
        return true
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
}
