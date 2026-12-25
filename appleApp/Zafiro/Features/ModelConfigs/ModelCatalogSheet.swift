import SwiftUI

struct ModelCatalogSheet: View {
    let store: ModelConfigDetailStore

    var body: some View {
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                Text("model_catalog.title")
                    .font(.headline)
                    .padding(.horizontal, 16)
                    .padding(.top, 16)

                HStack(spacing: 8) {
                    Button {
                        store.send(.openAddCustomModelAlert)
                    } label: {
                        Image(systemName: "plus")
                            .font(.body.weight(.medium))
                            .foregroundStyle(.primary)
                            .frame(width: 36, height: 36)
                            .contentShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .background(.quaternary.opacity(0.6), in: Circle())
                    .accessibilityLabel(Text("model_catalog.action.add_custom"))

                    Button {
                        store.send(.refreshModelCatalog)
                    } label: {
                        catalogStatusIcon
                            .frame(width: 36, height: 36)
                            .contentShape(Circle())
                    }
                    .buttonStyle(.plain)
                    .background(.quaternary.opacity(0.6), in: Circle())
                    .disabled(isLoading)
                    .accessibilityLabel(Text("common.refresh"))

                    HStack(spacing: 6) {
                        Image(systemName: "magnifyingglass")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)

                        TextField(
                            "model_catalog.search.placeholder",
                            text: Binding(
                                get: { store.state.catalogSearchQuery },
                                set: { store.send(.updateCatalogSearchQuery($0)) }
                            )
                        )
                        .textFieldStyle(.plain)
                        .autocorrectionDisabled()
                        #if os(iOS)
                        .textInputAutocapitalization(.never)
                        #endif

                        if !store.state.catalogSearchQuery.isEmpty {
                            Button {
                                store.send(.updateCatalogSearchQuery(""))
                            } label: {
                                Image(systemName: "xmark.circle.fill")
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 10)
                    .frame(height: 36)
                    .background(.quaternary.opacity(0.6), in: Capsule())
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 10)
            }

            Divider()

            let models = store.state.filteredCatalogModels
            if models.isEmpty {
                VStack {
                    Spacer(minLength: 24)
                    Text("model_catalog.empty_matching")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                }
                .frame(maxWidth: .infinity)
            } else {
                List(models) { item in
                    modelRow(item)
                }
                .listStyle(.plain)
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        #if os(macOS)
        .frame(minWidth: 420, minHeight: 360)
        #endif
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
            .disabled(store.state.customModelIdDraft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

            Button("common.cancel", role: .cancel) {
                store.send(.cancelAddCustomModelAlert)
            }
        } message: {
            Text("model_catalog.add_custom.message")
        }
        .task {
            store.send(.autoFetchCatalogIfNeeded)
        }
    }

    @ViewBuilder
    private var catalogStatusIcon: some View {
        switch store.state.catalogFetchStatus {
        case .idle:
            Image(systemName: "arrow.clockwise")
                .font(.body.weight(.medium))
                .foregroundStyle(.primary)
        case .loading:
            ProgressView()
                .controlSize(.small)
        case .success:
            Image(systemName: "checkmark")
                .font(.body.weight(.medium))
                .foregroundStyle(.primary)
        case .failure:
            Image(systemName: "xmark")
                .font(.body.weight(.medium))
                .foregroundStyle(.primary)
        }
    }

    private func modelRow(_ item: AvailableModelEntry) -> some View {
        let isSelected = item.id == store.state.modelInput.trimmingCharacters(in: .whitespacesAndNewlines)

        return Button {
            store.send(.selectCatalogModel(item.id))
        } label: {
            HStack(spacing: 12) {
                Text(item.id)
                    .font(.body)
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                    .truncationMode(.middle)

                Spacer()

                if isSelected {
                    Image(systemName: "checkmark")
                        .font(.body.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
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
}
