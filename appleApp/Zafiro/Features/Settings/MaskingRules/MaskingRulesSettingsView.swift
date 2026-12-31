import SwiftUI

struct MaskingRulesSettingsView: View {
    let store: MaskingRulesSettingsStore
    let onCreateRule: () -> Void
    let onEditRule: (String) -> Void

    init(
        store: MaskingRulesSettingsStore,
        onCreateRule: @escaping () -> Void,
        onEditRule: @escaping (String) -> Void
    ) {
        self.store = store
        self.onCreateRule = onCreateRule
        self.onEditRule = onEditRule
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection("masking_rules.page_description")

            ZafiroSettingsInlineErrorSection(
                message: store.state.inlineError,
                onDismiss: { store.dismissError() }
            )

            if store.state.isLoading && !store.state.hasLoaded {
                Section {
                    HStack(spacing: 12) {
                        ProgressView()
                        Text("masking_rules.loading")
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                }
            } else if store.state.items.isEmpty {
                Section {
                    ZafiroSettingsEmptyStateRow(
                        titleKey: "masking_rules.empty.title",
                        messageKey: "masking_rules.empty.action_hint",
                        actionTitleKey: "masking_rules.action.add",
                        onAction: onCreateRule
                    )
                }
            } else {
                Section {
                    ForEach(store.state.items) { rule in
                        ruleRow(rule)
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
        .navigationTitle(Text("settings.masking_rules.title"))
        .toolbar {
            ToolbarItem(placement: ZafiroToolbarPlacement.trailing) {
                Button {
                    onCreateRule()
                } label: {
                    Label("masking_rules.action.add", systemImage: "plus")
                }
            }
        }
        .alert(
            Text("masking_rules.delete_dialog.title"),
            isPresented: Binding(
                get: { store.state.pendingDeleteRule != nil },
                set: { presented in
                    if !presented {
                        store.cancelDelete()
                    }
                }
            ),
            presenting: store.state.pendingDeleteRule
        ) { rule in
            Button("common.delete", role: .destructive) {
                let ruleId = rule.id
                store.cancelDelete()
                Task { _ = await store.deleteRule(id: ruleId) }
            }
            Button("common.cancel", role: .cancel) {
                store.cancelDelete()
            }
        } message: { rule in
            Text("masking_rules.delete_dialog.message \(rule.name)")
        }
        .task {
            await store.load()
        }
    }

    @ViewBuilder
    private func ruleRow(_ rule: MaskingRuleItem) -> some View {
        ZafiroSettingsSplitToggleRow(
            verbatimTitle: rule.name,
            isOn: Binding(
                get: { rule.enabled },
                set: { enabled in
                    Task { await store.setRuleEnabled(id: rule.id, enabled: enabled) }
                }
            ),
            isToggleDisabled: store.state.isSaving,
            onTap: { onEditRule(rule.id) }
        ) {
            HStack(spacing: 8) {
                Text(rule.kind)
                    .font(.caption.monospaced().weight(.medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 6)
                    .padding(.vertical, 2)
                    .background(.quaternary.opacity(0.6), in: RoundedRectangle(cornerRadius: 5, style: .continuous))
                    .lineLimit(1)

                Text("masking_rules.pattern_count \(rule.patterns.count)")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                store.requestDelete(ruleId: rule.id)
            } label: {
                Label("common.delete", systemImage: "trash")
            }
        }
    }
}
