import CoreGraphics
import Foundation
import Observation
import SwiftUI
@preconcurrency import ZafiroCore

enum AppThemeMode: String, CaseIterable, Identifiable, Sendable {
    case system
    case light
    case dark

    var id: String { rawValue }

    var localizationKey: String {
        switch self {
        case .system: "settings.appearance.theme_mode.system"
        case .light: "settings.appearance.theme_mode.light"
        case .dark: "settings.appearance.theme_mode.dark"
        }
    }

    var preferredColorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }

    static func fromWire(_ value: String) -> AppThemeMode {
        switch value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "system": .system
        case "dark": .dark
        case "light": .light
        default: .light
        }
    }
}

enum ModelChooserStyleOption: String, CaseIterable, Identifiable, Sendable {
    case detailed
    case compact

    var id: String { rawValue }

    var localizationKey: String {
        switch self {
        case .detailed: "settings.appearance.model_chooser.detailed"
        case .compact: "settings.appearance.model_chooser.compact"
        }
    }

    static func fromWire(_ value: String) -> ModelChooserStyleOption {
        switch value.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() {
        case "compact": .compact
        default: .detailed
        }
    }
}

@MainActor
@Observable
final class AppPreferencesStore {
    static let markdownScaleRange: ClosedRange<CGFloat> = 0.6...1.4
    static let markdownScaleStep: CGFloat = 0.05
    static let defaultMarkdownScale: CGFloat = 1.0

    private static let logTag = "niki914_zafiro_AppPreferencesStore"

    private let runtime: ZafiroAppleRuntime
    private let onDisplayPreferencesChanged: () -> Void

    private var themeTask: Task<Void, Never>?
    private var markdownScaleTask: Task<Void, Never>?
    private var modelChooserTask: Task<Void, Never>?
    private var generalPrefsTask: Task<Void, Never>?

    private var themeVersion: Int = 0
    private var markdownScaleVersion: Int = 0
    private var modelChooserVersion: Int = 0
    private var generalPrefsVersion: Int = 0
    private var confirmed = ConfirmedValues()

    private(set) var themeMode: AppThemeMode = .light
    private(set) var markdownScale: CGFloat = AppPreferencesStore.defaultMarkdownScale
    private(set) var modelChooserStyle: ModelChooserStyleOption = .detailed
    private(set) var loadLastConversationOnStartup: Bool = true
    private(set) var alwaysShowMessageActions: Bool = true
    private(set) var alwaysShowDetailedToolOutput: Bool = false
    private(set) var isLoaded: Bool = false

    var preferredColorScheme: ColorScheme? {
        themeMode.preferredColorScheme
    }

    var markdownScalePercent: Int {
        Int((markdownScale * 100).rounded())
    }

    init(
        runtime: ZafiroAppleRuntime,
        onDisplayPreferencesChanged: @escaping () -> Void = {}
    ) {
        self.runtime = runtime
        self.onDisplayPreferencesChanged = onDisplayPreferencesChanged
    }

    func load() async {
        let startThemeVersion = themeVersion
        let startMarkdownScaleVersion = markdownScaleVersion
        let startModelChooserVersion = modelChooserVersion
        let startGeneralPrefsVersion = generalPrefsVersion

        do {
            let state = try await runtime.settings.loadAppState()
            guard !Task.isCancelled else { return }
            let previousDisplaySignature = displaySignature

            if themeVersion == startThemeVersion {
                let loadedTheme = AppThemeMode.fromWire(state.themeMode)
                confirmed.themeMode = loadedTheme
                themeMode = loadedTheme
            }
            if markdownScaleVersion == startMarkdownScaleVersion {
                let loadedScale = Self.clampMarkdownScale(CGFloat(state.markdownScale))
                confirmed.markdownScale = loadedScale
                markdownScale = loadedScale
            }
            if modelChooserVersion == startModelChooserVersion {
                let loadedStyle = ModelChooserStyleOption.fromWire(state.modelChooserStyle)
                confirmed.modelChooserStyle = loadedStyle
                modelChooserStyle = loadedStyle
            }
            if generalPrefsVersion == startGeneralPrefsVersion {
                confirmed.loadLastConversationOnStartup = state.loadLastConversationOnStartup
                confirmed.alwaysShowMessageActions = state.alwaysShowMessageActions
                confirmed.alwaysShowDetailedToolOutput = state.alwaysShowDetailedToolOutput
                loadLastConversationOnStartup = state.loadLastConversationOnStartup
                alwaysShowMessageActions = state.alwaysShowMessageActions
                alwaysShowDetailedToolOutput = state.alwaysShowDetailedToolOutput
            }

            isLoaded = true
            if displaySignature != previousDisplaySignature {
                onDisplayPreferencesChanged()
            }
        } catch {
            guard !Task.isCancelled else { return }
            runtime.logs.log(
                level: .warn,
                tag: Self.logTag,
                message: "Failed to load app preferences: \(error.localizedDescription)"
            )
        }
    }

