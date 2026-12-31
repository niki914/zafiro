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

    let runtime: ZafiroAppleRuntime
    let onConfigsChanged: () -> Void
    let onComplete: (CompletionAction) -> Void
    var catalogTask: Task<Void, Never>?
    var state: State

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
}
