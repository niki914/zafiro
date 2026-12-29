import Foundation
import Observation
@preconcurrency import ZafiroCore

struct SkillListItem: Identifiable, Equatable, Sendable {
    let id: String
    let name: String
    let description: String
    let relativePath: String
    let enabled: Bool

    var displayTitle: String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? id : trimmed
    }

    var displaySummary: String {
        let trimmed = description.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? relativePath : trimmed
    }

    init(
        id: String,
        name: String,
        description: String,
        relativePath: String,
        enabled: Bool
    ) {
        self.id = id
        self.name = name
        self.description = description
        self.relativePath = relativePath
        self.enabled = enabled
    }

    init(runtime: RuntimeSkillMetadata) {
        self.id = runtime.id
        self.name = runtime.name
        self.description = runtime.description_
        self.relativePath = runtime.relativePath
        self.enabled = runtime.enabled
    }
}

struct SkillDetailItem: Equatable, Sendable {
    let id: String
    let name: String
    let description: String
    let relativePath: String
    let content: String
    let enabled: Bool

    var displayTitle: String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? id : trimmed
    }

    init(runtime: RuntimeLoadedSkill) {
        self.id = runtime.id
        self.name = runtime.name
        self.description = runtime.description_
        self.relativePath = runtime.relativePath
        self.content = runtime.content
        self.enabled = runtime.enabled
    }
}

struct SkillImportConflict: Equatable, Sendable {
    let targetName: String
    let tempParentURL: URL
    let sourceDirURL: URL
}

private enum SkillImportStagingResult: Sendable {
    case staged(tempParentURL: URL, sourceDirURL: URL)
    case failed(reason: String)
}

@MainActor
@Observable
final class SkillsSettingsStore {
    struct State: Equatable {
        var items: [SkillListItem] = []
        var isLoading: Bool = false
        var hasLoaded: Bool = false
        var isSaving: Bool = false
        var isImporting: Bool = false
        var inlineError: String? = nil
        var importConflict: SkillImportConflict? = nil
    }

    private let runtime: ZafiroAppleRuntime
    private static let logTag = "niki914_zafiro_SkillsSettingsStore"

    private(set) var state = State()

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func dismissError() {
        state.inlineError = nil
    }

