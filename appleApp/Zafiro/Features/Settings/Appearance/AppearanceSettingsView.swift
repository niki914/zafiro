import Foundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

struct AppearanceSettingsView: View {
    @Environment(\.openURL) private var openURL

    let store: AppPreferencesStore

    init(store: AppPreferencesStore) {
        self.store = store
    }

    var body: some View {
        List {
            Section {
                #if os(iOS)
                ZafiroSettingsActionRow(
                    titleKey: "settings.appearance.language.title",
                    leadingIcon: .system("globe"),
                    trailing: .value(currentLocaleDisplayName)
                ) {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        openURL(url)
                    }
                }
                #else
                ZafiroSettingsValueRow(
                    titleKey: "settings.appearance.language.title",
                    leadingIcon: .system("globe"),
                    value: currentLocaleDisplayName
                )
                #endif

                ZafiroSettingsNavigationRow(
                    value: RootRoute.markdownScale,
                    titleKey: "settings.appearance.markdown_scale.title",
                    leadingIcon: .system("textformat.size"),
                    trailingText: "\(store.markdownScalePercent)%"
                )

                ZafiroMenuPickerRow(
                    titleKey: "settings.appearance.model_chooser.title",
                    leadingSystemImage: "slider.horizontal.3",
                    selection: store.modelChooserStyle,
                    options: ModelChooserStyleOption.allCases.map {
                        ZafiroMenuPickerOption(
                            value: $0,
                            localizationKey: $0.localizationKey
                        )
                    },
                    onSelect: { store.setModelChooserStyle($0) }
                )
            }

            Section {
                ZafiroMenuPickerRow(
                    titleKey: "settings.appearance.theme_mode.title",
                    leadingSystemImage: themeModeIcon,
                    selection: store.themeMode,
                    options: AppThemeMode.allCases.map {
                        ZafiroMenuPickerOption(
                            value: $0,
                            localizationKey: $0.localizationKey
                        )
                    },
                    onSelect: { store.setThemeMode($0) }
                )
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .zafiroSoftTopScrollEdge()
        .navigationTitle(Text("settings.appearance.title"))
        .task {
            if !store.isLoaded {
                await store.load()
            }
        }
    }

    private var themeModeIcon: String {
        switch store.themeMode {
        case .system: "iphone"
        case .light: "sun.max"
        case .dark: "moon"
        }
    }

    private var currentLocaleDisplayName: String {
        let identifier = Locale.preferredLanguages.first ?? Locale.current.identifier
        let localized = Locale(identifier: identifier).localizedString(forIdentifier: identifier)
            ?? Locale.current.localizedString(forIdentifier: identifier)
        if let localized, !localized.isEmpty {
            return localized
        }
        return String(localized: "settings.appearance.language.system")
    }
}
