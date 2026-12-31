import SwiftUI

struct SettingsView: View {
    let store: SettingsStore

    init(store: SettingsStore) {
        self.store = store
    }

    var body: some View {
        SettingsHomeSectionsList(
            sections: SettingsHomeSpec.sections()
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
                            ZafiroSettingsNavigationRow(
                                value: destination,
                                titleKey: LocalizedStringKey(row.titleKey),
                                summaryKey: row.summaryKey.map { LocalizedStringKey($0) },
                                trailingText: row.trailingText
                            )
                        } else {
                            ZafiroSettingsValueRow(
                                titleKey: LocalizedStringKey(row.titleKey),
                                summaryKey: row.summaryKey.map { LocalizedStringKey($0) },
                                value: row.trailingText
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
        .zafiroSoftTopScrollEdge()
        .navigationTitle(Text("settings.title"))
    }
}

#Preview("Settings Home") {
    NavigationStack {
        SettingsHomeSectionsList(
            sections: SettingsHomeSpec.sections()
        )
    }
}
