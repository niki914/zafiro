import SwiftUI

private enum McpEditableField: Hashable {
    case name
    case url
    case headers
}

private struct McpServerFormSnapshot: Equatable {
    let name: String
    let enabled: Bool
    let url: String
    let headers: [String: String]?
    let headersInputFallback: String
}

struct McpServerDetailView: View {
    let mode: McpServerDetailMode
    let store: McpSettingsStore
    let onComplete: () -> Void

    @State private var nameInput: String = ""
    @State private var enabled: Bool = true
    @State private var urlInput: String = ""
    @State private var headersInput: String = ""
    @State private var initialSnapshot: McpServerFormSnapshot? = nil

    @State private var nameErrorKey: String? = nil
    @State private var urlErrorKey: String? = nil
    @State private var headersErrorKey: String? = nil

    @State private var isDeleteAlertPresented: Bool = false
    @State private var hasInitializedForm: Bool = false
    @State private var isMissingRecord: Bool = false
    @State private var expandedField: McpEditableField? = nil
    @State private var focusTask: Task<Void, Never>? = nil
    @State private var pendingScrollField: McpEditableField? = nil
    @State private var scrollRequestId: Int = 0

    @FocusState private var focusedField: McpEditableField?

    init(
        mode: McpServerDetailMode,
        store: McpSettingsStore,
        onComplete: @escaping () -> Void
    ) {
        self.mode = mode
        self.store = store
        self.onComplete = onComplete
    }

    private var isCreating: Bool {
        if case .create = mode { return true }
        return false
    }

    private var editingServerName: String? {
        if case .edit(let name) = mode { return name }
        return nil
    }

    private var currentSnapshot: McpServerFormSnapshot {
        let headersResult = McpHeadersCodec.parse(headersInput)
        let parsedHeaders: [String: String]?
        let fallback: String
        switch headersResult {
        case .success(let dict):
            parsedHeaders = dict
            fallback = ""
        case .failure:
            parsedHeaders = nil
            fallback = headersInput
        }
        return McpServerFormSnapshot(
            name: nameInput.trimmingCharacters(in: .whitespacesAndNewlines),
            enabled: enabled,
            url: urlInput.trimmingCharacters(in: .whitespacesAndNewlines),
            headers: parsedHeaders,
            headersInputFallback: fallback
        )
    }

    private var hasUnsavedChanges: Bool {
        guard let initialSnapshot else { return false }
        return currentSnapshot != initialSnapshot
    }

    var body: some View {
        ScrollViewReader { scrollProxy in
            Form {
                SettingsPageDescriptionSection("mcp.page_description")

                ZafiroSettingsInlineErrorSection(message: store.state.inlineError)

                if !isCreating && !hasInitializedForm {
                    uninitializedSection
                } else {
                    identitySection
                    connectionSection
                }
            }
            .formStyle(.grouped)
            .scrollDismissesKeyboard(.interactively)
            .zafiroDismissExpandedFieldOnOutsideTap(
                isActive: expandedField != nil || focusedField != nil
            ) {
                collapseExpandedField()
            }
            .onChange(of: focusedField) { oldValue, newValue in
                if let oldValue, newValue == nil, expandedField == oldValue, focusTask == nil {
                    collapseExpandedField()
                }
            }
            .onChange(of: scrollRequestId) { _, _ in
                guard let field = pendingScrollField else { return }
                withAnimation(.snappy(duration: 0.25)) {
                    expandedField = field
                    scrollProxy.scrollTo(field, anchor: .center)
                }
                scheduleFocus(for: field)
            }
        }
        .zafiroSoftTopScrollEdge()
        .navigationTitle(navigationTitle)
        #if os(iOS)
        .navigationBarTitleDisplayMode(.large)
        #endif
        .zafiroEditableDetailChrome(
            hasUnsavedChanges: hasUnsavedChanges,
            isSaving: store.state.isSaving,
            isSaveDisabled: !hasInitializedForm,
            discardTitleKey: "mcp.discard.title",
            discardMessageKey: "mcp.discard.message",
            discardConfirmKey: "mcp.discard.confirm",
            discardCancelKey: "mcp.discard.keep_editing",
            deleteAction: isCreating
                ? nil
                : ZafiroSettingsDeleteAction(
                    titleKey: "mcp.delete.action",
                    isEnabled: hasInitializedForm && !store.state.isSaving,
                    onRequestDelete: { isDeleteAlertPresented = true }
                ),
            onBeforeToolbarAction: { collapseExpandedField() },
            onSave: { Task { await handleSave() } },
            onDiscard: {
                store.dismissError()
                onComplete()
            }
        )
        .alert(
            Text("mcp.delete.title"),
            isPresented: $isDeleteAlertPresented
        ) {
            Button("common.delete", role: .destructive) {
                Task { await handleDelete() }
            }
            Button("common.cancel", role: .cancel) {}
        } message: {
            Text("mcp.delete.message \(editingServerName ?? nameInput)")
        }
        .task {
            await initializeFormIfNeeded()
        }
        .onDisappear {
            focusTask?.cancel()
            focusTask = nil
        }
    }

