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
            SettingsPageDescriptionSection(pageDescriptionKey)

            if let inlineError = store.state.inlineError {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(.red)
                        Text(inlineError)
                            .font(.subheadline)
                            .foregroundStyle(.red)
                        Spacer()
                        Button {
                            store.dismissError()
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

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
                    ContentUnavailableView {
                        Label("masking_rules.empty.title", systemImage: "eye.slash")
                    } description: {
                        Text("masking_rules.empty.action_hint")
                    } actions: {
                        Button("masking_rules.action.add") {
                            onCreateRule()
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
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
        .modifier(MaskingSoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.masking_rules.title"))
        .refreshable {
            await store.load()
        }
        .toolbar {
            ToolbarItem(placement: trailingToolbarPlacement) {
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

    private var pageDescriptionKey: LocalizedStringKey {
        if store.state.isLoading || !store.state.items.isEmpty {
            return "masking_rules.page_description"
        }
        return "masking_rules.empty.action_hint"
    }

    @ViewBuilder
    private func ruleRow(_ rule: MaskingRuleItem) -> some View {
        HStack(alignment: .center, spacing: 12) {
            Button {
                onEditRule(rule.id)
            } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(rule.name)
                        .font(.body)
                        .foregroundStyle(.primary)
                        .lineLimit(1)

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
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Toggle(
                rule.name,
                isOn: Binding(
                    get: { rule.enabled },
                    set: { enabled in
                        Task { await store.setRuleEnabled(id: rule.id, enabled: enabled) }
                    }
                )
            )
            .labelsHidden()
            .disabled(store.state.isSaving)
        }
        .padding(.vertical, 2)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            Button(role: .destructive) {
                store.requestDelete(ruleId: rule.id)
            } label: {
                Label("common.delete", systemImage: "trash")
            }
        }
    }

    private var trailingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarTrailing
        #else
        .primaryAction
        #endif
    }
}

private struct MaskingSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
