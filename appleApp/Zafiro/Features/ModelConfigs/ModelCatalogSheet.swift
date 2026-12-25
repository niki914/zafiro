import SwiftUI

struct ModelCatalogSheet: View {
    let store: ModelConfigDetailStore

    var body: some View {
        NavigationStack {
            List {
                statusSection

                let models = store.state.filteredCatalogModels
                if models.isEmpty {
                    Section {
                        ContentUnavailableView {
                            Label("model_catalog.empty.title", systemImage: "sparkles.rectangle.stack")
                        } description: {
                            Text("model_catalog.empty.body")
                        } actions: {
                            HStack(spacing: 12) {
                                Button("model_catalog.action.fetch_remote") {
                                    store.send(.refreshModelCatalog)
                                }
                                .buttonStyle(.borderedProminent)
                                .disabled(isLoading)

                                Button("model_catalog.action.add_custom") {
                                    store.send(.openAddCustomModelAlert)
                                }
                                .buttonStyle(.bordered)
                            }
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 16)
                    }
                } else {
                    Section("model_catalog.section.models") {
                        ForEach(models) { item in
                            modelRow(item)
                        }
                    }
                }
            }
            .searchable(
                text: Binding(
                    get: { store.state.catalogSearchQuery },
                    set: { store.send(.updateCatalogSearchQuery($0)) }
                ),
                prompt: Text("model_catalog.search.placeholder")
            )
            .navigationTitle(Text("model_catalog.title"))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("common.close") {
                        store.send(.dismissModelCatalogSheet)
                    }
                }

                ToolbarItemGroup(placement: trailingToolbarPlacement) {
                    Button {
                        store.send(.openAddCustomModelAlert)
                    } label: {
                        Label("model_catalog.action.add_custom", systemImage: "plus")
                    }

                    Button {
                        store.send(.refreshModelCatalog)
                    } label: {
                        if isLoading {
                            ProgressView()
                                .controlSize(.small)
                        } else {
                            Label("common.refresh", systemImage: "arrow.clockwise")
                        }
                    }
                    .disabled(isLoading)
                }
            }
            .alert(
                Text("model_catalog.add_custom.title"),
                isPresented: Binding(
                    get: { store.state.isAddCustomModelAlertPresented },
                    set: { presented in
                        if !presented {
                            store.send(.cancelAddCustomModelAlert)
                        }
                    }
                )
            ) {
                TextField(
                    "model_catalog.add_custom.placeholder",
                    text: Binding(
                        get: { store.state.customModelIdDraft },
                        set: { store.send(.updateCustomModelIdDraft($0)) }
                    )
                )
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                #endif

                Button("common.add") {
                    store.send(.confirmAddCustomModel)
                }
                Button("common.cancel", role: .cancel) {
                    store.send(.cancelAddCustomModelAlert)
                }
            } message: {
                Text("model_catalog.add_custom.message")
            }
        }
        #if os(macOS)
        .frame(minWidth: 500, minHeight: 460)
        #endif
    }

    @ViewBuilder
    private var statusSection: some View {
        switch store.state.catalogFetchStatus {
        case .idle:
            EmptyView()
        case .loading:
            Section {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("model_catalog.status.loading")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
        case .success(let count):
            Section {
                Label {
                    Text("model_catalog.status.loaded \(count)")
                        .font(.subheadline)
                } icon: {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundStyle(.tint)
                }
            }
        case .failure(let message):
            Section {
                HStack(spacing: 10) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .foregroundStyle(.orange)
                    VStack(alignment: .leading, spacing: 2) {
                        Text("model_catalog.status.failed")
                            .font(.subheadline.weight(.medium))
                        Text(message)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("common.retry") {
                        store.send(.refreshModelCatalog)
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }
            }
        }
    }

    private func modelRow(_ item: AvailableModelEntry) -> some View {
        let isSelected = item.id == store.state.modelInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let facts = store.state.catalogFactsByModel[item.id]

        return Button {
            store.send(.selectCatalogModel(item.id))
        } label: {
            HStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(item.id)
                        .font(.subheadline.monospaced())
                        .foregroundStyle(.primary)
                        .lineLimit(2)

                    HStack(spacing: 6) {
                        Text(
                            item.isRemote
                                ? LocalizedStringKey("model_catalog.source.remote")
                                : LocalizedStringKey("model_catalog.source.custom")
                        )
                        .font(.caption2.weight(.medium))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(.quaternary, in: Capsule())

                        if let facts {
                            Text(facts.badgeText)
                                .font(.caption2.monospaced())
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                Spacer()

                if isSelected {
                    Image(systemName: "checkmark")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(.tint)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var isLoading: Bool {
        if case .loading = store.state.catalogFetchStatus {
            return true
        }
        return false
    }

    private var trailingToolbarPlacement: ToolbarItemPlacement {
        #if os(iOS)
        .topBarTrailing
        #else
        .primaryAction
        #endif
    }
}