    @ViewBuilder
    private var uninitializedSection: some View {
        if store.state.isLoading {
            Section {
                HStack(spacing: 12) {
                    ProgressView()
                    Text("mcp.loading")
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 4)
            }
        } else if isMissingRecord {
            Section {
                ZafiroSettingsEmptyStateRow(
                    titleKey: "mcp.page_empty_description",
                    actionTitleKey: "common.back",
                    actionSystemImage: "chevron.backward",
                    onAction: {
                        store.dismissError()
                        onComplete()
                    }
                )
            }
        } else {
            Section {
                Button("common.retry") {
                    Task { await initializeFormIfNeeded() }
                }
            }
        }
    }

    private var identitySection: some View {
        Section {
            ZafiroSettingsExpandableFieldRow(
                titleKey: "mcp.field.name",
                errorMessage: localizedError(nameErrorKey),
                isExpanded: expandedField == .name,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.name) }
            ) {
                TextField("mcp.field.name_hint", text: $nameInput)
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .textInputAutocapitalization(.never)
                    #endif
                    .focused($focusedField, equals: .name)
                    .disabled(store.state.isSaving)
                    .zafiroExpandedEditorFieldStyle()
                    .onChange(of: nameInput) { oldValue, newValue in
                        if oldValue.trimmingCharacters(in: .whitespacesAndNewlines)
                            != newValue.trimmingCharacters(in: .whitespacesAndNewlines) {
                            nameErrorKey = nil
                            store.dismissError()
                        }
                    }
            }
            .id(McpEditableField.name)

