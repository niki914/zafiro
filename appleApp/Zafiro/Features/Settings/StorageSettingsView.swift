import Foundation
import SwiftUI

struct StorageSettingsView: View {
    private enum ClearableCategory: String, Identifiable {
        case imageCache
        case otherCache

        var id: String { rawValue }

        var alertMessageKey: String {
            switch self {
            case .imageCache:
                return "storage.image_cache.clear_confirm_message"
            case .otherCache:
                return "storage.other_cache.clear_confirm_message"
            }
        }
    }

    let imageCacheDir: String
    let cachesDir: String
    let logsDir: String

    @State private var imageCacheBytes: Int64?
    @State private var otherCacheBytes: Int64?
    @State private var logsDirBytes: Int64?
    @State private var pendingClearCategory: ClearableCategory?
    @State private var clearingCategory: ClearableCategory?
    @State private var errorMessage: String?

    init(
        imageCacheDir: String,
        cachesDir: String,
        logsDir: String
    ) {
        self.imageCacheDir = imageCacheDir
        self.cachesDir = cachesDir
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
                    trailingText: formattedSize(0)
                )

                Button {
                    pendingClearCategory = .imageCache
                } label: {
                    StorageCategoryRow(
                        systemImage: "photo",
                        titleKey: "storage.image_cache.title",
                        summaryKey: "storage.image_cache.summary",
                        trailingText: clearingCategory == .imageCache
                            ? "…"
                            : formattedSize(imageCacheBytes)
                    )
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(clearingCategory != nil)

                StorageCategoryRow(
                    systemImage: "arrow.down.circle",
                    titleKey: "storage.downloads.title",
                    summaryKey: "storage.downloads.summary",
                    trailingText: formattedSize(0)
                )

                Button {
                    pendingClearCategory = .otherCache
                } label: {
                    StorageCategoryRow(
                        systemImage: "folder",
                        titleKey: "storage.other_cache.title",
                        summaryKey: "storage.other_cache.summary",
                        trailingText: clearingCategory == .otherCache
                            ? "…"
                            : formattedSize(otherCacheBytes)
                    )
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(clearingCategory != nil)

                NavigationLink(value: RootRoute.logs) {
                    StorageCategoryRow(
                        systemImage: "doc.text",
                        titleKey: "storage.logs.title",
                        summaryKey: "storage.logs.summary",
                        trailingText: formattedSize(logsDirBytes)
                    )
                }
            }

            if let errorMessage, !errorMessage.isEmpty {
                Section {
                    Text(errorMessage)
                        .font(.footnote)
                        .foregroundStyle(.red)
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
            await measureAllDirectories()
        }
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
        let imagePath = imageCacheDir
        let cachesPath = cachesDir
        let logsPath = logsDir

        let sizes = await Task.detached(priority: .utility) {
            let imageBytes = Self.directorySize(atPath: imagePath)
            let otherBytes = Self.directorySize(atPath: cachesPath, excludingPath: imagePath)
            let logBytes = Self.directorySize(atPath: logsPath)
            return (imageBytes, otherBytes, logBytes)
        }.value

        guard !Task.isCancelled else { return }
        imageCacheBytes = sizes.0
        otherCacheBytes = sizes.1
        logsDirBytes = sizes.2
    }

    private func clearCategory(_ category: ClearableCategory) async {
        clearingCategory = category
        errorMessage = nil

        let imagePath = imageCacheDir
        let cachesPath = cachesDir

        let failureDescription: String? = await Task.detached(priority: .userInitiated) {
            do {
                switch category {
                case .imageCache:
                    try Self.clearDirectoryContents(atPath: imagePath)
                case .otherCache:
                    try Self.clearDirectoryContents(atPath: cachesPath, excludingPath: imagePath)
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
        excludingPath: String? = nil
    ) -> Int64 {
        guard !path.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return 0 }
        let fileManager = FileManager.default
        let rootURL = URL(fileURLWithPath: path, isDirectory: true)
        guard fileManager.fileExists(atPath: rootURL.path) else { return 0 }

        let excludedCanonical = excludingPath.flatMap { value in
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
            if let excludedCanonical {
                let itemCanonical = fileURL.standardizedFileURL.resolvingSymlinksInPath().path
                if isSameOrDescendant(itemCanonical, of: excludedCanonical) {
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
        excludingPath: String? = nil
    ) throws {
        guard !path.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
        let fileManager = FileManager.default
        let rootURL = URL(fileURLWithPath: path, isDirectory: true)
        guard fileManager.fileExists(atPath: rootURL.path) else { return }

        let excludedCanonical = excludingPath.flatMap { value in
            value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                ? nil
                : canonicalPath(value)
        }
        try removeChildren(
            in: rootURL,
            excludedCanonical: excludedCanonical,
            fileManager: fileManager
        )
    }

    private nonisolated static func removeChildren(
        in directoryURL: URL,
        excludedCanonical: String?,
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
            if let excludedCanonical {
                if isSameOrDescendant(childCanonical, of: excludedCanonical) {
                    continue
                }
                let values = try? childURL.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey])
                if values?.isDirectory == true,
                   values?.isSymbolicLink != true,
                   isSameOrDescendant(excludedCanonical, of: childCanonical) {
                    do {
                        try removeChildren(
                            in: childURL,
                            excludedCanonical: excludedCanonical,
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
            imageCacheDir: "/var/mobile/Containers/Data/Application/Zafiro/Library/Caches/Zafiro/image_cache",
            cachesDir: "/var/mobile/Containers/Data/Application/Zafiro/Library/Caches/Zafiro",
            logsDir: "/var/mobile/Containers/Data/Application/Zafiro/Library/Application Support/Zafiro/logs"
        )
    }
}
