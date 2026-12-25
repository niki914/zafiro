import SwiftUI

struct ModelSwitchSheet: View {
    let savedConfigs: [ChatConfigOption]
    let activeConfig: ChatConfigOption?
    let onSelectConfig: (String) -> Void
    let onSelectModel: (String, String) -> Void
    let onUpdateThinkingLevel: (String, String) -> Void
    let onManageConfigs: () -> Void
    let onClose: () -> Void

    @State private var searchQuery = ""

    private var filteredModels: [AvailableModelEntry] {
        guard let activeConfig else { return [] }
        let all = activeConfig.selectableModels
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !query.isEmpty else { return all }
        return all.filter { $0.id.lowercased().contains(query) }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                headerControls
                    .padding(.top, 8)
                    .padding(.bottom, 10)

                Divider()

                modelListContent
            }
            .navigationTitle(Text("chat.model_sheet.title"))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("chat.model_sheet.manage") {
                        onManageConfigs()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("common.close") {
                        onClose()
                    }
                }
            }
        }
        .onChange(of: activeConfig?.id) { _, _ in
            searchQuery = ""
        }
        #if os(macOS)
        .frame(minWidth: 440, minHeight: 480)
        #endif
    }

    private var headerControls: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 8) {
                Text("chat.model_sheet.section_config")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 16)

                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(savedConfigs) { config in
                            let selected = config.id == activeConfig?.id
                            Button {
                                onSelectConfig(config.id)
                            } label: {
                                Text(config.displayName)
                                    .font(.subheadline.weight(selected ? .semibold : .regular))
                                    .lineLimit(1)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 7)
                                    .background(
                                        selected
                                            ? Color.accentColor.opacity(0.18)
                                            : Color.secondary.opacity(0.12),
                                        in: Capsule()
                                    )
                                    .foregroundStyle(selected ? Color.accentColor : Color.primary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }

            VStack(alignment: .leading, spacing: 8) {
                Text("chat.model_sheet.section_thinking")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 16)

                let currentWire = ThinkingLevelOption.normalizedWireValue(activeConfig?.thinkingLevel ?? "")
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(ThinkingLevelOption.allOptions) { option in
                            let selected = option.wireValue == currentWire
                            Button {
                                if let activeConfig {
                                    onUpdateThinkingLevel(activeConfig.id, option.wireValue)
                                }
                            } label: {
                                Text(LocalizedStringKey(option.localizationKey))
                                    .font(.subheadline.weight(selected ? .semibold : .regular))
                                    .lineLimit(1)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 7)
                                    .background(
                                        selected
                                            ? Color.accentColor.opacity(0.18)
                                            : Color.secondary.opacity(0.12),
                                        in: Capsule()
                                    )
                                    .foregroundStyle(selected ? Color.accentColor : Color.primary)
                            }
                            .buttonStyle(.plain)
                            .disabled(activeConfig == nil)
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }

            VStack(alignment: .leading, spacing: 8) {
                Text("chat.model_sheet.section_model")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 16)

                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    TextField(
                        text: $searchQuery,
                        prompt: Text("chat.model_sheet.search_placeholder")
                    ) {
                        EmptyView()
                    }
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .autocorrectionDisabled()

                    if !searchQuery.isEmpty {
                        Button {
                            searchQuery = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(Color.secondary.opacity(0.12), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                .padding(.horizontal, 16)
            }
        }
    }

    @ViewBuilder
    private var modelListContent: some View {
        if filteredModels.isEmpty {
            ContentUnavailableView {
                Label("chat.model_sheet.empty_models", systemImage: "cpu")
            } description: {
                Text("chat.model_sheet.empty_models_hint")
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            List(filteredModels) { item in
                let isSelected = item.id == activeConfig?.model
                Button {
                    if let activeConfig {
                        onSelectModel(activeConfig.id, item.id)
                    }
                } label: {
                    HStack(spacing: 12) {
                        Text(item.id)
                            .font(.body)
                            .foregroundStyle(.primary)
                            .lineLimit(2)

                        Spacer(minLength: 8)

                        if isSelected {
                            Image(systemName: "checkmark")
                                .font(.body.weight(.semibold))
                                .foregroundStyle(.tint)
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
            .listStyle(.plain)
        }
    }
}
