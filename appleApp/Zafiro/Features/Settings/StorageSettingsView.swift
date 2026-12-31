import Foundation
import SwiftUI

struct StorageSettingsView: View {
    private enum ClearableCategory: String, Identifiable {
        case toolOutput
        case imageCache
        case otherCache

        var id: String { rawValue }

        var alertMessageKey: String {
            switch self {
            case .toolOutput:
                return "storage.tool_output.clear_confirm_message"
            case .imageCache:
                return "storage.image_cache.clear_confirm_message"
            case .otherCache:
                return "storage.other_cache.clear_confirm_message"
            }
        }
    }

    let toolOutputDir: String
    let imageCacheDir: String
    let cachesDir: String
    let logsDir: String

    @State private var toolOutputBytes: Int64?
    @State private var imageCacheBytes: Int64?
    @State private var otherCacheBytes: Int64?
    @State private var logsDirBytes: Int64?
    @State private var pendingClearCategory: ClearableCategory?
    @State private var clearingCategory: ClearableCategory?
    @State private var errorMessage: String?

    init(
        toolOutputDir: String,
        imageCacheDir: String,
        cachesDir: String,
        logsDir: String
    ) {
        self.toolOutputDir = toolOutputDir
        self.imageCacheDir = imageCacheDir
        self.cachesDir = cachesDir
        self.logsDir = logsDir
    }

    var body: some View {
        List {
            SettingsPageDescriptionSection("storage.description")

            Section {
                ZafiroSettingsActionRow(
                    titleKey: "storage.tool_output.title",
                    summaryKey: "storage.tool_output.summary",
                    leadingIcon: .system("wrench.and.screwdriver"),
                    trailing: (clearingCategory == .toolOutput ? "…" : formattedSize(toolOutputBytes))
                        .map(ZafiroSettingsTrailingAccessory.value) ?? .none,
                    isDisabled: clearingCategory != nil
                ) {
                    pendingClearCategory = .toolOutput
                }

                ZafiroSettingsActionRow(
                    titleKey: "storage.image_cache.title",
                    summaryKey: "storage.image_cache.summary",
                    leadingIcon: .system("photo"),
                    trailing: (clearingCategory == .imageCache ? "…" : formattedSize(imageCacheBytes))
                        .map(ZafiroSettingsTrailingAccessory.value) ?? .none,
                    isDisabled: clearingCategory != nil
                ) {
                    pendingClearCategory = .imageCache
                }

                ZafiroSettingsValueRow(
                    titleKey: "storage.downloads.title",
                    summaryKey: "storage.downloads.summary",
                    leadingIcon: .system("arrow.down.circle"),
                    value: formattedSize(0)
                )

                ZafiroSettingsActionRow(
                    titleKey: "storage.other_cache.title",
                    summaryKey: "storage.other_cache.summary",
                    leadingIcon: .system("folder"),
                    trailing: (clearingCategory == .otherCache ? "…" : formattedSize(otherCacheBytes))
                        .map(ZafiroSettingsTrailingAccessory.value) ?? .none,
                    isDisabled: clearingCategory != nil
                ) {
                    pendingClearCategory = .otherCache
                }

                ZafiroSettingsNavigationRow(
                    value: RootRoute.logs,
                    titleKey: "storage.logs.title",
                    summaryKey: "storage.logs.summary",
                    leadingIcon: .system("doc.text"),
                    trailingText: formattedSize(logsDirBytes)
                )
            }

            ZafiroSettingsInlineErrorSection(message: errorMessage)
        }
        #if os(iOS)
        .listStyle(.insetGrouped)
        .navigationBarTitleDisplayMode(.large)
        #else
        .listStyle(.inset)
        #endif
        .zafiroSoftTopScrollEdge()
        .navigationTitle(Text("settings.storage.title"))
        .task {
            await measureAllDirectories()
        }
        .alert(
            Text("storage.clear_dialog.title"),
            isPresented: Binding(
                get: { pendingClearCategory != nil },
                set: { if !$0 { pendingClearCategory = nil } }
            ),
            presenting: pendingClearCategory
        ) { category in
            Button(role: .destructive) {
                pendingClearCategory = nil
                Task {
                    await clearCategory(category)
                }
            } label: {
                Text("common.clear")
            }

            Button(role: .cancel) {
                pendingClearCategory = nil
            } label: {
                Text("common.cancel")
            }
        } message: { category in
            Text(LocalizedStringKey(category.alertMessageKey))
        }
    }

