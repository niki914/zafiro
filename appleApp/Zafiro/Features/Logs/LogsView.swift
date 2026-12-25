import SwiftUI

struct LogsView: View {
    let store: LogsStore
    let onOpenFile: (String) -> Void

    var body: some View {
        List {
            if let feedbackKey = store.state.feedbackMessageKey {
                Section {
                    HStack(spacing: 10) {
                        Image(systemName: "checkmark.circle.fill")
                            .foregroundStyle(.tint)
                        Text(LocalizedStringKey(feedbackKey))
                            .font(.subheadline)
                        Spacer()
                        Button {
                            store.send(.dismissFeedback)
                        } label: {
                            Image(systemName: "xmark")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            if store.state.files.isEmpty {
                Section {
                    ContentUnavailableView {
                        Label("logs.empty.title", systemImage: "doc.text")
                    } description: {
                        Text("logs.empty.body")
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 24)
                }
            } else {
                Section("logs.section.files") {
                    ForEach(store.state.files) { file in
                        Button {
                            onOpenFile(file.name)
                        } label: {
                            HStack(spacing: 12) {
                                Image(systemName: "doc.text")
                                    .foregroundStyle(.secondary)

                                VStack(alignment: .leading, spacing: 4) {
                                    Text(file.name)
                                        .font(.subheadline.monospaced())
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                        .truncationMode(.middle)

                                    HStack(spacing: 8) {
                                        Text(file.formattedSize)
                                        Text("·")
                                        Text(file.modifiedAt, format: .dateTime.year().month().day().hour().minute().second())
                                    }
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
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
                }
            }
        }
        .refreshable {
            store.send(.refresh)
        }
        .navigationTitle(Text("logs.title"))
        .toolbar {
            ToolbarItemGroup(placement: trailingToolbarPlacement) {
                Button {
                    store.send(.writeDiagnosticLog)
                } label: {
                    Label("logs.action.write_diagnostic", systemImage: "doc.badge.plus")
                }

                ShareLink(
                    item: store.allLogsExportItem(),
                    preview: SharePreview(
                        String(localized: "logs.action.export_all"),
                        image: Image(systemName: "doc.text")
                    )
                ) {
                    Label("logs.action.export_all", systemImage: "square.and.arrow.up")
                }
                .disabled(store.state.files.isEmpty)

                Button(role: .destructive) {
                    store.send(.requestClearLogs)
                } label: {
                    Label("logs.action.clear", systemImage: "trash")
                }
                .disabled(store.state.files.isEmpty)
            }
        }
        .alert(
            Text("logs.clear_confirm.title"),
            isPresented: Binding(
                get: { store.state.isClearConfirmationPresented },
                set: { presented in
                    if !presented {
                        store.send(.cancelClearLogs)
                    }
                }
            )
        ) {
            Button("logs.clear_confirm.confirm", role: .destructive) {
                store.send(.confirmClearLogs)
            }
            Button("common.cancel", role: .cancel) {
                store.send(.cancelClearLogs)
            }
        } message: {
            Text("logs.clear_confirm.message")
        }
        .task {
            store.send(.onAppear)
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
