import Foundation
import SwiftUI

struct StorageSettingsView: View {
    let dataDir: String
    let logsDir: String

    @State private var logsDirBytes: Int64?

    init(dataDir: String, logsDir: String) {
        self.dataDir = dataDir
        self.logsDir = logsDir
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection("storage.description")

            Section {
                StorageCategoryRow(
                    systemImage: "wrench.and.screwdriver",
                    titleKey: "storage.tool_output.title",
                    summaryKey: "storage.tool_output.summary",
                    trailingText: "-1"
                )
                StorageCategoryRow(
                    systemImage: "photo",
                    titleKey: "storage.image_cache.title",
                    summaryKey: "storage.image_cache.summary",
                    trailingText: "-1"
                )
                StorageCategoryRow(
                    systemImage: "arrow.down.circle",
                    titleKey: "storage.downloads.title",
                    summaryKey: "storage.downloads.summary",
                    trailingText: "-1"
                )
                StorageCategoryRow(
                    systemImage: "folder",
                    titleKey: "storage.other_cache.title",
                    summaryKey: "storage.other_cache.summary",
                    trailingText: "-1"
                )

                NavigationLink(value: RootRoute.logs) {
                    StorageCategoryRow(
                        systemImage: "doc.text",
                        titleKey: "storage.logs.title",
                        summaryKey: "storage.logs.summary",
                        trailingText: formattedSize(logsDirBytes)
                    )
                }
            }
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .modifier(StorageSoftTopScrollEdgeModifier())
        .navigationTitle(Text("settings.storage.title"))
        .refreshable {
            await measureLogsDirectory()
        }
        .task {
            await measureLogsDirectory()
        }
    }

    private func formattedSize(_ bytes: Int64?) -> String? {
        guard let bytes else { return nil }
        return ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
    }

    private func measureLogsDirectory() async {
        let logsPath = logsDir
        let size = await Task.detached(priority: .utility) {
            Self.directorySize(atPath: logsPath)
        }.value
        guard !Task.isCancelled else { return }
        logsDirBytes = size
    }

    private nonisolated static func directorySize(atPath path: String) -> Int64 {
        let fileManager = FileManager.default
        let url = URL(fileURLWithPath: path, isDirectory: true)
        guard fileManager.fileExists(atPath: url.path) else { return 0 }
        guard let enumerator = fileManager.enumerator(
            at: url,
            includingPropertiesForKeys: [.isRegularFileKey, .fileSizeKey],
            options: [.skipsHiddenFiles]
        ) else {
            return 0
        }

        var total: Int64 = 0
        for case let fileURL as URL in enumerator {
            if Task.isCancelled { return total }
            guard let values = try? fileURL.resourceValues(forKeys: [.isRegularFileKey, .fileSizeKey]),
                  values.isRegularFile == true,
                  let size = values.fileSize else {
                continue
            }
            total += Int64(size)
        }
        return total
    }
}

private struct StorageCategoryRow: View {
    let systemImage: String
    let titleKey: String
    let summaryKey: String
    let trailingText: String?

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            ZStack {
                Circle()
                    .fill(Color.primary.opacity(0.08))
                    .frame(width: 36, height: 36)

                Image(systemName: systemImage)
                    .font(.system(size: 16, weight: .medium))
                    .foregroundStyle(.secondary)
            }

            SettingsRowLabel(
                titleKey: titleKey,
                summaryKey: summaryKey,
                trailingText: trailingText
            )
        }
        .padding(.vertical, 2)
    }
}

private struct StorageSoftTopScrollEdgeModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            content.scrollEdgeEffectStyle(.soft, for: .top)
        } else {
            content
        }
    }
}

#Preview("Storage Settings") {
    NavigationStack {
        StorageSettingsView(
            dataDir: "/var/mobile/Containers/Data/Application/Zafiro/Documents/data",
            logsDir: "/var/mobile/Containers/Data/Application/Zafiro/Library/Caches/logs"
        )
    }
}
