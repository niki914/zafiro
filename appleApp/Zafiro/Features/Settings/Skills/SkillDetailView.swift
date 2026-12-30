import SwiftUI

struct SkillDetailView: View {
    let skillId: String
    let skillTitle: String
    let store: SkillsSettingsStore
    let onComplete: () -> Void

    @State private var content: String = ""
    @State private var initialContent: String = ""
    @State private var resolvedTitle: String
    @State private var isLoadingDetail: Bool = false
    @State private var hasLoadedDetail: Bool = false
    @State private var isMissingRecord: Bool = false
    @State private var isDeleteAlertPresented: Bool = false
    @FocusState private var isEditorFocused: Bool

    init(
        skillId: String,
        skillTitle: String,
        store: SkillsSettingsStore,
        onComplete: @escaping () -> Void
    ) {
        self.skillId = skillId
        self.skillTitle = skillTitle
        self.store = store
        self.onComplete = onComplete
        _resolvedTitle = State(initialValue: skillTitle.isEmpty ? skillId : skillTitle)
    }

    private var hasUnsavedChanges: Bool {
        hasLoadedDetail && content != initialContent
    }

    var body: some View {
        ZafiroFullScreenEditorLayout(
            descriptionKey: "skills.editor.description",
            errorMessage: store.state.inlineError,
            onDismissError: { store.dismissError() },
            onBackgroundTap: { isEditorFocused = false }
        ) {
            if isLoadingDetail && !hasLoadedDetail {
                VStack {
                    ZafiroFullScreenEditorCard {
                        HStack(spacing: 12) {
                            ProgressView()
                            Text("skills.loading")
                                .foregroundStyle(.secondary)
                            Spacer()
                        }
                        .padding(16)
                    }
                    Spacer(minLength: 0)
                }
            } else if isMissingRecord {
                VStack {
                    ZafiroFullScreenEditorCard {
                        ZafiroSettingsEmptyStateRow(
                            titleKey: "skills.empty",
                            actionTitleKey: "common.back",
                            actionSystemImage: "chevron.backward",
                            onAction: {
                                store.dismissError()
                                onComplete()
                            }
                        )
                        .padding(8)
                    }
                    Spacer(minLength: 0)
                }
            } else {
                ZafiroFullScreenTextEditor(
                    text: $content,
                    placeholderKey: "skills.editor.placeholder",
                    isMonospaced: true,
                    disablesAutocorrection: true,
                    isDisabled: !hasLoadedDetail || store.state.isSaving,
                    isFocused: $isEditorFocused
                )
            }
        }
        .navigationTitle(Text(verbatim: resolvedTitle))
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .zafiroEditableDetailChrome(
            hasUnsavedChanges: hasUnsavedChanges,
            isSaving: store.state.isSaving,
            isSaveDisabled: !hasLoadedDetail,
            discardTitleKey: "skills.discard.title",
            discardMessageKey: "skills.discard.message",
            discardConfirmKey: "skills.discard.confirm",
            discardCancelKey: "skills.discard.keep_editing",
            deleteAction: ZafiroSettingsDeleteAction(
                titleKey: "skills.delete.action",
                isEnabled: hasLoadedDetail && !store.state.isSaving,
                onRequestDelete: { isDeleteAlertPresented = true }
            ),
            onBeforeToolbarAction: { isEditorFocused = false },
            onSave: { Task { await handleSave() } },
            onDiscard: {
                store.dismissError()
                onComplete()
            }
        )
        .alert(
            Text("skills.delete.title"),
            isPresented: $isDeleteAlertPresented
        ) {
            Button("common.delete", role: .destructive) {
                Task { await handleDelete() }
            }
            Button("common.cancel", role: .cancel) {}
        } message: {
            Text("skills.delete.message \(resolvedTitle)")
        }
        .task(id: skillId) {
            await loadDetail()
        }
    }

    private func loadDetail() async {
        guard !hasLoadedDetail else { return }
        isLoadingDetail = true
        isMissingRecord = false
        let detail = await store.loadSkill(id: skillId)
        isLoadingDetail = false
        if let detail {
            resolvedTitle = detail.displayTitle
            content = detail.content
            initialContent = detail.content
            hasLoadedDetail = true
        } else if store.state.inlineError == nil {
            isMissingRecord = true
        }
    }

    private func handleSave() async {
        guard hasLoadedDetail else { return }
        if let saved = await store.saveSkillContent(id: skillId, content: content) {
            resolvedTitle = saved.displayTitle
            content = saved.content
            initialContent = saved.content
        }
    }

    private func handleDelete() async {
        if await store.deleteSkill(id: skillId) {
            onComplete()
        }
    }
}
