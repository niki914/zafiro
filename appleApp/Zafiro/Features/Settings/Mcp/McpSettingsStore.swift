import Foundation
import Observation
@preconcurrency import ZafiroCore

enum McpServerDetailMode: Hashable {
    case create
    case edit(serverName: String)
}

struct McpServerItem: Identifiable, Equatable, Sendable {
    var id: String { name }
    let name: String
    let url: String
    let enabled: Bool
    let headers: [String: String]

    init(name: String, url: String, enabled: Bool, headers: [String: String] = [:]) {
        self.name = name
        self.url = url
        self.enabled = enabled
        self.headers = headers
    }

    init(runtime: RuntimeMcpServer) {
        self.name = runtime.name
        self.url = runtime.url
        self.enabled = runtime.enabled
        self.headers = runtime.headers
    }

    func toRuntimeModel() -> RuntimeMcpServer {
        RuntimeMcpServer(name: name, url: url, enabled: enabled, headers: headers)
    }
}

@MainActor
@Observable
final class McpSettingsStore {
    struct State: Equatable {
        var items: [McpServerItem] = []
        var isLoading: Bool = false
        var hasLoaded: Bool = false
        var isSaving: Bool = false
        var inlineError: String? = nil
    }

    private let runtime: ZafiroAppleRuntime
    private static let logTag = "niki914_zafiro_McpSettingsStore"

    private(set) var state = State()

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func server(name: String) -> McpServerItem? {
        state.items.first(where: { $0.name == name })
    }

    func dismissError() {
        state.inlineError = nil
    }

    func load() async {
        guard !state.isLoading else { return }
        state.isLoading = true
        state.inlineError = nil
        do {
            let loaded = try await runtime.settings.loadMcpServers()
                .map(McpServerItem.init(runtime:))
            state.items = loaded
            state.hasLoaded = true
            state.isLoading = false
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "load failed: \(error.localizedDescription)"
            )
            state.isLoading = false
            state.inlineError = formatError(
                genericKey: "mcp.error.load_failed_generic",
                detailedKey: "mcp.error.load_failed",
                error: error
            )
        }
    }

    func setServerEnabled(name: String, enabled: Bool) async {
        guard let index = state.items.firstIndex(where: { $0.name == name }) else { return }
        let previousItems = state.items
        let current = state.items[index]
        guard current.enabled != enabled else { return }

        state.items[index] = McpServerItem(
            name: current.name,
            url: current.url,
            enabled: enabled,
            headers: current.headers
        )
        state.isSaving = true
        state.inlineError = nil

        do {
            let updated = try await runtime.settings.setMcpServerEnabled(
                name: name,
                enabled: enabled
            ).map(McpServerItem.init(runtime:))
            state.items = updated
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "setServerEnabled name=\(name) enabled=\(enabled)"
            )
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "setServerEnabled failed name=\(name): \(error.localizedDescription)"
            )
            state.items = previousItems
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "mcp.error.save_failed_generic",
                detailedKey: "mcp.error.save_failed",
                error: error
            )
        }
    }

    func upsertServer(previousName: String?, server: McpServerItem) async -> Bool {
        state.isSaving = true
        state.inlineError = nil
        do {
            let updated = try await runtime.settings.upsertMcpServer(
                previousName: previousName,
                server: server.toRuntimeModel()
            ).map(McpServerItem.init(runtime:))
            state.items = updated
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "upsertServer succeeded name=\(server.name)"
            )
            return true
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "upsertServer failed name=\(server.name): \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "mcp.error.save_failed_generic",
                detailedKey: "mcp.error.save_failed",
                error: error
            )
            return false
        }
    }

    func deleteServer(name: String) async -> Bool {
        state.isSaving = true
        state.inlineError = nil
        do {
            let updated = try await runtime.settings.deleteMcpServer(name: name)
                .map(McpServerItem.init(runtime:))
            state.items = updated
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "deleteServer succeeded name=\(name)"
            )
            return true
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "deleteServer failed name=\(name): \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "mcp.error.delete_failed_generic",
                detailedKey: "mcp.error.delete_failed",
                error: error
            )
            return false
        }
    }

    private func formatError(
        genericKey: String.LocalizationValue,
        detailedKey: String.LocalizationValue,
        error: Error
    ) -> String {
        let message = error.localizedDescription.trimmingCharacters(in: .whitespacesAndNewlines)
        if message.isEmpty {
            return String(localized: genericKey)
        }
        return String(format: String(localized: detailedKey), message)
    }
}
