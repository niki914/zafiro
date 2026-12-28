import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class MemorySettingsStore {
    enum EditorMode: Equatable, Sendable {
        case add
        case edit(index: Int)
    }

    private(set) var memories: [String] = []
    private(set) var isLoading: Bool = false
    private(set) var isSaving: Bool = false
    var errorMessage: String? = nil
    var editorMode: EditorMode? = nil
    var draftText: String = ""
    var editorValidationError: String? = nil
    var pendingDeleteIndex: Int? = nil

    private let runtime: ZafiroAppleRuntime

    init(runtime: ZafiroAppleRuntime) {
        self.runtime = runtime
    }

    func load() async {
        isLoading = true
        defer { isLoading = false }
        errorMessage = nil
        do {
            let loaded = try await runtime.settings.loadMemories()
            guard !Task.isCancelled else { return }
            memories = loaded
        } catch {
            guard !Task.isCancelled else { return }
            let format = String(localized: "memory.error.load_failed")
            errorMessage = String(format: format, error.localizedDescription)
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "load memories failed: \(error.localizedDescription)"
            )
        }
    }

    func startAdd() {
        editorValidationError = nil
        errorMessage = nil
        draftText = ""
        editorMode = .add
    }

    func startEdit(index: Int) {
        guard memories.indices.contains(index) else { return }
        editorValidationError = nil
        errorMessage = nil
        draftText = memories[index]
        editorMode = .edit(index: index)
    }

    func updateDraftText(_ text: String) {
        draftText = text
        if editorValidationError != nil, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            editorValidationError = nil
        }
    }

    func dismissError() {
        errorMessage = nil
        editorValidationError = nil
    }

    func dismissEditor() {
        // WHY: Alert dismissal fires the isPresented setter alongside Button actions; keep draftText and errorMessage intact so an in-flight save is never clobbered.
        editorMode = nil
        editorValidationError = nil
    }

    func saveDraft(mode: EditorMode, text: String) async {
        guard !isSaving else { return }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            editorValidationError = String(localized: "memory.validation.empty")
            return
        }

        var nextMemories = memories
        switch mode {
        case .add:
            nextMemories.append(trimmed)
        case .edit(let index):
            guard nextMemories.indices.contains(index) else {
                dismissEditor()
                return
            }
            nextMemories[index] = trimmed
        }

        isSaving = true
        errorMessage = nil
        editorValidationError = nil

        do {
            let saved = try await runtime.settings.saveMemories(
                memories: nextMemories,
                nowMs: Self.currentEpochMs()
            )
            memories = saved
            isSaving = false
        } catch {
            isSaving = false
            let format = String(localized: "memory.error.save_failed")
            errorMessage = String(format: format, error.localizedDescription)
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "save memories failed: \(error.localizedDescription)"
            )
        }
    }

    func requestDelete(index: Int) {
        guard memories.indices.contains(index), editorMode == nil else { return }
        pendingDeleteIndex = index
    }

    func cancelDelete() {
        pendingDeleteIndex = nil
    }

    func confirmDelete(index: Int) async {
        guard !isSaving else { return }
        pendingDeleteIndex = nil
        guard memories.indices.contains(index) else { return }

        var nextMemories = memories
        nextMemories.remove(at: index)

        isSaving = true
        errorMessage = nil

        do {
            let saved = try await runtime.settings.saveMemories(
                memories: nextMemories,
                nowMs: Self.currentEpochMs()
            )
            memories = saved
            isSaving = false
        } catch {
            isSaving = false
            let format = String(localized: "memory.error.delete_failed")
            errorMessage = String(format: format, error.localizedDescription)
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "delete memory failed: \(error.localizedDescription)"
            )
        }
    }

    private static func currentEpochMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000)
    }

    private static let logTag = "niki914_zafiro_MemorySettingsStore"
}