            ZafiroSettingsToggleRow(
                titleKey: "mcp.field.enabled",
                isOn: Binding(
                    get: { enabled },
                    set: { value in
                        collapseExpandedField()
                        enabled = value
                        store.dismissError()
                    }
                ),
                isDisabled: store.state.isSaving
            )
        }
    }

    private var connectionSection: some View {
        Section {
            ZafiroSettingsExpandableFieldRow(
                titleKey: "mcp.field.url",
                errorMessage: localizedError(urlErrorKey),
                isExpanded: expandedField == .url,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.url) }
            ) {
                TextField("mcp.field.url_hint", text: $urlInput)
                    .font(.body.monospaced())
                    .autocorrectionDisabled()
                    #if os(iOS)
                    .keyboardType(.URL)
                    .textInputAutocapitalization(.never)
                    #endif
                    .focused($focusedField, equals: .url)
                    .disabled(store.state.isSaving)
                    .zafiroExpandedEditorFieldStyle()
                    .onChange(of: urlInput) { oldValue, newValue in
                        if oldValue.trimmingCharacters(in: .whitespacesAndNewlines)
                            != newValue.trimmingCharacters(in: .whitespacesAndNewlines) {
                            urlErrorKey = nil
                            store.dismissError()
                        }
                    }
            }
            .id(McpEditableField.url)

            ZafiroSettingsExpandableFieldRow(
                titleKey: "mcp.field.headers",
                errorMessage: localizedError(headersErrorKey),
                isExpanded: expandedField == .headers,
                isEnabled: !store.state.isSaving,
                onToggle: { toggleField(.headers) }
            ) {
                TextField(
                    "mcp.field.headers_hint",
                    text: $headersInput,
                    axis: .vertical
                )
                .lineLimit(4...10)
                .font(.body.monospaced())
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                #endif
                .focused($focusedField, equals: .headers)
                .disabled(store.state.isSaving)
                .zafiroExpandedEditorFieldStyle()
                .onChange(of: headersInput) { _, _ in
                    headersErrorKey = nil
                    store.dismissError()
                }
            }
            .id(McpEditableField.headers)
        }
    }

    private var navigationTitle: Text {
        if isCreating {
            return Text("mcp.editor.title_create")
        }
        let trimmed = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let fallback = editingServerName ?? ""
        return Text(verbatim: trimmed.isEmpty ? fallback : trimmed)
    }

    private func toggleField(_ field: McpEditableField) {
        if expandedField == field {
            collapseExpandedField()
        } else {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = field
            }
            scheduleFocus(for: field)
        }
    }

    private func scheduleFocus(for field: McpEditableField) {
        focusTask?.cancel()
        focusTask = Task { @MainActor in
            defer {
                if !Task.isCancelled {
                    focusTask = nil
                }
            }
            await Task.yield()
            try? await Task.sleep(for: .milliseconds(50))
            guard !Task.isCancelled, expandedField == field else { return }
            focusedField = field
        }
    }

    private func collapseExpandedField() {
        focusTask?.cancel()
        focusTask = nil
        focusedField = nil
        if expandedField != nil {
            withAnimation(.snappy(duration: 0.25)) {
                expandedField = nil
            }
        }
    }

    private func localizedError(_ errorKey: String?) -> String? {
        errorKey.map { String(localized: String.LocalizationValue($0)) }
    }

    private func isValidHttpUrl(_ value: String) -> Bool {
        guard let components = URLComponents(string: value),
              let scheme = components.scheme?.lowercased(),
              scheme == "http" || scheme == "https",
              let host = components.host,
              !host.isEmpty else {
            return false
        }
        return true
    }

    private func initializeFormIfNeeded() async {
        guard !hasInitializedForm else { return }
        store.dismissError()

        switch mode {
        case .create:
            nameInput = ""
            enabled = true
            urlInput = ""
            headersInput = ""
            initialSnapshot = currentSnapshot
            isMissingRecord = false
            hasInitializedForm = true
        case .edit(let serverName):
            if !store.state.hasLoaded {
                await store.load()
            }
            guard store.state.hasLoaded else {
                isMissingRecord = false
                hasInitializedForm = false
                return
            }
            guard let existing = store.server(name: serverName) else {
                isMissingRecord = true
                hasInitializedForm = false
                return
            }
            nameInput = existing.name
            enabled = existing.enabled
            urlInput = existing.url
            headersInput = McpHeadersCodec.format(existing.headers)
            initialSnapshot = currentSnapshot
            isMissingRecord = false
            hasInitializedForm = true
        }
    }

    private func handleSave() async {
        let trimmedName = nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedUrl = urlInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let headersResult = McpHeadersCodec.parse(headersInput)

        let nextNameError: String?
        if trimmedName.isEmpty {
            nextNameError = "mcp.error.name_required"
        } else if store.state.items.contains(where: {
            $0.name == trimmedName && $0.name != editingServerName
        }) {
            nextNameError = "mcp.error.name_duplicate"
        } else {
            nextNameError = nil
        }

        let nextUrlError: String?
        if trimmedUrl.isEmpty {
            nextUrlError = "mcp.error.url_required"
        } else if !isValidHttpUrl(trimmedUrl) {
            nextUrlError = "mcp.error.url_invalid"
        } else {
            nextUrlError = nil
        }

        let nextHeadersError: String?
        if case .failure(let error) = headersResult {
            nextHeadersError = error.localizationKey
        } else {
            nextHeadersError = nil
        }

        nameInput = trimmedName
        urlInput = trimmedUrl
        nameErrorKey = nextNameError
        urlErrorKey = nextUrlError
        headersErrorKey = nextHeadersError

        if nextNameError != nil || nextUrlError != nil || nextHeadersError != nil {
            if nextNameError != nil {
                pendingScrollField = .name
            } else if nextUrlError != nil {
                pendingScrollField = .url
            } else {
                pendingScrollField = .headers
            }
            scrollRequestId &+= 1
            return
        }

        guard case .success(let headers) = headersResult else { return }

        collapseExpandedField()
        let nextServer = McpServerItem(
            name: trimmedName,
            url: trimmedUrl,
            enabled: enabled,
            headers: headers
        )
        let succeeded = await store.upsertServer(
            previousName: editingServerName,
            server: nextServer
        )
        if succeeded {
            headersInput = McpHeadersCodec.format(headers)
            initialSnapshot = currentSnapshot
            onComplete()
        }
    }

    private func handleDelete() async {
        guard let editingServerName else { return }
        if await store.deleteServer(name: editingServerName) {
            onComplete()
        }
    }
}