    func setThemeMode(_ mode: AppThemeMode) {
        guard mode != themeMode else { return }
        themeVersion &+= 1
        let attemptVersion = themeVersion
        themeMode = mode
        themeTask?.cancel()
        themeTask = Task { [weak self] in
            guard let self else { return }
            do {
                let saved = try await runtime.settings.updateThemeMode(mode: mode.rawValue)
                guard !Task.isCancelled, themeVersion == attemptVersion else { return }
                confirmed.themeMode = AppThemeMode.fromWire(saved.themeMode)
            } catch {
                guard !Task.isCancelled, themeVersion == attemptVersion else { return }
                themeMode = confirmed.themeMode
                runtime.logs.log(
                    level: .warn,
                    tag: Self.logTag,
                    message: "Failed to update theme mode (\(mode.rawValue)): \(error.localizedDescription)"
                )
            }
        }
    }

    func setMarkdownScale(_ scale: CGFloat) {
        let clamped = Self.clampMarkdownScale(scale)
        guard abs(clamped - markdownScale) > 0.0001 else { return }
        markdownScaleVersion &+= 1
        let attemptVersion = markdownScaleVersion
        markdownScale = clamped
        onDisplayPreferencesChanged()
        markdownScaleTask?.cancel()
        markdownScaleTask = Task { [weak self] in
            guard let self else { return }
            do {
                let saved = try await runtime.settings.updateMarkdownScale(scale: Float(clamped))
                guard !Task.isCancelled, markdownScaleVersion == attemptVersion else { return }
                confirmed.markdownScale = Self.clampMarkdownScale(CGFloat(saved.markdownScale))
            } catch {
                guard !Task.isCancelled, markdownScaleVersion == attemptVersion else { return }
                let rollbackScale = confirmed.markdownScale
                if abs(markdownScale - rollbackScale) > 0.0001 {
                    markdownScale = rollbackScale
                    onDisplayPreferencesChanged()
                }
                runtime.logs.log(
                    level: .warn,
                    tag: Self.logTag,
                    message: "Failed to update markdown scale (\(clamped)): \(error.localizedDescription)"
                )
            }
        }
    }

    func setModelChooserStyle(_ style: ModelChooserStyleOption) {
        guard style != modelChooserStyle else { return }
        modelChooserVersion &+= 1
        let attemptVersion = modelChooserVersion
        modelChooserStyle = style
        modelChooserTask?.cancel()
        modelChooserTask = Task { [weak self] in
            guard let self else { return }
            do {
                let saved = try await runtime.settings.updateModelChooserStyle(style: style.rawValue)
                guard !Task.isCancelled, modelChooserVersion == attemptVersion else { return }
                confirmed.modelChooserStyle = ModelChooserStyleOption.fromWire(saved.modelChooserStyle)
            } catch {
                guard !Task.isCancelled, modelChooserVersion == attemptVersion else { return }
                modelChooserStyle = confirmed.modelChooserStyle
                runtime.logs.log(
                    level: .warn,
                    tag: Self.logTag,
                    message: "Failed to update model chooser style (\(style.rawValue)): \(error.localizedDescription)"
                )
            }
        }
    }

    func setLoadLastConversationOnStartup(_ enabled: Bool) {
        updateGeneralPreferences(
            loadLastConversationOnStartup: enabled,
            alwaysShowMessageActions: alwaysShowMessageActions,
            alwaysShowDetailedToolOutput: alwaysShowDetailedToolOutput
        )
    }

