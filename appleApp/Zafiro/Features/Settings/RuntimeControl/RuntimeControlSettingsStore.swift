import Foundation
import Observation
@preconcurrency import ZafiroCore

enum RepetitionSensitivityOption: String, CaseIterable, Identifiable, Sendable {
    case off = "off"
    case relaxed = "relaxed"
    case loose = "loose"
    case standard = "standard"
    case strict = "strict"
    case stricter = "stricter"
    case strictest = "strictest"

    static let defaultOption: RepetitionSensitivityOption = .loose

    var id: String { rawValue }

    var titleKey: String {
        switch self {
        case .off:
            return "runtime_control.sensitivity.off"
        case .relaxed:
            return "runtime_control.sensitivity.relaxed"
        case .loose:
            return "runtime_control.sensitivity.loose"
        case .standard:
            return "runtime_control.sensitivity.standard"
        case .strict:
            return "runtime_control.sensitivity.strict"
        case .stricter:
            return "runtime_control.sensitivity.stricter"
        case .strictest:
            return "runtime_control.sensitivity.strictest"
        }
    }

    static func fromWire(_ value: String) -> RepetitionSensitivityOption {
        let normalized = value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return allCases.first(where: { $0.rawValue == normalized }) ?? defaultOption
    }
}

@MainActor
@Observable
final class RuntimeControlSettingsStore {
    var idleTimeoutSeconds: Double = 60
    var retryMaxAttempts: Int = 3
    var repetitionSensitivity: String = RepetitionSensitivityOption.defaultOption.rawValue
    var compactionThresholdPercent: Int = 70
    var keepScreenOn: Bool = true
    var stopRoundOnCommandDeny: Bool = true

    private(set) var isLoading: Bool = false
    private(set) var isSaving: Bool = false
    var errorMessage: String? = nil

    private let runtime: ZafiroAppleRuntime
    private let onKeepScreenOnChanged: (Bool) -> Void
    private var persistTask: Task<Void, Never>?
    private var persistRevision: Int = 0

    private struct PersistSnapshot: Sendable {
        let idleTimeoutSeconds: Int64
        let retryMaxAttempts: Int32
        let repetitionSensitivity: String
        let compactionThresholdPercent: Int32
        let keepScreenOn: Bool
        let stopRoundOnCommandDeny: Bool
    }

    init(
        runtime: ZafiroAppleRuntime,
        onKeepScreenOnChanged: @escaping (Bool) -> Void = { _ in }
    ) {
        self.runtime = runtime
        self.onKeepScreenOnChanged = onKeepScreenOnChanged
    }

    func load() async {
        isLoading = true
        errorMessage = nil
        do {
            let appState = try await runtime.settings.loadAppState()
            guard !Task.isCancelled else { return }
            idleTimeoutSeconds = Double(max(0, min(120, appState.llmIdleTimeoutSeconds)))
            retryMaxAttempts = max(0, min(5, Int(appState.llmRetryMaxAttempts)))
            repetitionSensitivity = RepetitionSensitivityOption.fromWire(appState.repetitionSensitivity).rawValue
            compactionThresholdPercent = Self.sanitizeCompactionThreshold(Int(appState.contextCompactionThresholdPercent))
            keepScreenOn = appState.keepScreenOn
            stopRoundOnCommandDeny = appState.stopRoundOnCommandDeny
            isLoading = false
            onKeepScreenOnChanged(keepScreenOn)
        } catch {
            guard !Task.isCancelled else { return }
            isLoading = false
            let format = String(localized: "runtime_control.error.load_failed")
            errorMessage = String(format: format, error.localizedDescription)
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "load runtime control failed: \(error.localizedDescription)"
            )
        }
    }

    func setIdleTimeoutSeconds(_ value: Double) {
        let clamped = max(0, min(120, value))
        idleTimeoutSeconds = clamped
    }

    func commitIdleTimeoutSeconds() {
        let snapped = (idleTimeoutSeconds / 5).rounded() * 5
        idleTimeoutSeconds = max(0, min(120, snapped))
        enqueuePersist()
    }

    func setRetryMaxAttempts(_ attempts: Int) {
        let clamped = max(0, min(5, attempts))
        guard retryMaxAttempts != clamped else { return }
        retryMaxAttempts = clamped
        enqueuePersist()
    }

    func setRepetitionSensitivity(_ wireValue: String) {
        let normalized = RepetitionSensitivityOption.fromWire(wireValue).rawValue
        guard repetitionSensitivity != normalized else { return }
        repetitionSensitivity = normalized
        enqueuePersist()
    }

    func setCompactionThresholdSliderValue(_ rawValue: Double) {
        compactionThresholdPercent = Self.sanitizeCompactionThreshold(Int(rawValue.rounded()))
    }

    func commitCompactionThreshold() {
        compactionThresholdPercent = Self.sanitizeCompactionThreshold(compactionThresholdPercent)
        enqueuePersist()
    }

    func setKeepScreenOn(_ enabled: Bool) {
        guard keepScreenOn != enabled else { return }
        keepScreenOn = enabled
        onKeepScreenOnChanged(enabled)
        enqueuePersist()
    }

    func setStopRoundOnCommandDeny(_ enabled: Bool) {
        guard stopRoundOnCommandDeny != enabled else { return }
        stopRoundOnCommandDeny = enabled
        enqueuePersist()
    }

    static func sanitizeCompactionThreshold(_ value: Int) -> Int {
        if value < 15 { return 0 }
        return max(30, min(95, value))
    }

    private func enqueuePersist() {
        persistRevision += 1
        let revision = persistRevision
        let snapshot = PersistSnapshot(
            idleTimeoutSeconds: Int64(max(0, min(120, idleTimeoutSeconds.rounded()))),
            retryMaxAttempts: Int32(max(0, min(5, retryMaxAttempts))),
            repetitionSensitivity: RepetitionSensitivityOption.fromWire(repetitionSensitivity).rawValue,
            compactionThresholdPercent: Int32(Self.sanitizeCompactionThreshold(compactionThresholdPercent)),
            keepScreenOn: keepScreenOn,
            stopRoundOnCommandDeny: stopRoundOnCommandDeny
        )
        let previousTask = persistTask
        persistTask = Task { [weak self] in
            _ = await previousTask?.value
            await self?.persistSnapshot(snapshot, revision: revision)
        }
    }

    private func persistSnapshot(_ snapshot: PersistSnapshot, revision: Int) async {
        isSaving = true
        errorMessage = nil

        do {
            _ = try await runtime.settings.updateRuntimeControl(
                idleTimeoutSeconds: snapshot.idleTimeoutSeconds,
                retryMaxAttempts: snapshot.retryMaxAttempts,
                repetitionSensitivity: snapshot.repetitionSensitivity,
                compactionThresholdPercent: snapshot.compactionThresholdPercent,
                keepScreenOn: snapshot.keepScreenOn,
                stopRoundOnCommandDeny: snapshot.stopRoundOnCommandDeny
            )
            if revision == persistRevision {
                isSaving = false
            }
        } catch {
            if revision == persistRevision {
                isSaving = false
                let format = String(localized: "runtime_control.error.save_failed")
                errorMessage = String(format: format, error.localizedDescription)
            }
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "save runtime control failed: \(error.localizedDescription)"
            )
        }
    }

    private static let logTag = "niki914_zafiro_RuntimeControlSettingsStore"
}
