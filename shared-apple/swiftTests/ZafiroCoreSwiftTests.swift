import Foundation
import Testing
import ZafiroCore

@Suite(.serialized)
struct ZafiroCoreSwiftTests {

    private func makeTempRoot() throws -> URL {
        let root = FileManager.default.temporaryDirectory
            .appendingPathComponent("zafiro-swift-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
        return root
    }

    private func makeRuntime(root: URL) -> ZafiroAppleRuntime {
        let paths = ZafiroApplePaths.companion.under(rootDir: root.path)
        return ZafiroAppleRuntime.companion.start(
            paths: paths,
            subsystem: "com.niki914.zafiro.swifttest",
            isDebug: true,
            maxLogBytesPerFile: 1024 * 1024,
            maxRetainedLogFiles: 4,
            seedSkills: [:]
        )
    }

    private func makeLlmConfig(
        id: String,
        provider: String,
        model: String,
        apiKey: String
    ) -> SavedLlmConfig {
        SavedLlmConfig(
            id: id,
            name: id,
            provider: provider,
            endpoint: "https://api.example.com/v1",
            apiKey: apiKey,
            model: model,
            availableModels: [],
            protocol: provider,
            supportsImages: false,
            prompt: "",
            proxy: "",
            thinkingLevel: "",
            maxTokensText: "",
            contextWindowText: "",
            headers: [:],
            createdAt: 0,
            updatedAt: 0
        )
    }

    @Test
    func swiftAsyncPersistsMultiProviderConfigAcrossColdRestart() async throws {
        let root = try makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }

        let first = makeRuntime(root: root)
        _ = try await first.settings.upsertLlmConfig(
            config: makeLlmConfig(id: "openai", provider: "openai", model: "gpt-5", apiKey: "sk-openai"),
            activate: true
        )
        _ = try await first.settings.upsertLlmConfig(
            config: makeLlmConfig(id: "claude", provider: "anthropic", model: "claude-sonnet-4", apiKey: "sk-ant"),
            activate: false
        )
        first.close()

        let restarted = makeRuntime(root: root)
        defer { restarted.close() }
        let doc = try await restarted.settings.loadLlmConfigs()

        #expect(doc.activeId == "openai")
        #expect(doc.configs.map(\.id) == ["openai", "claude"])
        #expect(doc.configs.last?.apiKey == "sk-ant")
    }

    @Test
    func swiftConsumesConversationFlowAndExhaustiveAgentStateEnum() async throws {
        let root = try makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }

        let runtime = makeRuntime(root: root)
        defer { runtime.close() }

        let convId = try await runtime.conversations.createConversation(
            id: "swift-conv-1",
            firstUserInput: "Hello from Swift 6",
            title: nil,
            configId: "",
            now: 1_700_000_000_000
        )

        var observedIds: [String] = []
        for await summaries in runtime.conversations.observeConversations() {
            observedIds = summaries.map(\.id)
            if observedIds.contains(convId) {
                break
            }
        }
        #expect(observedIds.contains(convId))

        var isIdle = false
        for await state in runtime.mainAgent.status {
            switch onEnum(of: state) {
            case .idle:
                isIdle = true
            case .generating, .thinking, .toolRunning, .waitingApproval, .stopping:
                isIdle = false
            }
            break
        }
        #expect(isIdle)

