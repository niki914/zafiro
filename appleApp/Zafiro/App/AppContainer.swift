import Foundation
import Observation
@preconcurrency import ZafiroCore

private final class RuntimeBox: @unchecked Sendable {
    let runtime: ZafiroAppleRuntime

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func close() {
        runtime.close()
    }

    deinit {
        runtime.close()
    }
}

struct ModelConfigSummary: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let name: String
    let provider: String
    let model: String
    let protocolId: String
    let isActive: Bool

    var displayName: String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty { return trimmed }
        let providerName = ProviderPresetItem.displayName(for: provider)
        if !providerName.isEmpty { return providerName }
        return String(localized: "home.active_model.unnamed")
    }

    var subtitle: String {
        let providerLabel = ProviderPresetItem.displayName(for: provider)
        let protocolLabel = protocolId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            ? ""
            : LlmProtocol.companion.fromWire(value: protocolId).displayName
        return [providerLabel, model, protocolLabel]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " · ")
    }
}

@MainActor
@Observable
final class AppContainer {
    private let runtimeBox: RuntimeBox

    let homeStore: HomeStore
    let chatStore: ChatStore
    let conversationsStore: ConversationsStore
    let settingsStore: SettingsStore
    let modelSettingsStore: ModelSettingsStore
    let logsStore: LogsStore
    let appPreferencesStore: AppPreferencesStore
    let screenAwakeController: ScreenAwakeController
    let memorySettingsStore: MemorySettingsStore
    let runtimeControlSettingsStore: RuntimeControlSettingsStore
    let executionRulesSettingsStore: ExecutionRulesSettingsStore
    let maskingRulesSettingsStore: MaskingRulesSettingsStore
    let envContextSettingsStore: EnvContextSettingsStore
    let toolsSettingsStore: ToolsSettingsStore
    let skillsSettingsStore: SkillsSettingsStore
    let mcpSettingsStore: McpSettingsStore

    var runtime: ZafiroAppleRuntime {
        runtimeBox.runtime
    }

    var dataDir: String {
        runtime.paths.dataDir
    }

    var toolOutputDir: String {
        runtime.paths.toolOutputDir
    }

    var imageCacheDir: String {
        runtime.paths.imageCacheDir
    }

    var cachesDir: String {
        runtime.paths.cachesDir
    }

    var logsDir: String {
        runtime.paths.logsDir
    }