    private func formattedSize(_ bytes: Int64?) -> String? {
        guard let bytes else { return nil }
        return ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file)
    }

    private func measureAllDirectories() async {
        let toolOutputPath = toolOutputDir
        let imagePath = imageCacheDir
        let cachesPath = cachesDir
        let logsPath = logsDir

        let sizes = await Task.detached(priority: .utility) {
            let toolBytes = Self.directorySize(atPath: toolOutputPath)
            let imageBytes = Self.directorySize(atPath: imagePath)
            let otherBytes = Self.directorySize(
                atPath: cachesPath,
                excludingPaths: [imagePath, toolOutputPath]
            )
            let logBytes = Self.directorySize(atPath: logsPath)
            return (toolBytes, imageBytes, otherBytes, logBytes)
        }.value

        guard !Task.isCancelled else { return }
        toolOutputBytes = sizes.0
        imageCacheBytes = sizes.1
        otherCacheBytes = sizes.2
        logsDirBytes = sizes.3
    }

    private func clearCategory(_ category: ClearableCategory) async {
        clearingCategory = category
        errorMessage = nil

        let toolOutputPath = toolOutputDir
        let imagePath = imageCacheDir
        let cachesPath = cachesDir

        let failureDescription: String? = await Task.detached(priority: .userInitiated) {
            do {
                switch category {
                case .toolOutput:
                    try Self.clearDirectoryContents(atPath: toolOutputPath)
                case .imageCache:
                    try Self.clearDirectoryContents(atPath: imagePath)
                case .otherCache:
                    try Self.clearDirectoryContents(
                        atPath: cachesPath,
                        excludingPaths: [imagePath, toolOutputPath]
                    )
                }
                return nil
            } catch {
                return error.localizedDescription
            }
        }.value

        clearingCategory = nil

        if let failureDescription {
            let format = String(localized: "storage.error.clear_failed")
            errorMessage = String(format: format, failureDescription)
        }

        await measureAllDirectories()
    }

    private nonisolated static func canonicalPath(_ path: String) -> String {
        URL(fileURLWithPath: path, isDirectory: true)
            .standardizedFileURL
            .resolvingSymlinksInPath()
            .path
    }

    private nonisolated static func isSameOrDescendant(_ path: String, of base: String) -> Bool {
        if path == base { return true }
        let prefix = base.hasSuffix("/") ? base : base + "/"
        return path.hasPrefix(prefix)
    }

    private nonisolated static func directorySize(
        atPath path: String,
        excludingPaths: [String] = []
    ) -> Int64 {
        guard !path.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return 0 }
        let fileManager = FileManager.default
        let rootURL = URL(fileURLWithPath: path, isDirectory: true)
        guard fileManager.fileExists(atPath: rootURL.path) else { return 0 }

        let excludedCanonicals = excludingPaths.compactMap { value -> String? in
            value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? nil
                : canonicalPath(value)
        }
        guard let enumerator = fileManager.enumerator(
            at: rootURL,
            includingPropertiesForKeys: [.isDirectoryKey, .isRegularFileKey, .fileSizeKey],
            options: []
        ) else {
            return 0
        }

        var total: Int64 = 0
        for case let fileURL as URL in enumerator {
            if Task.isCancelled { return total }
            let values = try? fileURL.resourceValues(forKeys: [.isDirectoryKey, .isRegularFileKey, .fileSizeKey])
            if !excludedCanonicals.isEmpty {
                let itemCanonical = fileURL.standardizedFileURL.resolvingSymlinksInPath().path
                if excludedCanonicals.contains(where: { isSameOrDescendant(itemCanonical, of: $0) }) {
                    if values?.isDirectory == true {
                        enumerator.skipDescendants()
                    }
                    continue
                }
            }
            guard values?.isRegularFile == true, let size = values?.fileSize else {
                continue
            }
            total += Int64(size)
        }
        return total
    }

    private nonisolated static func clearDirectoryContents(
        atPath path: String,
        excludingPaths: [String] = []
    ) throws {
        guard !path.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        let fileManager = FileManager.default
        let rootURL = URL(fileURLWithPath: path, isDirectory: true)
        guard fileManager.fileExists(atPath: rootURL.path) else { return }

        let excludedCanonicals = excludingPaths.compactMap { value -> String? in
            value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? nil
                : canonicalPath(value)
        }
        try removeChildren(
            in: rootURL,
            excludedCanonicals: excludedCanonicals,
            fileManager: fileManager
        )
    }

    private nonisolated static func removeChildren(
        in directoryURL: URL,
        excludedCanonicals: [String],
        fileManager: FileManager
    ) throws {
        let children = try fileManager.contentsOfDirectory(
            at: directoryURL,
            includingPropertiesForKeys: [.isDirectoryKey, .isSymbolicLinkKey],
            options: []
        )

        var firstError: Error?
        for childURL in children {
            let childCanonical = childURL.standardizedFileURL.resolvingSymlinksInPath().path
            if !excludedCanonicals.isEmpty {
                if excludedCanonicals.contains(where: { isSameOrDescendant(childCanonical, of: $0) }) {
                    continue
                }
                let values = try? childURL.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey])
                if values?.isDirectory == true,
                   values?.isSymbolicLink != true,
                   excludedCanonicals.contains(where: { isSameOrDescendant($0, of: childCanonical) }) {
                    do {
                        try removeChildren(
                            in: childURL,
                            excludedCanonicals: excludedCanonicals,
                            fileManager: fileManager
                        )
                    } catch {
                        if firstError == nil { firstError = error }
                    }
                    continue
                }
            }

            do {
                try fileManager.removeItem(at: childURL)
            } catch {
                if firstError == nil { firstError = error }
            }
        }

        if let firstError {
            throw firstError
        }
    }
}

#Preview("Storage Settings") {
    NavigationStack {
        StorageSettingsView(
            toolOutputDir: "/var/mobile/Containers/Data/Application/Zafiro/Library/Caches/Zafiro/tool_output",
            imageCacheDir: "/var/mobile/Containers/Data/Application/Zafiro/Library/Caches/Zafiro/image_cache",
            cachesDir: "/var/mobile/Containers/Data/Application/Zafiro/Library/Caches/Zafiro",
            logsDir: "/var/mobile/Containers/Data/Application/Zafiro/Library/Application Support/Zafiro/logs"
        )
    }
}
