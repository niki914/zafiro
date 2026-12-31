import Foundation
@preconcurrency import ZafiroCore

extension ModelConfigDetailStore {
    func send(_ intent: Intent) {
        switch intent {
        case .onAppear:
            guard !state.isLoaded && !state.isLoading else { return }
            Task { [weak self] in
                await self?.loadInitialState()
            }

        case .onDisappear:
            catalogTask?.cancel()

        case .updateName(let value):
            state.nameInput = value
            state.nameError = nil
            state.inlineError = nil

        case .setEndpointOverride(let enabled):
            state.isEndpointOverrideEnabled = enabled
            if !enabled, let preset = state.preset {
                let targetEndpoint = EndpointInference.shared.replaceSuffix(
                    currentEndpoint: preset.officialEndpoint,
                    protocol: state.selectedProtocol
                )
                state.endpointInput = targetEndpoint
            } else if enabled && state.endpointInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
                      let preset = state.preset {
                state.endpointInput = preset.officialEndpoint
            }
            state.endpointError = nil
            state.inlineError = nil

        case .updateEndpoint(let value):
            state.endpointInput = value
            state.endpointError = nil
            state.inlineError = nil

        case .updateApiKey(let value):
            state.apiKeyInput = value
            state.apiKeyError = nil
            state.inlineError = nil

        case .toggleApiKeyVisibility:
            state.isApiKeyVisible.toggle()

        case .selectProtocol(let newProtocol):
            handleProtocolSelection(newProtocol)

        case .updateModel(let value):
            state.modelInput = value
            state.modelError = nil
            state.inlineError = nil

        case .updateSupportsImages(let enabled):
            state.supportsImages = enabled

        case .updateThinkingLevel(let wireValue):
            state.thinkingLevelWire = wireValue

        case .updateMaxTokens(let value):
            state.maxTokensInput = value
            state.maxTokensError = nil
            state.inlineError = nil

        case .updateContextWindow(let value):
            state.contextWindowInput = value
            state.contextWindowError = nil
            state.inlineError = nil

        case .updateProxy(let value):
            state.proxyInput = value
            state.proxyError = nil
            state.inlineError = nil

        case .updateHeaders(let value):
            state.headersInput = value
            state.headersError = nil
            state.inlineError = nil

        case .updatePrompt(let value):
            state.promptInput = value
            state.inlineError = nil

        case .openModelCatalogSheet:
            state.catalogSearchQuery = ""
            if case .loading = state.catalogFetchStatus {
            } else {
                state.catalogFetchStatus = .idle
            }
            state.isModelCatalogSheetPresented = true

        case .autoFetchCatalogIfNeeded:
            guard state.availableModels.isEmpty,
                  state.catalogFetchStatus == .idle,
                  !state.resolvedEndpoint().isEmpty,
                  !LlmConfigSanitizer.shared.sanitizeApiKey(raw: state.apiKeyInput).isEmpty
            else { return }
            startCatalogFetch()

        case .dismissModelCatalogSheet:
            state.isModelCatalogSheetPresented = false

        case .modelCatalogSheetDidDismiss:
            if let deferred = state.deferredFactsBackfillPrompt {
                state.deferredFactsBackfillPrompt = nil
                state.pendingFactsBackfillPrompt = deferred
            }

        case .updateCatalogSearchQuery(let query):
            state.catalogSearchQuery = query

        case .refreshModelCatalog:
            startCatalogFetch()

        case .selectCatalogModel(let modelId):
            handleSelectCatalogModel(modelId)

        case .openAddCustomModelAlert:
            state.customModelIdDraft = ""
            state.isAddCustomModelAlertPresented = true

        case .updateCustomModelIdDraft(let value):
            state.customModelIdDraft = value

        case .cancelAddCustomModelAlert:
            state.isAddCustomModelAlertPresented = false
            state.customModelIdDraft = ""

        case .confirmAddCustomModel:
            handleAddCustomModel()

        case .dismissFactsBanner:
            state.factsAutoFilledBanner = nil

        case .confirmFactsBackfill:
            if let prompt = state.pendingFactsBackfillPrompt {
                applyFactsToInputs(windowTokens: prompt.windowTokens, maxOutputTokens: prompt.maxOutputTokens, overwriteExisting: true)
            }
            state.pendingFactsBackfillPrompt = nil

        case .cancelFactsBackfill:
            state.pendingFactsBackfillPrompt = nil

        case .confirmEndpointMismatchRewrite:
            handleConfirmEndpointMismatchRewrite()

        case .keepEndpointOnMismatch:
            handleKeepEndpointOnMismatch()

        case .cancelEndpointMismatch:
            state.pendingEndpointMismatch = nil

        case .save:
            Task { [weak self] in
                await self?.handleSaveIntent()
            }

        case .requestNavigateBack:
            if state.hasUnsavedChanges {
                state.isDiscardConfirmationPresented = true
            } else {
                catalogTask?.cancel()
                onComplete(.discarded)
            }

        case .cancelDiscardChanges:
            state.isDiscardConfirmationPresented = false

        case .confirmDiscardChanges:
            state.isDiscardConfirmationPresented = false
            catalogTask?.cancel()
            onComplete(.discarded)

        case .requestDelete:
            guard state.canDelete else { return }
            state.isDeleteConfirmationPresented = true

        case .cancelDelete:
            state.isDeleteConfirmationPresented = false

        case .confirmDelete:
            state.isDeleteConfirmationPresented = false
            Task { [weak self] in
                await self?.deleteCurrentConfig()
            }
        }
    }

