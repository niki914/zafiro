import SwiftUI

enum SettingsGroupID: String, CaseIterable, Identifiable, Hashable, Sendable {
    // Model
    case modelConfig
    case memory
    case contextInjection
    case runtimeControl

    // General
    case appearance
    case backup
    case generalSettings

    // Ability
    case tools
    case skills
    case mcp
    case hook

    // Extensions
    case quickPrompts
    case actions
    case mcpService

    // Rules
    case takeover
    case executionRules
    case maskingRules

    // App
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
                        summaryKey: "settings.tools.summary"
                    ),
                    SettingsRowSpec(
                        id: .skills,
                        titleKey: "settings.skills.title",
                        summaryKey: "settings.skills.summary"
                    ),
                    SettingsRowSpec(
                        id: .mcp,
                        titleKey: "settings.mcp.title",
                        summaryKey: "settings.mcp.summary"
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
                        summaryKey: "settings.execution_rules.summary"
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

struct SettingsRowLabel: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    let titleKey: String
    let summaryKey: String?
    let trailingText: String?

    init(
        titleKey: String,
        summaryKey: String? = nil,
        trailingText: String? = nil
    ) {
        self.titleKey = titleKey
        self.summaryKey = summaryKey
        self.trailingText = trailingText
    }

    var body: some View {
        if dynamicTypeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                titleAndSummary
                trailingLabel
            }
            .padding(.vertical, 2)
        } else {
            HStack(alignment: .center, spacing: 12) {
                titleAndSummary
                    .frame(minWidth: 120, maxWidth: .infinity, alignment: .leading)
                trailingLabel
                    .layoutPriority(1)
            }
            .padding(.vertical, 2)
        }
    }

    private var titleAndSummary: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(LocalizedStringKey(titleKey))
                .foregroundStyle(.primary)
                .lineLimit(2)

            if let summaryKey {
                Text(LocalizedStringKey(summaryKey))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
            }
        }
    }

    @ViewBuilder
    private var trailingLabel: some View {
        if let trailingText, !trailingText.isEmpty {
            Text(trailingText)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .lineLimit(1)
                .truncationMode(.tail)
        }
    }
}
