import Foundation
import Observation
import SwiftUI
import UniformTypeIdentifiers
@preconcurrency import ZafiroCore
#if os(iOS)
import UIKit
#elseif os(macOS)
import AppKit
#endif

struct LogFileItem: Identifiable, Equatable, Hashable, Sendable {
    let name: String
    let path: String
    let sizeBytes: Int64
    let modifiedAt: Date

    var id: String { name }

    var formattedSize: String {
        ByteCountFormatter.string(fromByteCount: sizeBytes, countStyle: .file)
    }
}

struct ExportedLogFile: Transferable, Sendable {
    let fileName: String
    let contentProvider: @Sendable () async -> String

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .log) { item in
            let content = await item.contentProvider()
            let exportDir = FileManager.default.temporaryDirectory
                .appendingPathComponent("zafiro-log-export", isDirectory: true)
                .appendingPathComponent(UUID().uuidString, isDirectory: true)
            try FileManager.default.createDirectory(at: exportDir, withIntermediateDirectories: true)
            let safeName = item.fileName.hasSuffix(".log") ? item.fileName : "\(item.fileName).log"
            let fileURL = exportDir.appendingPathComponent(safeName, isDirectory: false)
            try Data(content.utf8).write(to: fileURL, options: .atomic)
            return SentTransferredFile(fileURL)
        }
    }
}

private final class LogsFacadeBox: @unchecked Sendable {
    let facade: AppleLogsFacade

    init(facade: AppleLogsFacade) {
        self.facade = facade
    }
}

private struct LoadedLogDetail: Sendable {
    let content: String?
    let isTruncated: Bool
}

@MainActor
@Observable
final class LogsStore {
    private nonisolated static let maxInlinePreviewBytes = 256 * 1024

    struct State: Equatable {
        var files: [LogFileItem] = []
        var selectedFileName: String? = nil
        var selectedFileContent: String? = nil
        var isLoadingDetail: Bool = false
        var isDetailTruncated: Bool = false
        var isClearConfirmationPresented: Bool = false
        var feedbackMessageKey: String? = nil
        var copiedBannerVisible: Bool = false
    }

    enum Intent {
        case onAppear
        case refresh
        case writeDiagnosticLog
        case requestClearLogs
        case cancelClearLogs
        case confirmClearLogs
        case dismissFeedback
        case loadDetail(fileName: String)
        case clearDetail
        case copyDetailContent
    }

    private let facadeBox: LogsFacadeBox
    private var diagnosticCounter = 0
    private var reloadFilesTask: Task<Void, Never>?
    private var loadDetailTask: Task<Void, Never>?
    private var clearCopiedTask: Task<Void, Never>?
    private(set) var state = State()

    init(logsFacade: AppleLogsFacade) {
        self.facadeBox = LogsFacadeBox(facade: logsFacade)
    }

    func send(_ intent: Intent) {
        switch intent {
        case .onAppear, .refresh:
            reloadFiles()
        case .writeDiagnosticLog:
            writeDiagnosticLog()
        case .requestClearLogs:
            state.isClearConfirmationPresented = true
        case .cancelClearLogs:
            state.isClearConfirmationPresented = false
        case .confirmClearLogs:
            confirmClearLogs()
        case .dismissFeedback:
            state.feedbackMessageKey = nil
        case .loadDetail(let fileName):
            loadDetail(fileName: fileName)
        case .clearDetail:
            clearDetailState()
        case .copyDetailContent:
            guard let text = state.selectedFileContent, !text.isEmpty else { return }
            copyToPasteboard(text)
            state.copiedBannerVisible = true
            clearCopiedTask?.cancel()
            clearCopiedTask = Task { [weak self] in
                try? await Task.sleep(for: .seconds(2))
                guard !Task.isCancelled else { return }
                self?.state.copiedBannerVisible = false
            }
        }
    }

    func allLogsExportItem() -> ExportedLogFile {
        let timestamp = Self.exportFilenameFormatter.string(from: Date())
        let box = facadeBox
        return ExportedLogFile(
            fileName: "zafiro-logs-\(timestamp).log",
            contentProvider: {
                box.facade.exportAllLogsText()
            }
        )
    }

    func singleFileExportItem(fileName: String) -> ExportedLogFile {
        let box = facadeBox
        return ExportedLogFile(
            fileName: fileName,
            contentProvider: {
                box.facade.readLogText(fileName: fileName) ?? ""
            }
        )
    }

    private func reloadFiles() {
        let box = facadeBox
        reloadFilesTask?.cancel()
        reloadFilesTask = Task { [weak self] in
            let files = await Task.detached(priority: .userInitiated) {
                Self.loadLogFilesSnapshot(from: box)
            }.value
            guard !Task.isCancelled else { return }
            self?.state.files = files
        }
    }

