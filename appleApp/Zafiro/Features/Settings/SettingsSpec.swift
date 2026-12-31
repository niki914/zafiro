import SwiftUI

enum SettingsGroupID: String, CaseIterable, Identifiable, Hashable, Sendable {
    case modelConfig
    case memory
    case contextInjection
    case runtimeControl

    case appearance
    case backup
    case generalSettings

    case tools
    case skills
    case mcp
    case hook

    case quickPrompts
    case actions
    case mcpService

    case takeover
    case executionRules
    case maskingRules

    case storage
    case about

    var id: String { rawValue }
}

struct SettingsRowSpec: Identifiable, Hashable {
    let id: SettingsGroupID
    let titleKey: String
    let summaryKey: String?
    let trailingText: String?
    let destination: RootRoute?
    let isEnabled: Bool

    init(
        id: SettingsGroupID,
        titleKey: String,
        summaryKey: String? = nil,
        trailingText: String? = nil,
        destination: RootRoute? = nil,
        isEnabled: Bool = false
    ) {
        self.id = id
        self.titleKey = titleKey
        self.summaryKey = summaryKey
        self.trailingText = trailingText
        self.destination = destination
        self.isEnabled = isEnabled
    }
}

struct SettingsSectionSpec: Identifiable, Hashable {
    let id: String
    let titleKey: String
    let rows: [SettingsRowSpec]
}

enum SettingsHomeSpec {
    static func sections() -> [SettingsSectionSpec] {
        [
            SettingsSectionSpec(
                id: "model",
                titleKey: "settings.section.model",
                rows: [
                    SettingsRowSpec(
                        id: .modelConfig,
                        titleKey: "settings.model.title",
                        summaryKey: "settings.model.summary",
                        destination: .modelConfigs,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .memory,
                        titleKey: "settings.memory.title",
                        summaryKey: "settings.memory.summary",
                        destination: .memory,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .contextInjection,
                        titleKey: "settings.context_injection.title",
                        summaryKey: "settings.context_injection.summary",
                        destination: .contextInjection,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .runtimeControl,
                        titleKey: "settings.runtime_control.title",
                        summaryKey: "settings.runtime_control.summary",
                        destination: .runtimeControl,
                        isEnabled: true
                    ),
                ]
            ),
            SettingsSectionSpec(
                id: "general",
                titleKey: "settings.section.general",
                rows: [
                    SettingsRowSpec(
                        id: .appearance,
                        titleKey: "settings.appearance.title",
                        destination: .appearance,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .backup,
                        titleKey: "settings.backup.title"
                    ),
                    SettingsRowSpec(
                        id: .generalSettings,
                        titleKey: "settings.general.title",
                        summaryKey: "settings.general.summary",
                        destination: .generalSettings,
                        isEnabled: true
                    ),
                ]
            ),
            SettingsSectionSpec(
                id: "ability",
                titleKey: "settings.section.ability",
                rows: [
                    SettingsRowSpec(
                        id: .tools,
                        titleKey: "settings.tools.title",
                        summaryKey: "settings.tools.summary",
                        destination: .tools,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .skills,
                        titleKey: "settings.skills.title",
                        summaryKey: "settings.skills.summary",
                        destination: .skills,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .mcp,
                        titleKey: "settings.mcp.title",
                        summaryKey: "settings.mcp.summary",
                        destination: .mcp,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .hook,
                        titleKey: "settings.hook.title",
                        summaryKey: "settings.hook.summary"
                    ),
                ]
            ),
            SettingsSectionSpec(
                id: "extensions",
                titleKey: "settings.section.extensions",
                rows: [
                    SettingsRowSpec(
                        id: .quickPrompts,
                        titleKey: "settings.quick_prompts.title",
                        summaryKey: "settings.quick_prompts.summary"
                    ),
                    SettingsRowSpec(
                        id: .actions,
                        titleKey: "settings.actions.title",
                        summaryKey: "settings.actions.summary"
                    ),
                    SettingsRowSpec(
                        id: .mcpService,
                        titleKey: "settings.mcp_service.title",
                        summaryKey: "settings.mcp_service.summary"
                    ),
                ]
            ),
            SettingsSectionSpec(
                id: "rules",
                titleKey: "settings.section.rules",
                rows: [
                    SettingsRowSpec(
                        id: .takeover,
                        titleKey: "settings.takeover.title",
                        summaryKey: "settings.takeover.summary"
                    ),
                    SettingsRowSpec(
                        id: .executionRules,
                        titleKey: "settings.execution_rules.title",
                        summaryKey: "settings.execution_rules.summary",
                        destination: .executionRules,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .maskingRules,
                        titleKey: "settings.masking_rules.title",
                        summaryKey: "settings.masking_rules.summary",
                        destination: .maskingRules,
                        isEnabled: true
                    ),
                ]
            ),
            SettingsSectionSpec(
                id: "app",
                titleKey: "settings.section.app",
                rows: [
                    SettingsRowSpec(
                        id: .storage,
                        titleKey: "settings.storage.title",
                        summaryKey: "settings.storage.summary",
                        destination: .storage,
                        isEnabled: true
                    ),
                    SettingsRowSpec(
                        id: .about,
                        titleKey: "settings.about.title",
                        destination: .about,
                        isEnabled: true
                    ),
                ]
            ),
        ]
    }
}
