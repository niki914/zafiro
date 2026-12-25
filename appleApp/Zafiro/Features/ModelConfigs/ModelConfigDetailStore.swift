import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class ModelConfigDetailStore {
    struct State: Equatable {
        let mode: ModelConfigDetailMode
        var isLoaded: Bool = false
        var isLoading: Bool = false
        var isSaving: Bool = false

        var editingConfigId: String? = nil
        var existingCreatedAt: Int64 = 0
        var isActiveConfig: Bool = false

        var providerId: String = "custom"
        var preset: ProviderPresetItem? = nil

        var nameInput: String = ""
        var isEndpointOverrideEnabled: Bool = true
        var endpointInput: String = ""
        var apiKeyInput: String = ""
        var isApiKeyVisible: Bool = false
        var selectedProtocol: LlmProtocol = .openAiResponses
        var modelInput: String = ""
        var availableModels: [AvailableModelEntry] = []

        var supportsImages: Bool = true
        var thinkingLevelWire: String = ""

        var maxTokensInput: String = ""
        var contextWindowInput: String = ""
        var proxyInput: String = ""
        var headersInput: String = ""
        var promptInput: String = ""

        var nameError: String? = nil
        var endpointError: String? = nil
        var apiKeyError: String? = nil
        var modelError: String? = nil
        var maxTokensError: String? = nil
        var contextWindowError: String? = nil
        var proxyError: String? = nil
        var headersError: String? = nil
        var inlineError: String? = nil
        var requestedFocusField: ModelConfigField? = nil
        var focusRequestId: Int = 0

        var isModelCatalogSheetPresented: Bool = false
        var catalogSearchQuery: String = ""
        var catalogFetchStatus: CatalogFetchStatus = .idle
        var catalogFactsByModel: [String: ModelFactsValue] = [:]
        var isAddCustomModelAlertPresented: Bool = false
        var customModelIdDraft: String = ""
        var factsAutoFilledBanner: String? = nil
        var pendingFactsBackfillPrompt: PendingFactsBackfillPrompt? = nil
        var deferredFactsBackfillPrompt: PendingFactsBackfillPrompt? = nil

        var pendingEndpointMismatch: EndpointMismatchPrompt? = nil
        var isDiscardConfirmationPresented: Bool = false
        var isDeleteConfirmationPresented: Bool = false

        var initialSnapshot: ModelConfigFormSnapshot? = nil

        var isCreating: Bool {
            if case .create = mode { return true }
            return false
        }

        var canDelete: Bool {
            !isCreating && editingConfigId != nil && !isActiveConfig
        }

        var showEndpointSection: Bool {
            if !isCreating { return true }
            return preset?.allowsCustomEndpointInNewConfig ?? true
        }

        var showEndpointOverrideToggle: Bool {
            guard isCreating, let preset else { return false }
            return preset.allowsCustomEndpointInNewConfig
        }

        var isPresetEndpointLocked: Bool {
            showEndpointOverrideToggle && !isEndpointOverrideEnabled
        }

        var exampleModelPlaceholder: String {
            preset?.exampleModelId ?? "gpt-5.4"
        }

        var filteredCatalogModels: [AvailableModelEntry] {
            let query = catalogSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
            let currentTrimmed = modelInput.trimmingCharacters(in: .whitespacesAndNewlines)
            var items = availableModels
            if !currentTrimmed.isEmpty && !items.contains(where: { $0.id == currentTrimmed }) {
                items.insert(AvailableModelEntry(id: currentTrimmed, isRemote: false), at: 0)
            }
            guard !query.isEmpty else { return items }
            return items.filter { $0.id.lowercased().contains(query) }
        }

        var hasUnsavedChanges: Bool {
            guard isLoaded, let initialSnapshot else { return false }
            return snapshot() != initialSnapshot
        }

        func resolvedEndpoint() -> String {
            let sanitized = LlmConfigSanitizer.shared.sanitizeEndpoint(raw: endpointInput)
            if isEndpointOverrideEnabled {
                return sanitized
            }
            return sanitized.isEmpty ? (preset?.officialEndpoint ?? "") : sanitized
        }

        func snapshot() -> ModelConfigFormSnapshot {
            let parsedHeaders: [String: String]
            let headersInputFallback: String
            switch HeadersJsonCodec.parse(headersInput) {
            case .valid(let map):
                parsedHeaders = map
                headersInputFallback = ""
            case .invalid:
                parsedHeaders = [:]
                headersInputFallback = headersInput
            }
            return ModelConfigFormSnapshot(
                name: nameInput.trimmingCharacters(in: .whitespacesAndNewlines),
                providerId: providerId,
                endpoint: resolvedEndpoint(),
                isEndpointOverrideEnabled: isEndpointOverrideEnabled,
                apiKey: LlmConfigSanitizer.shared.sanitizeApiKey(raw: apiKeyInput),
                protocolWireId: selectedProtocol.wireId,
                model: modelInput.trimmingCharacters(in: .whitespacesAndNewlines),
                availableModels: availableModels,
                supportsImages: supportsImages,
                thinkingLevelWire: thinkingLevelWire,
                maxTokensText: maxTokensInput.trimmingCharacters(in: .whitespacesAndNewlines),
                contextWindowText: contextWindowInput.trimmingCharacters(in: .whitespacesAndNewlines),
                proxy: proxyInput.trimmingCharacters(in: .whitespacesAndNewlines),
                headers: parsedHeaders,
                headersInputFallback: headersInputFallback,
                prompt: promptInput.trimmingCharacters(in: .whitespacesAndNewlines)
            )
        }
    }

    enum Intent {
        case onAppear
        case onDisappear
        case updateName(String)
        case setEndpointOverride(Bool)
        case updateEndpoint(String)
        case updateApiKey(String)
        case toggleApiKeyVisibility
        case selectProtocol(LlmProtocol)
        case updateModel(String)
        case updateSupportsImages(Bool)
        case updateThinkingLevel(String)
        case updateMaxTokens(String)
        case updateContextWindow(String)
        case updateProxy(String)
        case updateHeaders(String)
        case updatePrompt(String)

        case openModelCatalogSheet
        case autoFetchCatalogIfNeeded
        case dismissModelCatalogSheet
        case modelCatalogSheetDidDismiss
        case updateCatalogSearchQuery(String)
        case refreshModelCatalog
        case selectCatalogModel(String)
        case openAddCustomModelAlert
        case updateCustomModelIdDraft(String)
        case cancelAddCustomModelAlert
        case confirmAddCustomModel
        case dismissFactsBanner
        case confirmFactsBackfill
        case cancelFactsBackfill

        case confirmEndpointMismatchRewrite
        case keepEndpointOnMismatch
        case cancelEndpointMismatch

        case save
        case requestNavigateBack
        case cancelDiscardChanges
        case confirmDiscardChanges
        case requestDelete
        case cancelDelete
        case confirmDelete
    }

    enum CompletionAction {
        case saved(createdNew: Bool)
        case deleted
        case discarded
    }

    private let runtime: ZafiroAppleRuntime
    private let onConfigsChanged: () -> Void
    private let onComplete: (CompletionAction) -> Void
    private var catalogTask: Task<Void, Never>?
    private(set) var state: State

    init(
        mode: ModelConfigDetailMode,
        runtime: ZafiroAppleRuntime,
        initialSummary: ModelConfigSummary? = nil,
        onConfigsChanged: @escaping () -> Void,
        onComplete: @escaping (CompletionAction) -> Void
    ) {
        self.runtime = runtime
        self.onConfigsChanged = onConfigsChanged
        self.onComplete = onComplete
        var initialState = State(mode: mode)
        switch mode {
        case .create(let presetId):
            let preset = ProviderPresetItem.find(id: presetId)
            initialState.preset = preset
            if let preset {
                initialState.providerId = preset.id
                initialState.nameInput = preset.brandName
                initialState.isEndpointOverrideEnabled = false
                initialState.endpointInput = preset.officialEndpoint
                initialState.selectedProtocol = preset.defaultProtocol
                initialState.modelInput = preset.initialModelId ?? ""
            } else {
                initialState.providerId = "custom"
                initialState.isEndpointOverrideEnabled = true
                initialState.selectedProtocol = .openAiChatCompletions
            }
        case .edit(let configId):
            if let summary = initialSummary {
                initialState.editingConfigId = configId
                initialState.isActiveConfig = summary.isActive
                initialState.providerId = summary.provider.isEmpty ? "custom" : summary.provider
                initialState.preset = ProviderPresetItem.find(id: summary.provider)
                initialState.nameInput = summary.name
                initialState.modelInput = summary.model
                initialState.selectedProtocol = LlmProtocol.companion.fromWire(value: summary.protocolId)
            }
        }
        self.state = initialState
    }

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
                // Keep in-flight fetch status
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

    // MARK: - Initialization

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
        // Existing configs always allow direct endpoint editing without an override toggle.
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

    private func clearFieldErrors() {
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

    // MARK: - Protocol & Endpoint Mismatch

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

    // MARK: - Model Catalog

    private func startCatalogFetch() {
        if case .loading = state.catalogFetchStatus { return }

        let endpoint = state.resolvedEndpoint()
        let apiKey = LlmConfigSanitizer.shared.sanitizeApiKey(raw: state.apiKeyInput)
        guard !endpoint.isEmpty else {
            state.catalogFetchStatus = .failure(message: String(localized: "model_catalog.error.endpoint_required"))
            return
        }
        guard !apiKey.isEmpty else {
            state.catalogFetchStatus = .failure(message: String(localized: "model_catalog.error.api_key_required"))
            return
        }

        let headers: [String: String]
        switch HeadersJsonCodec.parse(state.headersInput) {
        case .valid(let map):
            headers = map
        case .invalid(let message):
            state.catalogFetchStatus = .failure(message: message)
            return
        }

        let selectedProtocol = state.selectedProtocol
        let proxy = state.proxyInput.trimmingCharacters(in: .whitespacesAndNewlines)

        state.catalogFetchStatus = .loading
        catalogTask?.cancel()
        catalogTask = Task { [weak self] in
            guard let self else { return }
            do {
                let catalog = try await self.runtime.settings.fetchModelCatalog(
                    endpoint: endpoint,
                    apiKey: apiKey,
                    protocol: selectedProtocol,
                    headers: headers,
                    proxy: proxy
                )
                guard !Task.isCancelled else { return }
                let remoteIds = catalog.ids
                let customEntries = self.state.availableModels.filter { !$0.isRemote }
                let customIdSet = Set(customEntries.map(\.id))
                let remoteEntries = remoteIds
                    .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty && !customIdSet.contains($0) }
                    .map { AvailableModelEntry(id: $0, isRemote: true) }

                self.state.availableModels = customEntries + remoteEntries

                var factsMap: [String: ModelFactsValue] = [:]
                for (modelId, facts) in catalog.facts {
                    if let parsed = ModelFactsValue(facts: facts) {
                        factsMap[modelId] = parsed
                    }
                }
                self.state.catalogFactsByModel = factsMap

                if remoteEntries.isEmpty {
                    self.state.catalogFetchStatus = .failure(
                        message: String(localized: "model_catalog.error.empty_response")
                    )
                } else {
                    self.state.catalogFetchStatus = .success(count: remoteEntries.count)
                }
            } catch {
                guard !Task.isCancelled else { return }
                let message = error.localizedDescription
                self.runtime.logs.log(
                    level: .warn,
                    tag: "niki914_zafiro_ModelConfigDetailStore",
                    message: "Model catalog fetch failed: \(message)"
                )
                self.state.catalogFetchStatus = .failure(message: message)
            }
        }
    }

    private func handleSelectCatalogModel(_ modelId: String) {
        let trimmed = modelId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }

        if !state.availableModels.contains(where: { $0.id == trimmed }) {
            state.availableModels.append(AvailableModelEntry(id: trimmed, isRemote: true))
        }
        state.modelInput = trimmed
        state.modelError = nil
        state.inlineError = nil
        let wasSheetPresented = state.isModelCatalogSheetPresented
        state.isModelCatalogSheetPresented = false

        if let facts = state.catalogFactsByModel[trimmed] {
            handleCloudModelFacts(
                modelId: trimmed,
                facts: facts,
                deferPromptUntilSheetDismiss: wasSheetPresented
            )
        }
    }

    private func handleAddCustomModel() {
        let trimmed = state.customModelIdDraft.trimmingCharacters(in: .whitespacesAndNewlines)
        state.isAddCustomModelAlertPresented = false
        state.customModelIdDraft = ""
        guard !trimmed.isEmpty else { return }

        if !state.availableModels.contains(where: { $0.id == trimmed }) {
            state.availableModels.insert(AvailableModelEntry(id: trimmed, isRemote: false), at: 0)
        }
        state.modelInput = trimmed
        state.modelError = nil
        state.inlineError = nil
        state.isModelCatalogSheetPresented = false
    }

    private func handleCloudModelFacts(
        modelId: String,
        facts: ModelFactsValue,
        deferPromptUntilSheetDismiss: Bool
    ) {
        let existingWindow = state.contextWindowInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let existingMaxOut = state.maxTokensInput.trimmingCharacters(in: .whitespacesAndNewlines)

        let proposedWindowText = facts.windowTokens.map(String.init)
        let proposedMaxOutText = facts.maxOutputTokens.map(String.init)

        let windowConflict = proposedWindowText != nil && !existingWindow.isEmpty && existingWindow != proposedWindowText
        let maxOutConflict = proposedMaxOutText != nil && !existingMaxOut.isEmpty && existingMaxOut != proposedMaxOutText

        if windowConflict || maxOutConflict {
            let prompt = PendingFactsBackfillPrompt(
                modelId: modelId,
                windowTokens: facts.windowTokens,
                maxOutputTokens: facts.maxOutputTokens
            )
            if deferPromptUntilSheetDismiss {
                state.deferredFactsBackfillPrompt = prompt
            } else {
                state.pendingFactsBackfillPrompt = prompt
            }
        } else {
            applyFactsToInputs(
                windowTokens: facts.windowTokens,
                maxOutputTokens: facts.maxOutputTokens,
                overwriteExisting: false
            )
        }
    }

    private func applyFactsToInputs(
        windowTokens: Int64?,
        maxOutputTokens: Int64?,
        overwriteExisting: Bool
    ) {
        var appliedParts: [String] = []
        if let windowTokens {
            let current = state.contextWindowInput.trimmingCharacters(in: .whitespacesAndNewlines)
            if overwriteExisting || current.isEmpty {
                state.contextWindowInput = String(windowTokens)
                state.contextWindowError = nil
                appliedParts.append(
                    String(localized: "model_detail.facts.context_window_part \(TokenCountValidator.formatCompact(windowTokens))")
                )
            }
        }
        if let maxOutputTokens {
            let current = state.maxTokensInput.trimmingCharacters(in: .whitespacesAndNewlines)
            if overwriteExisting || current.isEmpty {
                state.maxTokensInput = String(maxOutputTokens)
                state.maxTokensError = nil
                appliedParts.append(
                    String(localized: "model_detail.facts.max_tokens_part \(TokenCountValidator.formatCompact(maxOutputTokens))")
                )
            }
        }
        if !appliedParts.isEmpty {
            state.factsAutoFilledBanner = appliedParts.joined(separator: " · ")
        }
    }

    // MARK: - Validation & Save

    private func handleSaveIntent() async {
        guard !state.isSaving else { return }
        guard await validateForm() else { return }

        let endpoint = state.resolvedEndpoint()
        if !EndpointInference.shared.endpointMatchesProtocol(
            endpoint: endpoint,
            protocol: state.selectedProtocol
        ) {
            if EndpointInference.shared.isPresetEndpoint(endpoint: endpoint) {
                state.endpointInput = EndpointInference.shared.replaceSuffix(
                    currentEndpoint: endpoint,
                    protocol: state.selectedProtocol
                )
                await persistValidatedConfig()
                return
            }

            let expected = EndpointInference.shared.replaceSuffix(
                currentEndpoint: endpoint,
                protocol: state.selectedProtocol
            )
            if expected != endpoint {
                state.pendingEndpointMismatch = EndpointMismatchPrompt(
                    targetProtocol: state.selectedProtocol,
                    currentEndpoint: endpoint,
                    expectedEndpoint: expected,
                    origin: .save
                )
                return
            }
        }

        await persistValidatedConfig()
    }

    private func validateForm() async -> Bool {
        clearFieldErrors()
        var isValid = true
        var firstInvalidField: ModelConfigField? = nil

        func markInvalid(_ field: ModelConfigField) {
            isValid = false
            if firstInvalidField == nil {
                firstInvalidField = field
            }
        }

        let trimmedName = state.nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmedName.isEmpty {
            state.nameError = String(localized: "model_detail.error.required")
            markInvalid(.name)
        } else {
            do {
                let document = try await runtime.settings.loadLlmConfigs()
                let duplicateExists = document.configs.contains { config in
                    config.id != state.editingConfigId &&
                        config.name.trimmingCharacters(in: .whitespacesAndNewlines) == trimmedName
                }
                if duplicateExists {
                    state.nameError = String(localized: "model_detail.error.name_duplicate")
                    markInvalid(.name)
                }
            } catch {
                state.inlineError = error.localizedDescription
                return false
            }
        }

        if !ProxyUrlValidator.isValid(state.proxyInput) {
            state.proxyError = String(localized: "model_detail.error.proxy_invalid")
            markInvalid(.proxy)
        }

        if LlmConfigSanitizer.shared.sanitizeApiKey(raw: state.apiKeyInput).isEmpty {
            state.apiKeyError = String(localized: "model_detail.error.required")
            markInvalid(.apiKey)
        }

        if state.modelInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            state.modelError = String(localized: "model_detail.error.required")
            markInvalid(.model)
        }

        if state.resolvedEndpoint().isEmpty {
            state.endpointError = String(localized: "model_detail.error.required")
            markInvalid(.endpoint)
        }

        if case .invalid(let headerError) = HeadersJsonCodec.parse(state.headersInput) {
            state.headersError = headerError
            markInvalid(.headers)
        }

        if !TokenCountValidator.isValidMaxTokens(state.maxTokensInput) {
            state.maxTokensError = String(localized: "model_detail.error.max_tokens_invalid")
            markInvalid(.maxTokens)
        }

        if !TokenCountValidator.isValidContextWindow(state.contextWindowInput) {
            state.contextWindowError = String(localized: "model_detail.error.context_window_invalid")
            markInvalid(.contextWindow)
        }

        if !isValid, let firstInvalidField {
            state.requestedFocusField = firstInvalidField
            state.focusRequestId += 1
        }

        return isValid
    }

    private func persistValidatedConfig() async {
        guard !state.isSaving else { return }
        guard await validateForm() else { return }

        let sanitizedHeaders: [String: String]
        switch HeadersJsonCodec.parse(state.headersInput) {
        case .valid(let headers):
            sanitizedHeaders = headers
        case .invalid(let message):
            state.headersError = message
            return
        }

        state.isSaving = true
        defer { state.isSaving = false }

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let createdNew = state.isCreating
        let configId = state.editingConfigId ?? generateConfigId()
        let createdAt = state.existingCreatedAt > 0 ? state.existingCreatedAt : nowMs
        let trimmedModel = state.modelInput.trimmingCharacters(in: .whitespacesAndNewlines)

        var modelsToSave = state.availableModels
        if !trimmedModel.isEmpty && !modelsToSave.contains(where: { $0.id == trimmedModel }) {
            modelsToSave.insert(AvailableModelEntry(id: trimmedModel, isRemote: false), at: 0)
        }

        let savedConfig = SavedLlmConfig(
            id: configId,
            name: state.nameInput.trimmingCharacters(in: .whitespacesAndNewlines),
            provider: state.providerId,
            endpoint: state.resolvedEndpoint(),
            apiKey: LlmConfigSanitizer.shared.sanitizeApiKey(raw: state.apiKeyInput),
            model: trimmedModel,
            availableModels: modelsToSave.map { $0.toKotlin() },
            protocol: state.selectedProtocol.wireId,
            supportsImages: state.supportsImages,
            prompt: state.promptInput.trimmingCharacters(in: .whitespacesAndNewlines),
            proxy: state.proxyInput.trimmingCharacters(in: .whitespacesAndNewlines),
            thinkingLevel: state.thinkingLevelWire,
            maxTokensText: state.maxTokensInput.trimmingCharacters(in: .whitespacesAndNewlines),
            contextWindowText: state.contextWindowInput.trimmingCharacters(in: .whitespacesAndNewlines),
            headers: sanitizedHeaders,
            createdAt: createdAt,
            updatedAt: nowMs
        )

        do {
            _ = try await runtime.settings.upsertLlmConfig(
                config: savedConfig,
                activate: createdNew
            )
            state.editingConfigId = configId
            state.existingCreatedAt = createdAt
            state.availableModels = modelsToSave
            state.initialSnapshot = state.snapshot()
            runtime.logs.log(
                level: .info,
                tag: "niki914_zafiro_ModelConfigDetailStore",
                message: "Saved LLM config id=\(configId) provider=\(savedConfig.provider) protocol=\(savedConfig.protocol) model=\(savedConfig.model)"
            )
            onConfigsChanged()
            catalogTask?.cancel()
            onComplete(.saved(createdNew: createdNew))
        } catch {
            let message = error.localizedDescription
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_ModelConfigDetailStore",
                message: "Failed to save LLM config: \(message)"
            )
            state.inlineError = message
        }
    }

    private func deleteCurrentConfig() async {
        guard let configId = state.editingConfigId, state.canDelete else { return }
        do {
            _ = try await runtime.settings.deleteLlmConfig(configId: configId)
            runtime.logs.log(
                level: .info,
                tag: "niki914_zafiro_ModelConfigDetailStore",
                message: "Deleted LLM config id=\(configId)"
            )
            onConfigsChanged()
            catalogTask?.cancel()
            onComplete(.deleted)
        } catch {
            let message = error.localizedDescription
            runtime.logs.log(
                level: .warn,
                tag: "niki914_zafiro_ModelConfigDetailStore",
                message: "Failed to delete LLM config id=\(configId): \(message)"
            )
            state.inlineError = message
        }
    }

    private func generateConfigId() -> String {
        let token = UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(12).lowercased()
        return "cfg-\(token)"
    }
}
