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
                Toggle(
                    "settings.general.load_last_conversation.title",
                    isOn: Binding(
                        get: { store.loadLastConversationOnStartup },
                        set: { store.setLoadLastConversationOnStartup($0) }
                    )
                )

                Toggle(
                    "settings.general.always_show_message_actions.title",
                    isOn: Binding(
                        get: { store.alwaysShowMessageActions },
                        set: { store.setAlwaysShowMessageActions($0) }
                    )
                )

                Toggle(
                    isOn: Binding(
                        get: { store.alwaysShowDetailedToolOutput },
                        set: { store.setAlwaysShowDetailedToolOutput($0) }
                    )
                ) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("settings.general.always_show_detailed_tool_output.title")
                        Text("settings.general.always_show_detailed_tool_output.summary")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .modifier(GeneralSoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.general.title"))
        .task {
            if !store.isLoaded {
                await store.load()
            }
        }
    }
}

private struct GeneralSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
