import SwiftUI

struct ModelSwitchSheet: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let savedConfigs: [ChatConfigOption]
    let activeConfig: ChatConfigOption?
    let onSelectConfig: (String) -> Void
    let onSelectModel: (String, String) -> Void
    let onUpdateThinkingLevel: (String, String) -> Void

    @State private var searchQuery = ""
    @State private var selectionFeedbackCount = 0

    private var allSelectableModels: [AvailableModelEntry] {
        activeConfig?.selectableModels ?? []
    }

    private var filteredModels: [AvailableModelEntry] {
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !query.isEmpty else { return allSelectableModels }
        return allSelectableModels.filter { $0.id.lowercased().contains(query) }
    }

    init(
        savedConfigs: [ChatConfigOption],
        activeConfig: ChatConfigOption?,
        onSelectConfig: @escaping (String) -> Void,
        onSelectModel: @escaping (String, String) -> Void,
        onUpdateThinkingLevel: @escaping (String, String) -> Void
    ) {
        self.savedConfigs = savedConfigs
        self.activeConfig = activeConfig
        self.onSelectConfig = onSelectConfig
        self.onSelectModel = onSelectModel
        self.onUpdateThinkingLevel = onUpdateThinkingLevel
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("chat.model_sheet.title")
                .font(.headline.weight(.semibold))
                .foregroundStyle(.primary)
                .padding(.horizontal, 20)
                .padding(.top, 20)
                .padding(.bottom, 12)

            headerControls
                .padding(.bottom, 10)

            Divider()

            modelListContent
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .onChange(of: activeConfig?.id) { _, _ in
            searchQuery = ""
        }
        .sensoryFeedback(.selection, trigger: selectionFeedbackCount)
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        #if os(macOS)
        .frame(minWidth: 420, minHeight: 460)
        #endif
    }

    private var headerControls: some View {
        VStack(alignment: .leading, spacing: 12) {
            configSection
            thinkingSection
            modelSearchSection
        }
    }

    private var configSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("chat.model_sheet.section_config")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 20)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(savedConfigs) { config in
                        let isSelected = config.id == activeConfig?.id
                        ModelSwitchChip(
                            title: config.displayName,
                            isSelected: isSelected,
                            reduceMotion: reduceMotion
                        ) {
                            selectionFeedbackCount += 1
                            onSelectConfig(config.id)
                        }
                    }
                }
                .padding(.horizontal, 20)
            }
        }
    }

    private var thinkingSection: some View {
        let currentWire = ThinkingLevelOption.normalizedWireValue(activeConfig?.thinkingLevel ?? "")

        return VStack(alignment: .leading, spacing: 8) {
            Text("chat.model_sheet.section_thinking")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 20)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(ThinkingLevelOption.allOptions) { option in
                        let isSelected = option.wireValue == currentWire
                        ModelSwitchChip(
                            titleKey: LocalizedStringKey(option.localizationKey),
                            isSelected: isSelected,
                            reduceMotion: reduceMotion
                        ) {
                            guard let activeConfig else { return }
                            selectionFeedbackCount += 1
                            onUpdateThinkingLevel(activeConfig.id, option.wireValue)
                        }
                        .disabled(activeConfig == nil)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
    }

    private var modelSearchSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("chat.model_sheet.section_model")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
                .padding(.horizontal, 20)

            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)

                TextField(
                    text: $searchQuery,
                    prompt: Text("chat.model_sheet.search_placeholder")
                ) {
                    EmptyView()
                }
                .textFieldStyle(.plain)
                #if os(iOS)
                .textInputAutocapitalization(.never)
                #endif
                .autocorrectionDisabled()
                .writingToolsBehavior(.disabled)

                if !searchQuery.isEmpty {
                    Button {
                        searchQuery = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("common.clear"))
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 8)
            .background(
                Color.secondary.opacity(0.12),
                in: RoundedRectangle(cornerRadius: 12, style: .continuous)
            )
            .padding(.horizontal, 20)
        }
    }

    @ViewBuilder
    private var modelListContent: some View {
        if filteredModels.isEmpty {
            let emptyKey: LocalizedStringKey = allSelectableModels.isEmpty
                ? "chat.model_sheet.empty_models"
                : "chat.model_sheet.no_matching_models"
            Text(emptyKey)
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 20)
                .padding(.vertical, 16)
            Spacer(minLength: 0)
        } else {
            ScrollView {
                LazyVStack(spacing: 4) {
                    ForEach(filteredModels) { item in
                        let isSelected = item.id == activeConfig?.model
                        ModelOptionRow(
                            modelId: item.id,
                            isSelected: isSelected
                        ) {
                            guard let activeConfig else { return }
                            selectionFeedbackCount += 1
                            onSelectModel(activeConfig.id, item.id)
                        }
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
            }
            .scrollDismissesKeyboard(.interactively)
        }
    }
}

