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
        if !provider.isEmpty { return provider }
        return String(localized: "home.active_model.unnamed")
    }

    var subtitle: String {
        [provider, model, protocolId]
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
    let settingsStore: SettingsStore
    let logsStore: LogsStore

    var runtime: ZafiroAppleRuntime {
        runtimeBox.runtime
    }

    init() {
        #if DEBUG
        let isDebugBuild = true
        #else
        let isDebugBuild = false
        #endif

        let subsystem = Bundle.main.bundleIdentifier ?? "com.niki914.zafiro"
        let paths = ZafiroApplePaths.companion.defaultSandbox()
        let startedRuntime = ZafiroAppleRuntime.companion.start(
            paths: paths,
            subsystem: subsystem,
            isDebug: isDebugBuild,
            maxLogBytesPerFile: 2 * 1024 * 1024,
            maxRetainedLogFiles: 8
        )
        self.runtimeBox = RuntimeBox(runtime: startedRuntime)

        startedRuntime.logs.log(
            level: .info,
            tag: "niki914_zafiro_AppleApp",
            message: "Zafiro Apple runtime started (subsystem=\(subsystem), debug=\(isDebugBuild))"
        )

        self.homeStore = HomeStore(runtime: startedRuntime)
        self.settingsStore = SettingsStore(runtime: startedRuntime)
        self.logsStore = LogsStore(logsFacade: startedRuntime.logs)
    }

    func shutdown() {
        runtimeBox.close()
    }
}
