import SwiftUI

struct LogsView: View {
    let store: LogsStore

    init(store: LogsStore) {
        self.store = store
    }

    var body: some View {
        List {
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
                        NavigationLink(value: RootRoute.logDetail(fileName: file.name)) {
                            LogFileRow(file: file)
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
        .modifier(LogsSoftTopScrollEdgeModifier())
        .refreshable {
            await store.refreshFiles()
        }
        .navigationTitle(Text("logs.title"))
        .toolbar {
            ToolbarItem(placement: trailingToolbarPlacement) {
                Menu {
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
                } label: {
                    Image(systemName: "ellipsis")
                        .accessibilityLabel(Text("chat.toolbar.more"))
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

private struct LogFileRow: View {
    let file: LogFileItem

    var body: some View {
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
                        .monospacedDigit()
                    Text("·")
                    Text(file.modifiedAt, format: .dateTime.year().month().day().hour().minute().second())
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 2)
    }
}

private struct LogsSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
