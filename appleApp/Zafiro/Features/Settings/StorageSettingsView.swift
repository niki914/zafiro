import Foundation
import SwiftUI

struct StorageSettingsView: View {
    let dataDir: String
    let logsDir: String

    @State private var dataDirBytes: Int64?
    @State private var logsDirBytes: Int64?

    init(dataDir: String, logsDir: String) {
        self.dataDir = dataDir
        self.logsDir = logsDir
    }

    var body: some View {
        List {
            Section {
                NavigationLink(value: RootRoute.logs) {
                    SettingsRowLabel(
                        titleKey: "settings.logs.title",
                        summaryKey: "settings.logs.subtitle",
                        trailingText: formattedSize(logsDirBytes)
                    )
                }
            } header: {
                Text("storage.section.diagnostics")
            }

            Section {
                SandboxDirectoryRow(
                    titleKey: "settings.runtime.data_dir",
                    path: dataDir,
                    formattedSize: formattedSize(dataDirBytes)
                )
                SandboxDirectoryRow(
                    titleKey: "settings.runtime.logs_dir",
                    path: logsDir,
                    formattedSize: formattedSize(logsDirBytes)
                )
            } header: {
                Text("storage.section.sandbox")
            } footer: {
                Text("storage.sandbox.footer")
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
            await measureDirectories()
        }
        .task {
            await measureDirectories()
        }
    }

    private func formattedSize(_ bytes: Int64?) -> String? {
        guard let bytes else { return nil }
        return ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
    }

    private func measureDirectories() async {
        let dataPath = dataDir
        let logsPath = logsDir
        let sizes = await Task.detached(priority: .utility) {
            (
                Self.directorySize(atPath: dataPath),
                Self.directorySize(atPath: logsPath)
            )
        }.value
        guard !Task.isCancelled else { return }
        dataDirBytes = sizes.0
        logsDirBytes = sizes.1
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

private struct SandboxDirectoryRow: View {
    let titleKey: String
    let path: String
    let formattedSize: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text(LocalizedStringKey(titleKey))
                    .foregroundStyle(.primary)
                Spacer()
                if let formattedSize {
                    Text(formattedSize)
                        .font(.subheadline.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }

            Text(path)
                .font(.caption.monospaced())
                .foregroundStyle(.secondary)
                .textSelection(.enabled)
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
