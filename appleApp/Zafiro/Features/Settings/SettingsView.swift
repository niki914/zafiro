import SwiftUI

struct SettingsView: View {
    let store: SettingsStore

    init(store: SettingsStore) {
        self.store = store
    }

    var body: some View {
        SettingsHomeSectionsList(
            sections: SettingsHomeSpec.sections(
                activeModelName: store.state.activeModel?.displayName
            )
        )
        .task {
            store.send(.onAppear)
        }
    }
}

private struct SettingsHomeSectionsList: View {
    let sections: [SettingsSectionSpec]

    var body: some View {
        List {
            ForEach(sections) { section in
                Section {
                    ForEach(section.rows) { row in
                        if row.isEnabled, let destination = row.destination {
                            NavigationLink(value: destination) {
                                SettingsRowLabel(
                                    titleKey: row.titleKey,
                                    summaryKey: row.summaryKey,
                                    trailingText: row.trailingText
                                )
                            }
                        } else {
                            SettingsRowLabel(
                                titleKey: row.titleKey,
                                summaryKey: row.summaryKey,
                                trailingText: row.trailingText
                            )
                            .disabled(true)
                            .opacity(0.45)
                        }
                    }
                } header: {
                    Text(LocalizedStringKey(section.titleKey))
                }
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .modifier(SettingsSoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.title"))
    }
}

private struct SettingsSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}

#Preview("Settings Home") {
    NavigationStack {
        SettingsHomeSectionsList(
            sections: SettingsHomeSpec.sections(activeModelName: "DeepSeek")
        )
    }
}
