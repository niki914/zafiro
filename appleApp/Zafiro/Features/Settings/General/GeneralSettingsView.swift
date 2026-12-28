import SwiftUI

struct GeneralSettingsView: View {
    let store: AppPreferencesStore

    init(store: AppPreferencesStore) {
        self.store = store
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection("settings.general.summary")

            Section("settings.general.section.conversation") {
                ZafiroSettingsToggleRow(
                    titleKey: "settings.general.load_last_conversation.title",
                    isOn: Binding(
                        get: { store.loadLastConversationOnStartup },
                        set: { store.setLoadLastConversationOnStartup($0) }
                    )
                )

                ZafiroSettingsToggleRow(
                    titleKey: "settings.general.always_show_message_actions.title",
                    isOn: Binding(
                        get: { store.alwaysShowMessageActions },
                        set: { store.setAlwaysShowMessageActions($0) }
                    )
                )

                ZafiroSettingsToggleRow(
                    titleKey: "settings.general.always_show_detailed_tool_output.title",
                    summaryKey: "settings.general.always_show_detailed_tool_output.summary",
                    isOn: Binding(
                        get: { store.alwaysShowDetailedToolOutput },
                        set: { store.setAlwaysShowDetailedToolOutput($0) }
                    )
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
        .navigationTitle(Text("settings.general.title"))
        .task {
            if !store.isLoaded {
                await store.load()
            }
        }
    }
}
