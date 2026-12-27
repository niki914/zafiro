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
                Picker(
                    "settings.appearance.theme_mode.title",
                    selection: Binding(
                        get: { store.themeMode },
                        set: { store.setThemeMode($0) }
                    )
                ) {
                    ForEach(AppThemeMode.allCases) { mode in
                        Text(LocalizedStringKey(mode.localizationKey)).tag(mode)
                    }
                }
            }

            Section {
                Picker(
                    "settings.appearance.model_chooser.title",
                    selection: Binding(
                        get: { store.modelChooserStyle },
                        set: { store.setModelChooserStyle($0) }
                    )
                ) {
                    ForEach(ModelChooserStyleOption.allCases) { style in
                        Text(LocalizedStringKey(style.localizationKey)).tag(style)
                    }
                }
            } footer: {
                Text("settings.appearance.model_chooser.footer")
            }

            Section {
                NavigationLink(value: RootRoute.markdownScale) {
                    SettingsRowLabel(
                        titleKey: "settings.appearance.markdown_scale.title",
                        trailingText: "\(store.markdownScalePercent)%"
                    )
                }
            }

            Section {
                #if os(iOS)
                Button {
                    if let url = URL(string: UIApplication.openSettingsURLString) {
                        openURL(url)
                    }
                } label: {
                    SettingsRowLabel(
                        titleKey: "settings.appearance.language.title",
                        trailingText: currentLocaleDisplayName
                    )
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                #else
                LabeledContent(
                    "settings.appearance.language.title",
                    value: currentLocaleDisplayName
                )
                #endif
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .modifier(AppearanceSoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.appearance.title"))
        .task {
            if !store.isLoaded {
                await store.load()
            }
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

private struct AppearanceSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
