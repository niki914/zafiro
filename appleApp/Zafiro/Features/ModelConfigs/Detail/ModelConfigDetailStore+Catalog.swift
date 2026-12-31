import Foundation
@preconcurrency import ZafiroCore

extension ModelConfigDetailStore {
    func startCatalogFetch() {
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

    func handleSelectCatalogModel(_ modelId: String) {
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

    func handleAddCustomModel() {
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

    func applyFactsToInputs(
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
}
