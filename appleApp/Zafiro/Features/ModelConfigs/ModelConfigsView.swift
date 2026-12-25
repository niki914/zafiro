import SwiftUI

struct ModelConfigsView: View {
    let store: ModelSettingsStore
    let onAddConfig: () -> Void
    let onEditConfig: (String) -> Void

    var body: some View {
        List {
            if let errorMessage = store.state.errorMessage {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .foregroundStyle(.orange)
                        Text(errorMessage)
                            .font(.subheadline)
                        Spacer()
                        Button {
                            store.send(.dismissError)
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            Section("model_configs.section.global_prompt") {
                Button {
                    store.send(.openGlobalPromptEditor)
                } label: {
                    HStack(spacing: 12) {
                        Label {
                            VStack(alignment: .leading, spacing: 3) {
                                Text("model_configs.global_prompt.title")
                                    .foregroundStyle(.primary)
                                Text(globalPromptPreview)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                            }
                        } icon: {
                            Image(systemName: "text.quote")
                        }

                        Spacer()

                        Image(systemName: "chevron.right")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }

            if store.state.configs.isEmpty {
                Section("model_configs.section.saved") {
                    ContentUnavailableView {
                        Label("model_configs.empty.title", systemImage: "cpu")
                    } description: {
                        Text("model_configs.empty.body")
                    } actions: {
                        Button("model_configs.action.add") {
                            onAddConfig()
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
                }
            } else {
                Section {
                    ForEach(store.state.configs) { config in
                        configRow(config)
                    }
                } header: {
                    Text("model_configs.section.saved")
                } footer: {
                    Text("model_configs.saved.footer")
                }
            }
        }
        .refreshable {
            store.send(.refresh)
        }
        .navigationTitle(Text("settings.model.title"))
        .toolbar {
            ToolbarItem(placement: trailingToolbarPlacement) {
                Button {
                    onAddConfig()
                } label: {
                    Label("model_configs.action.add", systemImage: "plus")
                }
            }
        }
        .sheet(
            isPresented: Binding(
                get: { store.state.isGlobalPromptSheetPresented },
                set: { presented in
                    if !presented {
                        store.send(.dismissGlobalPromptEditor)
                    }
                }
            )
        ) {
            GlobalPromptEditorSheet(store: store)
        }
        .alert(
            Text("model_configs.delete_confirm.title"),
            isPresented: Binding(
                get: { store.state.pendingDeleteConfigId != nil },
                set: { presented in
                    if !presented {
                        store.send(.cancelDeleteConfig)
                    }
                }
            )
        ) {
            Button("common.delete", role: .destructive) {
                store.send(.confirmDeleteConfig)
            }
            Button("common.cancel", role: .cancel) {
                store.send(.cancelDeleteConfig)
            }
        } message: {
            if let target = store.state.pendingDeleteConfig {
                Text("model_configs.delete_confirm.message \(target.displayName)")
            } else {
                Text("model_configs.delete_confirm.message_generic")
            }
        }
        .task {
            store.send(.onAppear)
        }
    }

    @ViewBuilder
    private func configRow(_ config: ModelConfigSummary) -> some View {
        HStack(spacing: 12) {
            Button {
                store.send(.activateConfig(config.id))
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: config.isActive ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(config.isActive ? Color.accentColor : Color.secondary)

                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Text(config.displayName)
                                .font(.headline)
                                .foregroundStyle(.primary)
                                .lineLimit(1)

                            if config.isActive {
                                Text("model_configs.active_badge")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tint)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color.accentColor.opacity(0.14), in: Capsule())
                            }
                        }

                        if !config.subtitle.isEmpty {
                            Text(config.subtitle)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(2)
                        }
                    }

                    Spacer(minLength: 8)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            Button {
                onEditConfig(config.id)
            } label: {
                Text("common.edit")
                    .font(.subheadline.weight(.medium))
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
        }
        .padding(.vertical, 2)
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if !config.isActive {
                Button(role: .destructive) {
                    store.send(.requestDeleteConfig(config.id))
                } label: {
                    Label("common.delete", systemImage: "trash")
                }
            }
        }
    }

    private var globalPromptPreview: String {
        let trimmed = store.state.globalPrompt.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            return String(localized: "model_configs.global_prompt.empty_preview")
        }
        return trimmed
    }

    private var trailingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarTrailing
        #else
        .primaryAction
        #endif
    }
}

private struct GlobalPromptEditorSheet: View {
    let store: ModelSettingsStore

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextEditor(
                        text: Binding(
                            get: { store.state.globalPromptDraft },
                            set: { store.send(.updateGlobalPromptDraft($0)) }
                        )
                    )
                    .frame(minHeight: 180)
                } footer: {
                    Text("model_configs.global_prompt.footer")
                }
            }
            .navigationTitle(Text("model_configs.global_prompt.title"))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("common.cancel") {
                        store.send(.dismissGlobalPromptEditor)
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if store.state.isSavingGlobalPrompt {
                        ProgressView()
                    } else {
                        Button("common.save") {
                            store.send(.saveGlobalPrompt)
                        }
                    }
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 460, minHeight: 320)
        #endif
    }
}