    func clearFieldErrors() {
        state.nameError = nil
        state.endpointError = nil
        state.apiKeyError = nil
        state.modelError = nil
        state.maxTokensError = nil
        state.contextWindowError = nil
        state.proxyError = nil
        state.headersError = nil
        state.inlineError = nil
    }

    private func loadInitialState() async {
        state.isLoading = true
        defer { state.isLoading = false }

        do {
            let document = try await runtime.settings.loadLlmConfigs()
            switch state.mode {
            case .create(let presetId):
                initializeForCreate(document: document, presetId: presetId)
            case .edit(let configId):
                if let existing = document.configs.first(where: { $0.id == configId }) {
                    initializeForEdit(document: document, config: existing)
                } else {
                    initializeForCreate(document: document, presetId: nil)
                }
            }
            state.isLoaded = true
            state.initialSnapshot = state.snapshot()
        } catch {
            let message = error.localizedDescription
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_ModelConfigDetailStore",
                message: "Failed to initialize config detail: \(message)"
            )
            state.inlineError = message
        }
    }

    private func initializeForCreate(document: LlmConfigsDocument, presetId: String?) {
        let preset = ProviderPresetItem.find(id: presetId)
        state.editingConfigId = nil
        state.existingCreatedAt = 0
        state.isActiveConfig = false
        state.preset = preset

        if let preset {
            state.providerId = preset.id
            state.nameInput = uniqueDefaultName(baseName: preset.brandName, existing: document.configs)
            state.isEndpointOverrideEnabled = false
            state.endpointInput = preset.officialEndpoint
            state.selectedProtocol = preset.defaultProtocol
            state.modelInput = preset.initialModelId ?? ""
        } else {
            state.providerId = "custom"
            state.nameInput = uniqueDefaultName(
                baseName: String(localized: "provider_picker.custom.title"),
                existing: document.configs
            )
            state.isEndpointOverrideEnabled = true
            state.endpointInput = ""
            state.selectedProtocol = .openAiChatCompletions
            state.modelInput = ""
        }

        state.apiKeyInput = ""
        state.isApiKeyVisible = false
        state.availableModels = state.modelInput.isEmpty
            ? []
            : [AvailableModelEntry(id: state.modelInput, isRemote: false)]
        state.supportsImages = true
        state.thinkingLevelWire = ""
        state.maxTokensInput = ""
        state.contextWindowInput = ""
        state.proxyInput = ""
        state.headersInput = ""
        state.promptInput = ""
        clearFieldErrors()
    }

    private func initializeForEdit(document: LlmConfigsDocument, config: SavedLlmConfig) {
        let preset = ProviderPresetItem.find(id: config.provider)
        state.editingConfigId = config.id
        state.existingCreatedAt = config.createdAt
        state.isActiveConfig = (document.activeId == config.id)
        state.preset = preset
        state.providerId = config.provider.isEmpty ? "custom" : config.provider
        state.nameInput = config.name
        state.selectedProtocol = LlmProtocol.companion.fromWire(value: config.protocol)

        let sanitizedEndpoint = LlmConfigSanitizer.shared.sanitizeEndpoint(raw: config.endpoint)
        if let preset {
            let effectiveEndpoint = sanitizedEndpoint.isEmpty ? preset.officialEndpoint : sanitizedEndpoint
            state.endpointInput = effectiveEndpoint
        } else {
            state.endpointInput = sanitizedEndpoint
        }
        state.isEndpointOverrideEnabled = true

        state.apiKeyInput = LlmConfigSanitizer.shared.sanitizeApiKey(raw: config.apiKey)
        state.isApiKeyVisible = false
        state.modelInput = config.model
        state.availableModels = config.availableModels.map(AvailableModelEntry.init(item:))
        state.supportsImages = config.supportsImages
        state.thinkingLevelWire = ThinkingLevelOption.normalizedWireValue(config.thinkingLevel)
        state.maxTokensInput = config.maxTokensText
        state.contextWindowInput = config.contextWindowText
        state.proxyInput = config.proxy
        state.headersInput = HeadersJsonCodec.format(config.headers)
        state.promptInput = config.prompt
        clearFieldErrors()
    }

    private func uniqueDefaultName(baseName: String, existing: [SavedLlmConfig]) -> String {
        let names = Set(existing.map { $0.name.trimmingCharacters(in: .whitespacesAndNewlines) })
        if !names.contains(baseName) {
            return baseName
        }
        var index = 2
        while names.contains("\(baseName) \(index)") {
            index += 1
        }
        return "\(baseName) \(index)"
    }

    private func handleProtocolSelection(_ newProtocol: LlmProtocol) {
        guard newProtocol != state.selectedProtocol else { return }
        let currentEndpoint = LlmConfigSanitizer.shared.sanitizeEndpoint(raw: state.endpointInput)
        if currentEndpoint.isEmpty ||
            EndpointInference.shared.endpointMatchesProtocol(endpoint: currentEndpoint, protocol: newProtocol)
        {
            state.selectedProtocol = newProtocol
            return
        }

        if EndpointInference.shared.isPresetEndpoint(endpoint: currentEndpoint) {
            state.endpointInput = EndpointInference.shared.replaceSuffix(
                currentEndpoint: currentEndpoint,
                protocol: newProtocol
            )
            state.selectedProtocol = newProtocol
            state.endpointError = nil
            state.inlineError = nil
            return
        }

        let expectedEndpoint = EndpointInference.shared.replaceSuffix(
            currentEndpoint: currentEndpoint,
            protocol: newProtocol
        )
        if expectedEndpoint == currentEndpoint {
            state.selectedProtocol = newProtocol
            return
        }

        state.pendingEndpointMismatch = EndpointMismatchPrompt(
            targetProtocol: newProtocol,
            currentEndpoint: currentEndpoint,
            expectedEndpoint: expectedEndpoint,
            origin: .switchProtocol
        )
    }

    private func handleConfirmEndpointMismatchRewrite() {
        guard let pending = state.pendingEndpointMismatch else { return }
        state.pendingEndpointMismatch = nil
        state.endpointInput = pending.expectedEndpoint
        state.endpointError = nil
        state.inlineError = nil
        if pending.origin == .switchProtocol {
            state.selectedProtocol = pending.targetProtocol
        } else {
            Task { [weak self] in
                await self?.persistValidatedConfig()
            }
        }
    }

    private func handleKeepEndpointOnMismatch() {
        guard let pending = state.pendingEndpointMismatch else { return }
        state.pendingEndpointMismatch = nil
        if pending.origin == .switchProtocol {
            state.selectedProtocol = pending.targetProtocol
        } else {
            Task { [weak self] in
                await self?.persistValidatedConfig()
            }
        }
    }
}
