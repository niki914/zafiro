import SwiftUI

struct ProviderPickerView: View {
    let onSelectProvider: (String?) -> Void

    private let presets: [ProviderPresetItem] = ProviderPresetItem.allPresets()

    var body: some View {
        List {
            Section("provider_picker.section.presets") {
                ForEach(presets) { preset in
                    Button {
                        onSelectProvider(preset.id)
                    } label: {
                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 4) {
                                HStack(spacing: 8) {
                                    Text(preset.brandName)
                                        .font(.headline)
                                        .foregroundStyle(.primary)

                                    Text(preset.defaultProtocol.displayName)
                                        .font(.caption2.weight(.medium))
                                        .foregroundStyle(.secondary)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(.quaternary, in: Capsule())
                                }

                                Text(preset.officialEndpoint)
                                    .font(.caption.monospaced())
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                                    .truncationMode(.middle)
                            }

                            Spacer()

                            Image(systemName: "chevron.right")
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }

            Section("provider_picker.section.custom") {
                Button {
                    onSelectProvider(nil)
                } label: {
                    HStack(spacing: 12) {
                        Label {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("provider_picker.custom.title")
                                    .font(.headline)
                                    .foregroundStyle(.primary)
                                Text("provider_picker.custom.subtitle")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        } icon: {
                            Image(systemName: "slider.horizontal.3")
                        }

                        Spacer()

                        Image(systemName: "chevron.right")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
        }
        .navigationTitle(Text("provider_picker.title"))
    }
}
