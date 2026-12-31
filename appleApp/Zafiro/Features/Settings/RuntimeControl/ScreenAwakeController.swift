import Foundation
@preconcurrency import ZafiroCore
#if os(iOS)
import UIKit
#endif

@MainActor
final class ScreenAwakeController {
    private(set) var isEnabled: Bool
    private(set) var isTurnActive: Bool = false

    private var isApplyingAwake: Bool = false
    private var observeTasks: [Task<Void, Never>] = []
    #if os(macOS)
    private var activityToken: NSObjectProtocol?
    #endif

    init(initialEnabled: Bool = true) {
        self.isEnabled = initialEnabled
    }

    func startObserving(runtime: ZafiroAppleRuntime) {
        cancelObservationTasks()

        let agent = runtime.mainAgent
        isTurnActive = Self.isRunning(agent.status.value)
        reconcile()

        let loadEnabledTask = Task { [weak self] in
            do {
                let appState = try await runtime.settings.loadAppState()
                guard !Task.isCancelled, let self else { return }
                self.isEnabled = appState.keepScreenOn
                self.reconcile()
            } catch {
                guard !Task.isCancelled else { return }
                runtime.logs.log(
                    level: .warn,
                    tag: Self.logTag,
                    message: "Failed to load keepScreenOn setting: \(error.localizedDescription)"
                )
            }
        }

        let statusTask = Task { [weak self] in
            for await status in agent.status {
                guard !Task.isCancelled, let self else { break }
                let running = Self.isRunning(status)
                if self.isTurnActive != running {
                    self.isTurnActive = running
                    self.reconcile()
                }
            }
        }

        observeTasks = [loadEnabledTask, statusTask]
    }

    func setEnabled(_ enabled: Bool) {
        guard isEnabled != enabled else { return }
        isEnabled = enabled
        reconcile()
    }

    func setTurnActive(_ active: Bool) {
        guard isTurnActive != active else { return }
        isTurnActive = active
        reconcile()
    }

    func shutdown() {
        cancelObservationTasks()
        isTurnActive = false
        reconcile()
    }

    private func cancelObservationTasks() {
        for task in observeTasks {
            task.cancel()
        }
        observeTasks.removeAll()
    }

    private func reconcile() {
        let shouldKeepAwake = isEnabled && isTurnActive
        guard shouldKeepAwake != isApplyingAwake else { return }
        isApplyingAwake = shouldKeepAwake

        #if os(iOS)
        UIApplication.shared.isIdleTimerDisabled = shouldKeepAwake
        #elseif os(macOS)
        if shouldKeepAwake {
            activityToken = ProcessInfo.processInfo.beginActivity(
                options: .idleDisplaySleepDisabled,
                reason: "Zafiro active generation"
            )
        } else if let token = activityToken {
            ProcessInfo.processInfo.endActivity(token)
            activityToken = nil
        }
        #endif
    }

    private static func isRunning(_ state: any AgentState) -> Bool {
        switch onEnum(of: state) {
        case .idle:
            return false
        case .generating, .thinking, .toolRunning, .waitingApproval, .stopping:
            return true
        }
    }

    private static let logTag = "niki914_zafiro_ScreenAwakeController"
}
