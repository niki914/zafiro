import SwiftUI

struct HomeCompactModelMenu: View {
    let titleText: String
    let savedConfigs: [ChatConfigOption]
    let activeConfig: ChatConfigOption?
    let onSelectConfig: (String) -> Void

    init(
        titleText: String,
        savedConfigs: [ChatConfigOption],
        activeConfig: ChatConfigOption? = nil,
        onSelectConfig: @escaping (String) -> Void
    ) {
        self.titleText = titleText
        self.savedConfigs = savedConfigs
        self.activeConfig = activeConfig
        self.onSelectConfig = onSelectConfig
    }

    private var orderedConfigs: [ChatConfigOption] {
        guard let activeId = activeConfig?.id, !activeId.isEmpty else {
            return savedConfigs
        }
        let active = savedConfigs.filter { $0.id == activeId }
        let rest = savedConfigs.filter { $0.id != activeId }
        return active + rest
    }

    var body: some View {
        if savedConfigs.isEmpty {
            Text(titleText)
                .font(.headline.weight(.semibold))
                .foregroundStyle(.primary)
                .lineLimit(1)
                .truncationMode(.tail)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
        } else {
            Menu {
                ForEach(orderedConfigs) { config in
                    let trimmedModel = config.model.trimmingCharacters(in: .whitespacesAndNewlines)
                    let showModelSubtitle = !trimmedModel.isEmpty && trimmedModel != config.displayName
                    let isActive = config.id == activeConfig?.id

                    Button {
                        onSelectConfig(config.id)
                    } label: {
                        Text(config.displayName)
                        if showModelSubtitle {
                            Text(trimmedModel)
                        }
                        if isActive {
                            Image(systemName: "checkmark")
                        }
                    }
                }
            } label: {
                HStack(spacing: 4) {
                    Text(titleText)
                        .font(.headline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                        .truncationMode(.tail)

                    Image(systemName: "chevron.down")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("chat.model_sheet.title"))
            .accessibilityValue(Text(titleText))
        }
    }
}

#Preview("Without Configs") {
    HomeCompactModelMenu(
        titleText: "Zafiro",
        savedConfigs: [],
        activeConfig: nil,
        onSelectConfig: { _ in }
    )
    .padding()
}

#Preview("With Configs") {
    let first = ChatConfigOption(
        id: "1",
        name: "OpenAI",
        provider: "openai",
        model: "gpt-4.1",
        protocolId: "openai_responses",
        thinkingLevel: "default",
        availableModels: []
    )
    let second = ChatConfigOption(
        id: "2",
        name: "Claude",
        provider: "anthropic",
        model: "claude-sonnet-4",
        protocolId: "anthropic_messages",
        thinkingLevel: "default",
        availableModels: []
    )
    HomeCompactModelMenu(
        titleText: "Claude",
        savedConfigs: [first, second],
        activeConfig: second,
        onSelectConfig: { _ in }
    )
    .padding()
}