    private func loadDetail(fileName: String) {
        let box = facadeBox
        loadDetailTask?.cancel()
        clearCopiedTask?.cancel()
        state.selectedFileName = fileName
        state.selectedFileContent = nil
        state.isDetailTruncated = false
        state.isLoadingDetail = true
        state.copiedBannerVisible = false

        loadDetailTask = Task { [weak self] in
            let loaded = await Task.detached(priority: .userInitiated) {
                Self.loadLogDetailSnapshot(from: box, fileName: fileName)
            }.value
            guard !Task.isCancelled, let self, self.state.selectedFileName == fileName else { return }
            self.state.selectedFileContent = loaded.content
            self.state.isDetailTruncated = loaded.isTruncated
            self.state.isLoadingDetail = false
        }
    }

    private func clearDetailState() {
        loadDetailTask?.cancel()
        loadDetailTask = nil
        clearCopiedTask?.cancel()
        clearCopiedTask = nil
        state.selectedFileName = nil
        state.selectedFileContent = nil
        state.isDetailTruncated = false
        state.isLoadingDetail = false
        state.copiedBannerVisible = false
    }

    private func confirmClearLogs() {
        let box = facadeBox
        state.isClearConfirmationPresented = false
        clearDetailState()
        reloadFilesTask?.cancel()
        reloadFilesTask = Task { [weak self] in
            let files = await Task.detached(priority: .userInitiated) {
                box.facade.clearLogs()
                return Self.loadLogFilesSnapshot(from: box)
            }.value
            guard !Task.isCancelled, let self else { return }
            self.state.files = files
            self.state.feedbackMessageKey = "logs.feedback.cleared"
        }
    }

    private func writeDiagnosticLog() {
        diagnosticCounter += 1
        let platformName: String
        #if os(iOS)
        platformName = "iOS"
        #elseif os(macOS)
        platformName = "macOS"
        #else
        platformName = "Apple"
        #endif

        let marker = ISO8601DateFormatter().string(from: Date())
        let message = "Diagnostic log #\(diagnosticCounter) platform=\(platformName) timestamp=\(marker)"
        let box = facadeBox
        reloadFilesTask?.cancel()
        reloadFilesTask = Task { [weak self] in
            let files = await Task.detached(priority: .userInitiated) {
                box.facade.log(
                    level: .info,
                    tag: "niki914_zafiro_Diagnostic",
                    message: message
                )
                return Self.loadLogFilesSnapshot(from: box)
            }.value
            guard !Task.isCancelled, let self else { return }
            self.state.files = files
            self.state.feedbackMessageKey = "logs.feedback.diagnostic_written"
        }
    }

    private nonisolated static func loadLogFilesSnapshot(from box: LogsFacadeBox) -> [LogFileItem] {
        box.facade.listLogFiles().map { file in
            LogFileItem(
                name: file.name,
                path: file.path,
                sizeBytes: file.sizeBytes,
                modifiedAt: Date(timeIntervalSince1970: TimeInterval(file.modifiedAtMs) / 1000.0)
            )
        }
    }

    private nonisolated static func loadLogDetailSnapshot(
        from box: LogsFacadeBox,
        fileName: String
    ) -> LoadedLogDetail {
        guard let raw = box.facade.readLogText(fileName: fileName) else {
            return LoadedLogDetail(content: nil, isTruncated: false)
        }
        let utf8 = raw.utf8
        guard utf8.count > maxInlinePreviewBytes else {
            return LoadedLogDetail(content: raw, isTruncated: false)
        }
        var start = utf8.index(utf8.endIndex, offsetBy: -maxInlinePreviewBytes)
        while start < utf8.endIndex && start.samePosition(in: raw) == nil {
            start = utf8.index(after: start)
        }
        let alignedStart = start.samePosition(in: raw) ?? raw.endIndex
        let lineStart: String.Index
        if let newlineIndex = raw[alignedStart...].firstIndex(of: "\n") {
            let afterNewline = raw.index(after: newlineIndex)
            lineStart = afterNewline < raw.endIndex ? afterNewline : alignedStart
        } else {
            lineStart = alignedStart
        }
        return LoadedLogDetail(content: String(raw[lineStart...]), isTruncated: true)
    }

    private func copyToPasteboard(_ text: String) {
        #if os(iOS)
        UIPasteboard.general.string = text
        #elseif os(macOS)
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        #endif
    }

    private static let exportFilenameFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyyMMdd-HHmmss"
        return formatter
    }()
}