    init() {
        #if DEBUG
        let isDebugBuild = true
        #else
        let isDebugBuild = false
        #endif

        let subsystem = Bundle.main.bundleIdentifier ?? "com.niki914.zafiro"
        let paths = ZafiroApplePaths.companion.defaultSandbox()
        var seedSkills: [String: String] = [:]
        if let seedUrl = Bundle.main.url(forResource: "skill-creator.skill", withExtension: "md"),
           let seedText = try? String(contentsOf: seedUrl, encoding: .utf8) {
            seedSkills["skill-creator"] = seedText
        }
        #if os(iOS)
        if let configSeedUrl = Bundle.main.url(forResource: "zafiro-config.skill", withExtension: "md"),
           let configSeedText = try? String(contentsOf: configSeedUrl, encoding: .utf8) {
            seedSkills["zafiro-config"] = configSeedText
        }
        #endif

        let startedRuntime = ZafiroAppleRuntime.companion.start(
            paths: paths,
            subsystem: subsystem,
            isDebug: isDebugBuild,
            maxLogBytesPerFile: 2 * 1024 * 1024,
            maxRetainedLogFiles: 8,
            seedSkills: seedSkills
        )
        self.runtimeBox = RuntimeBox(runtime: startedRuntime)

        startedRuntime.logs.log(
            level: .info,
            tag: "niki914_zafiro_AppleApp",
            message: "Zafiro Apple runtime started (subsystem=\(subsystem), debug=\(isDebugBuild))"
        )

        let homeStore = HomeStore()
        let settingsStore = SettingsStore(runtime: startedRuntime)
        weak var modelSettingsStoreRef: ModelSettingsStore?
        let chatStore = ChatStore(
            runtime: startedRuntime,
            onConfigsMutated: { [weak settingsStore] in
                settingsStore?.send(.refresh)
                modelSettingsStoreRef?.send(.refresh)
            }
        )
        let conversationsStore = ConversationsStore(
            runtime: startedRuntime,
            onDeleteActiveConversation: { [weak chatStore] deletedId in
                await chatStore?.deleteConversation(deletedId)
            }
        )
        let modelSettingsStore = ModelSettingsStore(
            runtime: startedRuntime,
            onConfigsChanged: { [weak chatStore, weak settingsStore] in
                chatStore?.send(.refreshConfigs)
                settingsStore?.send(.refresh)
            }
        )
        modelSettingsStoreRef = modelSettingsStore

        let appPreferencesStore = AppPreferencesStore(
            runtime: startedRuntime,
            onDisplayPreferencesChanged: { [weak chatStore] in
                chatStore?.send(.refreshDisplayPreferences)
            }
        )
        let screenAwakeController = ScreenAwakeController()
        screenAwakeController.startObserving(runtime: startedRuntime)
        let memorySettingsStore = MemorySettingsStore(runtime: startedRuntime)
        let runtimeControlSettingsStore = RuntimeControlSettingsStore(
            runtime: startedRuntime,
            onKeepScreenOnChanged: { [weak screenAwakeController] enabled in
                screenAwakeController?.setEnabled(enabled)
            }
        )
        let executionRulesSettingsStore = ExecutionRulesSettingsStore(runtime: startedRuntime)
        let maskingRulesSettingsStore = MaskingRulesSettingsStore(runtime: startedRuntime)
        let envContextSettingsStore = EnvContextSettingsStore(runtime: startedRuntime)
        let toolsSettingsStore = ToolsSettingsStore(runtime: startedRuntime)
        let skillsSettingsStore = SkillsSettingsStore(runtime: startedRuntime)
        let mcpSettingsStore = McpSettingsStore(runtime: startedRuntime)

        self.homeStore = homeStore
        self.chatStore = chatStore
        self.conversationsStore = conversationsStore
        self.settingsStore = settingsStore
        self.logsStore = LogsStore(logsFacade: startedRuntime.logs)
        self.modelSettingsStore = modelSettingsStore
        self.appPreferencesStore = appPreferencesStore
        self.screenAwakeController = screenAwakeController
        self.memorySettingsStore = memorySettingsStore
        self.runtimeControlSettingsStore = runtimeControlSettingsStore
        self.executionRulesSettingsStore = executionRulesSettingsStore
        self.maskingRulesSettingsStore = maskingRulesSettingsStore
        self.envContextSettingsStore = envContextSettingsStore
        self.toolsSettingsStore = toolsSettingsStore
        self.skillsSettingsStore = skillsSettingsStore
        self.mcpSettingsStore = mcpSettingsStore
    }

    func makeModelConfigDetailStore(
        mode: ModelConfigDetailMode,
        onComplete: @escaping (ModelConfigDetailStore.CompletionAction) -> Void
    ) -> ModelConfigDetailStore {
        let initialSummary: ModelConfigSummary?
        switch mode {
        case .edit(let configId):
            initialSummary = modelSettingsStore.state.configs.first(where: { $0.id == configId })
        case .create:
            initialSummary = nil
        }
        return ModelConfigDetailStore(
            mode: mode,
            runtime: runtime,
            initialSummary: initialSummary,
            onConfigsChanged: { [weak self] in
                self?.notifyModelConfigsChanged()
            },
            onComplete: onComplete
        )
    }

    func notifyModelConfigsChanged() {
        chatStore.send(.refreshConfigs)
        settingsStore.send(.refresh)
        modelSettingsStore.send(.refresh)
    }

    func shutdown() {
        screenAwakeController.shutdown()
        conversationsStore.shutdown()
        chatStore.shutdown()
        runtimeBox.close()
    }
}
