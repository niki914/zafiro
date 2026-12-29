import Foundation
@preconcurrency import ZafiroCore

extension ModelConfigDetailStore {
    func handleSaveIntent() async {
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

    func persistValidatedConfig() async {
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

    func deleteCurrentConfig() async {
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

    private func generateConfigId() -> String {
        let token = UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(12).lowercased()
        return "cfg-\(token)"
    }
}
