import SwiftUI

struct LogDetailView: View {
    let fileName: String
    let store: LogsStore

    @State private var copyFeedbackCount = 0

    init(fileName: String, store: LogsStore) {
        self.fileName = fileName
        self.store = store
    }

    private var isCurrentFile: Bool {
        store.state.selectedFileName == fileName
    }

    private var currentContent: String? {
        isCurrentFile ? store.state.selectedFileContent : nil
    }

    private var canCopyContent: Bool {
        isCurrentFile && !store.state.isLoadingDetail && !(currentContent ?? "").isEmpty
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
                                    .background(
                                        .quaternary.opacity(0.5),
                                        in: RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    )
                            }

                            Text(content)
                                .font(.system(.caption, design: .monospaced))
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .textSelection(.enabled)
                        }
                        .padding(16)
                    }
                    .modifier(LogDetailSoftTopScrollEdgeModifier())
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
        .sensoryFeedback(.impact(weight: .light), trigger: copyFeedbackCount)
        .toolbar {
            ToolbarItem(placement: trailingToolbarPlacement) {
                Menu {
                    Button {
                        copyFeedbackCount += 1
                        store.send(.copyDetailContent)
                    } label: {
                        Label(
                            store.state.isDetailCopied ? "common.copied" : "common.copy",
                            systemImage: store.state.isDetailCopied ? "checkmark" : "doc.on.doc"
                        )
                    }
                    .disabled(!canCopyContent)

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
                } label: {
                    Image(systemName: "ellipsis")
                        .accessibilityLabel(Text("chat.toolbar.more"))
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

private struct LogDetailSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}
