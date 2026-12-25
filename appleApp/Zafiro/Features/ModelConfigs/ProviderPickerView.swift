import SwiftUI

struct ProviderPickerView: View {
    private static let byokURL = URL(string: "https://www.ibm.com/think/topics/byok")!

    private let presets: [ProviderPresetItem] = ProviderPresetItem.allPresets()

    var body: some View {
        List {
            SettingsPageDescriptionSection("provider_picker.description") {
                Link(destination: Self.byokURL) {
                    Text("provider_picker.byok_hint")
                        .font(.subheadline.weight(.medium))
                        .underline()
                }
                .buttonStyle(.borderless)
            }

            Section {
                ForEach(presets) { preset in
                    NavigationLink(value: RootRoute.modelConfigDetail(.create(presetId: preset.id))) {
                        HStack(spacing: 14) {
                            ProviderBrandBadgeView(preset: preset)

                            VStack(alignment: .leading, spacing: 2) {
                                Text(preset.brandName)
                                    .font(.body)
                                    .foregroundStyle(.primary)

                                if let summaryKey = preset.summaryLocalizationKey {
                                    Text(LocalizedStringKey(summaryKey))
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                        .padding(.vertical, 4)
                    }
                }
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        #else
        .listStyle(.inset)
        #endif
        .navigationTitle(Text("provider_picker.title"))
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
        .modelConfigSoftTopScrollEdge()
    }
}

private struct ProviderBrandBadgeView: View {
    @Environment(\.colorScheme) private var colorScheme

    let preset: ProviderPresetItem

    var body: some View {
        let colors = preset.badgeColors(for: colorScheme)

        ZStack {
            Circle()
                .fill(colors.background)
                .frame(width: 48, height: 48)

            if preset.tintIcon, let foreground = colors.foreground {
                Image(preset.iconAssetName)
                    .renderingMode(.template)
                    .resizable()
                    .scaledToFit()
                    .frame(width: 24, height: 24)
                    .foregroundStyle(foreground)
            } else {
                Image(preset.iconAssetName)
                    .renderingMode(.original)
                    .resizable()
                    .scaledToFit()
                    .frame(width: 24, height: 24)
            }
        }
    }
}
