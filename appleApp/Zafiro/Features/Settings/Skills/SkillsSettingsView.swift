import SwiftUI
#if os(macOS)
import UniformTypeIdentifiers
#endif

struct SkillsSettingsView: View {
    let store: SkillsSettingsStore
    let onOpenSkill: (String, String) -> Void

    #if os(macOS)
    @State private var isImporterPresented = false
    #endif

    init(
        store: SkillsSettingsStore,
        onOpenSkill: @escaping (String, String) -> Void
    ) {
        self.store = store
        self.onOpenSkill = onOpenSkill
    }

    private var descriptionKey: LocalizedStringKey {
        if store.state.isLoading && !store.state.hasLoaded {
            return "skills.page_description"
        }
        if store.state.hasLoaded && store.state.items.isEmpty {
            return "skills.empty"
        }
        return "skills.page_description"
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
                        Text("skills.loading")
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                }
            } else if !store.state.items.isEmpty {
                Section {
                    ForEach(store.state.items) { skill in
                        ZafiroSettingsSplitToggleRow(
                            verbatimTitle: skill.displayTitle,
                            isOn: Binding(
                                get: { skill.enabled },
                                set: { enabled in
                                    Task { await store.setSkillEnabled(id: skill.id, enabled: enabled) }
                                }
                            ),
                            isToggleDisabled: store.state.isSaving || store.state.isImporting,
                            onTap: { onOpenSkill(skill.id, skill.displayTitle) }
                        ) {
                            Text(verbatim: skill.displaySummary)
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                                .lineLimit(2)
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
        .navigationTitle(Text("settings.skills.title"))
        #if os(macOS)
        .toolbar {
            ToolbarItem(placement: ZafiroToolbarPlacement.trailing) {
                if store.state.isImporting {
                    ProgressView()
                } else {
                    Button {
                        isImporterPresented = true
                    } label: {
                        Label("skills.import.action", systemImage: "plus")
                    }
                    .disabled(store.state.isSaving)
                }
            }
        }
        .fileImporter(
            isPresented: $isImporterPresented,
            allowedContentTypes: [.folder],
            allowsMultipleSelection: false
        ) { result in
            switch result {
            case .success(let urls):
                guard let url = urls.first else { return }
                Task { await store.importSkill(from: url) }
            case .failure(let error):
                store.reportImportPickerFailure(error)
            }
        }
        .alert(
            Text("skills.import.conflict.title"),
            isPresented: Binding(
                get: { store.state.importConflict != nil },
                set: { presented in
                    if !presented {
                        store.dismissImportConflict()
                    }
                }
            ),
            presenting: store.state.importConflict
        ) { _ in
            Button("skills.import.overwrite", role: .destructive) {
                Task { await store.confirmImportConflict() }
            }
            Button("skills.import.cancel", role: .cancel) {
                store.dismissImportConflict()
            }
        } message: { conflict in
            Text("skills.import.conflict.message \(conflict.targetName)")
        }
        #endif
        .task {
            await store.load()
        }
    }
}