private struct ModelSwitchChip: View {
    private enum LabelContent {
        case text(String)
        case localized(LocalizedStringKey)
    }

    private let content: LabelContent
    let isSelected: Bool
    let reduceMotion: Bool
    let onTap: () -> Void

    init(
        title: String,
        isSelected: Bool,
        reduceMotion: Bool,
        onTap: @escaping () -> Void
    ) {
        self.content = .text(title)
        self.isSelected = isSelected
        self.reduceMotion = reduceMotion
        self.onTap = onTap
    }

    init(
        titleKey: LocalizedStringKey,
        isSelected: Bool,
        reduceMotion: Bool,
        onTap: @escaping () -> Void
    ) {
        self.content = .localized(titleKey)
        self.isSelected = isSelected
        self.reduceMotion = reduceMotion
        self.onTap = onTap
    }

    var body: some View {
        Button(action: onTap) {
            labelView
                .font(.subheadline.weight(isSelected ? .semibold : .regular))
                .lineLimit(1)
                .frame(minWidth: 44)
                .padding(.horizontal, 14)
                .padding(.vertical, 7)
                .background(
                    isSelected
                        ? Color.accentColor.opacity(0.18)
                        : Color.secondary.opacity(0.12),
                    in: Capsule()
                )
                .foregroundStyle(isSelected ? Color.accentColor : Color.primary)
                .animation(reduceMotion ? nil : .easeInOut(duration: 0.2), value: isSelected)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    @ViewBuilder
    private var labelView: some View {
        switch content {
        case .text(let value):
            Text(value)
        case .localized(let key):
            Text(key)
        }
    }
}

private struct ModelOptionRow: View {
    let modelId: String
    let isSelected: Bool
    let onTap: () -> Void

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 12) {
                Text(modelId)
                    .font(.body)
                    .foregroundStyle(isSelected ? Color.accentColor : Color.primary)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)

                Spacer(minLength: 8)

                if isSelected {
                    Image(systemName: "checkmark")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                }
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 12)
            .frame(minHeight: 48)
            .background(
                isSelected ? Color.accentColor.opacity(0.12) : Color.clear,
                in: RoundedRectangle(cornerRadius: 14, style: .continuous)
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

#Preview("Model Switch Sheet") {
    let sampleConfigs = [
        ChatConfigOption(
            id: "openai-main",
            name: "OpenAI",
            provider: "openai",
            model: "gpt-5.4",
            protocolId: "openai_responses",
            thinkingLevel: "medium",
            availableModels: [
                AvailableModelEntry(id: "gpt-5.4", isRemote: true),
                AvailableModelEntry(id: "gpt-5.4-mini", isRemote: true),
                AvailableModelEntry(id: "o3", isRemote: true),
            ]
        ),
        ChatConfigOption(
            id: "claude-work",
            name: "Claude",
            provider: "anthropic",
            model: "claude-sonnet-4-5",
            protocolId: "anthropic_messages",
            thinkingLevel: "high",
            availableModels: [
                AvailableModelEntry(id: "claude-sonnet-4-5", isRemote: true),
                AvailableModelEntry(id: "claude-opus-4-1", isRemote: true),
            ]
        ),
    ]

    ModelSwitchSheet(
        savedConfigs: sampleConfigs,
        activeConfig: sampleConfigs.first,
        onSelectConfig: { _ in },
        onSelectModel: { _, _ in },
        onUpdateThinkingLevel: { _, _ in }
    )
}

#Preview("Model Switch Sheet - Empty Models") {
    let emptyConfig = ChatConfigOption(
        id: "custom-empty",
        name: "Custom",
        provider: "custom",
        model: "",
        protocolId: "openai_chat_completions",
        thinkingLevel: "",
        availableModels: []
    )

    ModelSwitchSheet(
        savedConfigs: [emptyConfig],
        activeConfig: emptyConfig,
        onSelectConfig: { _ in },
        onSelectModel: { _, _ in },
        onUpdateThinkingLevel: { _, _ in }
    )
}
