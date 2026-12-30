import SwiftUI

struct ExecutionRulesSettingsView: View {
    let store: ExecutionRulesSettingsStore
    let onCreateRule: () -> Void
    let onEditRule: (String) -> Void

    init(
        store: ExecutionRulesSettingsStore,
        onCreateRule: @escaping () -> Void,
        onEditRule: @escaping (String) -> Void
    ) {
        self.store = store
        self.onCreateRule = onCreateRule
        self.onEditRule = onEditRule
    }

    private var descriptionKey: LocalizedStringKey {
        if store.state.hasLoaded && store.state.items.isEmpty {
            return "execution_rules.empty_description"
        }
        return "execution_rules.page_description"
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection(descriptionKey)

            ZafiroSettingsInlineErrorSection(
                message: store.state.inlineError,
                onDismiss: { store.dismissError() }
            )

            if store.state.isLoading && !store.state.hasLoaded {
                Section {
                    HStack(spacing: 12) {
                        ProgressView()
                        Text("execution_rules.loading")
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                }
            } else if !store.state.items.isEmpty {
                Section {
                    ForEach(store.state.items) { rule in
                        ZafiroSettingsActionRow(
                            verbatimTitle: rule.name,
                            trailing: .chevron,
                            isDisabled: store.state.isSaving
                        ) {
                            onEditRule(rule.id)
                        }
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
        .zafiroSoftTopScrollEdge()
        .navigationTitle(Text("settings.execution_rules.title"))
        .toolbar {
            ToolbarItem(placement: ZafiroToolbarPlacement.trailing) {
                Button {
                    onCreateRule()
                } label: {
                    Label("execution_rules.action.add", systemImage: "plus")
                }
                .disabled(store.state.isSaving)
            }
        }
        .task {
            await store.load()
        }
    }
}