    func load() async {
        guard !state.isLoading else { return }
        state.isLoading = true
        state.inlineError = nil
        do {
            let loaded = try await runtime.settings.loadSkills()
                .map(SkillListItem.init(runtime:))
                .sorted { $0.id.localizedCaseInsensitiveCompare($1.id) == .orderedAscending }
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
                genericKey: "skills.error.load_failed_generic",
                detailedKey: "skills.error.load_failed",
                error: error
            )
        }
    }

    func loadSkill(id: String) async -> SkillDetailItem? {
        state.inlineError = nil
        do {
            guard let loaded = try await runtime.settings.loadSkill(id: id) else {
                return nil
            }
            return SkillDetailItem(runtime: loaded)
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "loadSkill failed id=\(id): \(error.localizedDescription)"
            )
            state.inlineError = formatError(
                genericKey: "skills.error.load_failed_generic",
                detailedKey: "skills.error.load_failed",
                error: error
            )
            return nil
        }
    }

    func setSkillEnabled(id: String, enabled: Bool) async {
        guard let index = state.items.firstIndex(where: { $0.id == id }) else { return }
        let previousItems = state.items
        let current = state.items[index]
        guard current.enabled != enabled else { return }

        state.items[index] = SkillListItem(
            id: current.id,
            name: current.name,
            description: current.description,
            relativePath: current.relativePath,
            enabled: enabled
        )
        state.isSaving = true
        state.inlineError = nil

        do {
            let updated = try await runtime.settings.setSkillEnabled(id: id, enabled: enabled)
                .map(SkillListItem.init(runtime:))
                .sorted { $0.id.localizedCaseInsensitiveCompare($1.id) == .orderedAscending }
            state.items = updated
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(
                level: .info,
                tag: Self.logTag,
                message: "setSkillEnabled id=\(id) enabled=\(enabled)"
            )
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "setSkillEnabled failed id=\(id): \(error.localizedDescription)"
            )
            state.items = previousItems
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "skills.error.save_failed_generic",
                detailedKey: "skills.error.save_failed",
                error: error
            )
        }
    }

    func saveSkillContent(id: String, content: String) async -> SkillDetailItem? {
        state.isSaving = true
        state.inlineError = nil
        do {
            let saved = try await runtime.settings.saveSkillContent(id: id, content: content)
            let detail = SkillDetailItem(runtime: saved)
            state.isSaving = false
            runtime.logs.log(level: .info, tag: Self.logTag, message: "saveSkillContent id=\(id)")
            await refreshAfterMutation()
            return detail
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "saveSkillContent failed id=\(id): \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "skills.error.save_failed_generic",
                detailedKey: "skills.error.save_failed",
                error: error
            )
            return nil
        }
    }

    func deleteSkill(id: String) async -> Bool {
        state.isSaving = true
        state.inlineError = nil
        do {
            let updated = try await runtime.settings.deleteSkill(id: id)
                .map(SkillListItem.init(runtime:))
                .sorted { $0.id.localizedCaseInsensitiveCompare($1.id) == .orderedAscending }
            state.items = updated
            state.hasLoaded = true
            state.isSaving = false
            runtime.logs.log(level: .info, tag: Self.logTag, message: "deleteSkill id=\(id)")
            return true
        } catch {
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "deleteSkill failed id=\(id): \(error.localizedDescription)"
            )
            state.isSaving = false
            state.inlineError = formatError(
                genericKey: "skills.error.delete_failed_generic",
                detailedKey: "skills.error.delete_failed",
                error: error
            )
            return false
        }
    }

    func importSkill(from securityScopedURL: URL) async {
        guard !state.isImporting else { return }
        state.isImporting = true
        state.inlineError = nil

        let stagingResult = await Task.detached(priority: .userInitiated) {
            Self.copyFolderToTempCache(from: securityScopedURL)
        }.value

        switch stagingResult {
        case .staged(let tempParentURL, let sourceDirURL):
            await executeImport(
                tempParentURL: tempParentURL,
                sourceDirURL: sourceDirURL,
                overwrite: false
            )
        case .failed(let reason):
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "copyFolderToTempCache failed: \(reason)"
            )
            state.isImporting = false
            state.inlineError = String(localized: "skills.import.resolve_failed")
        }
    }

    func confirmImportConflict() async {
        guard let conflict = state.importConflict else { return }
        state.importConflict = nil
        state.isImporting = true
        state.inlineError = nil
        await executeImport(
            tempParentURL: conflict.tempParentURL,
            sourceDirURL: conflict.sourceDirURL,
            overwrite: true
        )
    }

    func dismissImportConflict() {
        guard let conflict = state.importConflict else { return }
        state.importConflict = nil
        removeTempParent(conflict.tempParentURL)
    }

    func reportImportPickerFailure(_ error: Error) {
        runtime.logs.log(
            level: .warn,
            tag: Self.logTag,
            message: "fileImporter failed: \(error.localizedDescription)"
        )
        state.inlineError = String(localized: "skills.import.resolve_failed")
    }

    private func executeImport(
        tempParentURL: URL,
        sourceDirURL: URL,
        overwrite: Bool
    ) async {
        do {
            let result = try await runtime.settings.importSkill(
                sourceDirPath: sourceDirURL.path,
                overwrite: overwrite
            )
            state.isImporting = false
            switch onEnum(of: result) {
            case .success:
                removeTempParent(tempParentURL)
                await refreshAfterMutation()
            case .noSkillFile:
                removeTempParent(tempParentURL)
                state.inlineError = String(localized: "skills.import.no_skill_file")
            case .conflict(let conflict):
                state.importConflict = SkillImportConflict(
                    targetName: conflict.targetName,
                    tempParentURL: tempParentURL,
                    sourceDirURL: sourceDirURL
                )
            case .error(let err):
                removeTempParent(tempParentURL)
                let message = err.message.trimmingCharacters(in: .whitespacesAndNewlines)
                state.inlineError = message.isEmpty
                    ? String(localized: "skills.import.resolve_failed")
                    : message
            }
        } catch {
            removeTempParent(tempParentURL)
            state.isImporting = false
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "importSkill failed: \(error.localizedDescription)"
            )
            state.inlineError = String(localized: "skills.import.resolve_failed")
        }
    }

    private func refreshAfterMutation() async {
        if let loaded = try? await runtime.settings.loadSkills() {
            state.items = loaded
                .map(SkillListItem.init(runtime:))
                .sorted { $0.id.localizedCaseInsensitiveCompare($1.id) == .orderedAscending }
            state.hasLoaded = true
        }
    }

    private nonisolated static func copyFolderToTempCache(
        from sourceURL: URL
    ) -> SkillImportStagingResult {
        let didStartAccess = sourceURL.startAccessingSecurityScopedResource()
        defer {
            if didStartAccess {
                sourceURL.stopAccessingSecurityScopedResource()
            }
        }

        let fileManager = FileManager.default
        guard let cachesDir = fileManager.urls(for: .cachesDirectory, in: .userDomainMask).first else {
            return .failed(reason: "caches directory unavailable")
        }

        let rawName = sourceURL.lastPathComponent.trimmingCharacters(in: .whitespacesAndNewlines)
        let folderName = rawName.isEmpty ? "imported_skill" : rawName
        let tempParentURL = cachesDir.appendingPathComponent(
            "skill-import-\(UUID().uuidString)",
            isDirectory: true
        )
        let destinationURL = tempParentURL.appendingPathComponent(folderName, isDirectory: true)

        var coordinatorError: NSError?
        var copyError: Error?
        let coordinator = NSFileCoordinator(filePresenter: nil)
        coordinator.coordinate(readingItemAt: sourceURL, options: [], error: &coordinatorError) { coordinatedURL in
            do {
                try fileManager.createDirectory(at: tempParentURL, withIntermediateDirectories: true)
                try fileManager.copyItem(at: coordinatedURL, to: destinationURL)
            } catch {
                copyError = error
            }
        }

        if let error = coordinatorError ?? copyError {
            try? fileManager.removeItem(at: tempParentURL)
            return .failed(reason: error.localizedDescription)
        }
        return .staged(tempParentURL: tempParentURL, sourceDirURL: destinationURL)
    }

    private func removeTempParent(_ url: URL) {
        try? FileManager.default.removeItem(at: url)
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