        let startResult = runtime.mainAgent.stream()
        #expect(startResult == .draftEmpty)
    }

    @Test
    func swiftWritesAndExportsLogsViaTeeBackend() throws {
        let root = try makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }

        let runtime = makeRuntime(root: root)
        defer { runtime.close() }

        runtime.logs.log(level: .info, tag: "niki914_zafiro_SwiftTest", message: "swift-log-smoke-marker")
        let exported = runtime.logs.exportAllLogsText()
        #expect(exported.contains("swift-log-smoke-marker"))
    }

    @Test
    func swiftConsumesProviderPresetsEndpointInferenceAndCatalogErrorBridge() async throws {
        let deepseek = LlmProviderPresets.shared.find(providerId: "deepseek")
        let rewritten = EndpointInference.shared.replaceSuffix(
            currentEndpoint: deepseek.officialEndpoint,
            protocol: .anthropicMessages
        )
        #expect(rewritten == "https://api.deepseek.com/anthropic/v1/messages")
        #expect(EndpointInference.shared.isPresetEndpoint(endpoint: rewritten))
        #expect(
            EndpointInference.shared.modelsUrl(
                currentEndpoint: deepseek.officialEndpoint,
                protocol: deepseek.defaultLlmProtocol
            ) == "https://api.deepseek.com/models"
        )

        let root = try makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }
        let runtime = makeRuntime(root: root)
        defer { runtime.close() }

        var caughtError = false
        do {
            _ = try await runtime.settings.fetchModelCatalog(
                endpoint: "   ",
                apiKey: "",
                protocol: .openAiResponses,
                headers: [:],
                proxy: ""
            )
        } catch {
            caughtError = true
        }
        #expect(caughtError)
    }

    @Test
    func swiftUsesChatHelperAndQuickSettingsUpdates() async throws {
        let root = try makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }

        let runtime = makeRuntime(root: root)
        defer { runtime.close() }

        _ = try await runtime.settings.upsertLlmConfig(
            config: makeLlmConfig(id: "primary", provider: "openai", model: "gpt-5", apiKey: "sk-1"),
            activate: true
        )
        let afterModel = try await runtime.settings.updateConfigModel(
            configId: "primary",
            modelId: "gpt-5.4",
            nowMs: 1_700_000_000_000
        )
        let afterThinking = try await runtime.settings.updateThinkingLevel(
            configId: "primary",
            wireValue: "medium",
            nowMs: 1_700_000_000_100
        )
        let pinnedState = try await runtime.settings.setConversationPinned(
            conversationId: "conv-pin-1",
            pinned: true,
            nowMs: 1_700_000_000_200
        )
        let draftState = try await runtime.settings.updateDraftText(text: "hello draft")

        #expect(afterModel.activeConfig()?.model == "gpt-5.4")
        #expect(afterThinking.activeConfig()?.thinkingLevel == "medium")
        #expect(pinnedState.pinnedConversations.map(\.id) == ["conv-pin-1"])
        #expect(draftState.draftText == "hello draft")

        runtime.chat.setDraftText(agent: runtime.mainAgent, text: "swift draft")
        #expect(runtime.mainAgent.draft.value.text == "swift draft")

        let convId = try await runtime.conversations.createConversation(
            id: "swift-chat-helper-conv",
            firstUserInput: "Test id bridge",
            title: nil,
            configId: "",
            now: 1_700_000_000_300
        )
        let switched = try await runtime.agentManager.switchTo(conversationId: convId)
        #expect(runtime.chat.conversationId(conversation: switched.conversation.value) == convId)
    }

    @Test
    func swiftUsesNewParitySettingsAndDraftHelpers() async throws {
        let root = try makeTempRoot()
        defer { try? FileManager.default.removeItem(at: root) }

        let paths = ZafiroApplePaths.companion.under(rootDir: root.path)
        #expect(paths.imageCacheDir == "\(root.path)/image_cache")
        #expect(paths.cachesDir == "\(root.path)/caches")

        let runtime = makeRuntime(root: root)
        defer { runtime.close() }

        let afterStyle = try await runtime.settings.updateModelChooserStyle(style: "compact")
        let afterTheme = try await runtime.settings.updateThemeMode(mode: "dark")
        let afterScale = try await runtime.settings.updateMarkdownScale(scale: 1.25)
        let afterGeneral = try await runtime.settings.updateGeneralPreferences(
            loadLastConversationOnStartup: false,
            alwaysShowMessageActions: false,
            alwaysShowDetailedToolOutput: true
        )
        let afterControl = try await runtime.settings.updateRuntimeControl(
            idleTimeoutSeconds: 45,
            retryMaxAttempts: 2,
            repetitionSensitivity: RepetitionSensitivity.strict.wireValue,
            compactionThresholdPercent: 60,
            keepScreenOn: false,
            stopRoundOnCommandDeny: false
        )
        #expect(afterStyle.modelChooserStyle == "compact")
        #expect(afterTheme.themeMode == "dark")
        #expect(afterScale.markdownScale == 1.25)
        #expect(afterGeneral.alwaysShowDetailedToolOutput == true)
        #expect(afterControl.llmIdleTimeoutSeconds == 45)
        #expect(afterControl.repetitionSensitivity == "strict")
        #expect(afterControl.stopRoundOnCommandDeny == false)
        let reloadedControl = try await runtime.settings.loadAppState()
        #expect(reloadedControl.stopRoundOnCommandDeny == false)

        let savedMemories = try await runtime.settings.saveMemories(
            memories: ["  prefers concise replies ", "  "],
            nowMs: 1_700_000_000_000
        )
        #expect(savedMemories == ["prefers concise replies"])

        let env = RuntimeEnvContextConfig(
            enabled: true,
            keys: [RuntimeEnvContextConfig.companion.KEY_DATE, RuntimeEnvContextConfig.companion.KEY_DEVICE],
            variables: ["project": "zafiro"]
        )
        let doc = try await runtime.settings.saveEnvContext(config: env)
        #expect(doc.envContext.variables["project"] == "zafiro")

        let rule = RuntimeMaskingRule(
            id: "mask-1",
            name: "Secret",
            enabled: true,
            kind: "API_KEY",
            patterns: ["sk-[0-9]+"]
        )
        let savedRules = try await runtime.settings.saveMaskingRules(rules: [rule])
        #expect(savedRules.count == 1)

        runtime.chat.attachPendingImage(agent: runtime.mainAgent, uri: "file:///tmp/demo.png")
        let snap = runtime.chat.draftSnapshot(draft: runtime.mainAgent.draft.value)
        #expect(snap.images.count == 1)
        #expect(snap.images.first?.isPending == true)
        runtime.chat.removeDraftImage(agent: runtime.mainAgent, key: "file:///tmp/demo.png")
        runtime.chat.clearDraftAttachments(agent: runtime.mainAgent)
        #expect(runtime.chat.draftSnapshot(draft: runtime.mainAgent.draft.value).images.isEmpty)
    }
}