    func setAlwaysShowMessageActions(_ enabled: Bool) {
        updateGeneralPreferences(
            loadLastConversationOnStartup: loadLastConversationOnStartup,
            alwaysShowMessageActions: enabled,
            alwaysShowDetailedToolOutput: alwaysShowDetailedToolOutput
        )
    }

    func setAlwaysShowDetailedToolOutput(_ enabled: Bool) {
        updateGeneralPreferences(
            loadLastConversationOnStartup: loadLastConversationOnStartup,
            alwaysShowMessageActions: alwaysShowMessageActions,
            alwaysShowDetailedToolOutput: enabled
        )
    }

    func updateGeneralPreferences(
        loadLastConversationOnStartup: Bool,
        alwaysShowMessageActions: Bool,
        alwaysShowDetailedToolOutput: Bool
    ) {
        let didChangeDisplay = self.alwaysShowMessageActions != alwaysShowMessageActions
            || self.alwaysShowDetailedToolOutput != alwaysShowDetailedToolOutput
        let didChangeAny = didChangeDisplay
            || self.loadLastConversationOnStartup != loadLastConversationOnStartup
        guard didChangeAny else { return }

        generalPrefsVersion &+= 1
        let attemptVersion = generalPrefsVersion

        self.loadLastConversationOnStartup = loadLastConversationOnStartup
        self.alwaysShowMessageActions = alwaysShowMessageActions
        self.alwaysShowDetailedToolOutput = alwaysShowDetailedToolOutput

        if didChangeDisplay {
            onDisplayPreferencesChanged()
        }

        generalPrefsTask?.cancel()
        generalPrefsTask = Task { [weak self] in
            guard let self else { return }
            do {
                let saved = try await runtime.settings.updateGeneralPreferences(
                    loadLastConversationOnStartup: loadLastConversationOnStartup,
                    alwaysShowMessageActions: alwaysShowMessageActions,
                    alwaysShowDetailedToolOutput: alwaysShowDetailedToolOutput
                )
                guard !Task.isCancelled, generalPrefsVersion == attemptVersion else { return }
                confirmed.loadLastConversationOnStartup = saved.loadLastConversationOnStartup
                confirmed.alwaysShowMessageActions = saved.alwaysShowMessageActions
                confirmed.alwaysShowDetailedToolOutput = saved.alwaysShowDetailedToolOutput
            } catch {
                guard !Task.isCancelled, generalPrefsVersion == attemptVersion else { return }
                let rollbackDisplayChanged = self.alwaysShowMessageActions != confirmed.alwaysShowMessageActions
                    || self.alwaysShowDetailedToolOutput != confirmed.alwaysShowDetailedToolOutput
                self.loadLastConversationOnStartup = confirmed.loadLastConversationOnStartup
                self.alwaysShowMessageActions = confirmed.alwaysShowMessageActions
                self.alwaysShowDetailedToolOutput = confirmed.alwaysShowDetailedToolOutput
                if rollbackDisplayChanged {
                    onDisplayPreferencesChanged()
                }
                runtime.logs.log(
                    level: .warn,
                    tag: Self.logTag,
                    message: "Failed to update general preferences: \(error.localizedDescription)"
                )
            }
        }
    }

    static func clampMarkdownScale(_ value: CGFloat) -> CGFloat {
        guard value.isFinite else { return defaultMarkdownScale }
        return min(max(value, markdownScaleRange.lowerBound), markdownScaleRange.upperBound)
    }

    private var displaySignature: DisplaySignature {
        DisplaySignature(
            markdownScale: markdownScale,
            alwaysShowMessageActions: alwaysShowMessageActions,
            alwaysShowDetailedToolOutput: alwaysShowDetailedToolOutput
        )
    }

    private struct ConfirmedValues {
        var themeMode: AppThemeMode = .light
        var markdownScale: CGFloat = 1.0
        var modelChooserStyle: ModelChooserStyleOption = .detailed
        var loadLastConversationOnStartup: Bool = true
        var alwaysShowMessageActions: Bool = true
        var alwaysShowDetailedToolOutput: Bool = false
    }

    private struct DisplaySignature: Equatable {
        let markdownScale: CGFloat
        let alwaysShowMessageActions: Bool
        let alwaysShowDetailedToolOutput: Bool
    }
}
