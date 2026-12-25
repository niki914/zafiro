import SwiftUI

struct LogDetailView: View {
    let fileName: String
    let store: LogsStore

    private var isCurrentFile: Bool {
        store.state.selectedFileName == fileName
    }

    private var currentContent: String? {
        isCurrentFile ? store.state.selectedFileContent : nil
    }

    var body: some View {
        Group {
            if !isCurrentFile || store.state.isLoadingDetail {
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let content = currentContent {
                if content.isEmpty {
                    ContentUnavailableView {
                        Label("logs.detail.empty", systemImage: "doc.text")
                    }
                } else {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 12) {
                            if store.state.isDetailTruncated {
                                Label("logs.detail.truncated_notice", systemImage: "info.circle")
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                    .padding(12)
                                    .zafiroGlassCard(cornerRadius: 12)
                            }

                            Text(content)
                                .font(.system(.caption, design: .monospaced))
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .textSelection(.enabled)
                        }
                        .padding(16)
                    }
                }
            } else {
                ContentUnavailableView {
                    Label("logs.detail.unavailable", systemImage: "exclamationmark.triangle")
                }
            }
        }
        .navigationTitle(fileName)
        #if os(iOS)
        .navigationBarTitleDisplayMode(.inline)
        #endif
        .toolbar {
            ToolbarItemGroup(placement: trailingToolbarPlacement) {
                Button {
                    store.send(.copyDetailContent)
                } label: {
                    Label(
                        store.state.copiedBannerVisible ? "common.copied" : "common.copy",
                        systemImage: store.state.copiedBannerVisible ? "checkmark" : "doc.on.doc"
                    )
                }
                .disabled(!isCurrentFile || store.state.isLoadingDetail || (currentContent ?? "").isEmpty)

                ShareLink(
                    item: store.singleFileExportItem(fileName: fileName),
                    preview: SharePreview(fileName, image: Image(systemName: "doc.text"))
                ) {
                    Label("common.export", systemImage: "square.and.arrow.up")
                }
                .disabled(!isCurrentFile || store.state.isLoadingDetail || currentContent == nil)

                Button {
                    store.send(.loadDetail(fileName: fileName))
                } label: {
                    Label("common.refresh", systemImage: "arrow.clockwise")
                }
            }
        }
        .task(id: fileName) {
            store.send(.loadDetail(fileName: fileName))
        }
        .onDisappear {
            store.send(.clearDetail)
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
