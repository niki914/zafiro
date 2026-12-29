import Foundation
@preconcurrency import ZafiroCore

extension ChatStore {
    func applyDraft(_ draft: Draft, for agentId: ObjectIdentifier) {
        let snapshot = runtime.chat.draftSnapshot(draft: draft)
        let nextImages = snapshot.images.map { item in
            ChatDraftImage(
                id: item.id,
                uri: item.uri,
                path: item.path,
                isPending: item.isPending
            )
        }
        let nextFiles = snapshot.files.enumerated().map { index, file in
            ChatFileAttachment(
                id: "draft_file:\(index):\(file.path)",
                path: file.path
            )
        }
        if draftImages != nextImages {
            draftImages = nextImages
        }
        if draftFiles != nextFiles {
            draftFiles = nextFiles
        }
        let activePending = Set(nextImages.compactMap { $0.isPending ? $0.uri : nil })
        var observed = observedPendingURIs[agentId] ?? []
        observed.formUnion(activePending)
        observedPendingURIs[agentId] = observed
        pruneStagedTempFiles(for: agentId, keepingPendingURIs: activePending)
    }

    func attachImageData(_ data: Data, fileExtension: String) async {
        guard !data.isEmpty, !isShutDown else { return }
        let targetAgent = activeAgent
        let targetAgentId = currentBoundAgentId ?? ObjectIdentifier(targetAgent as AnyObject)
        let stagingDir = tempAttachmentsDir
        let sanitizedExtension = Self.sanitizedFileExtension(fileExtension)
        let maxBytes = Self.maxAttachmentBytes

        let result: StagingResult = await Task.detached(priority: .userInitiated) {
            let payloadData: Data
            let outputExtension: String
            if data.count > maxBytes {
                guard let downsampled = AttachmentImageLoader.downsampleToJpegData(
                    from: data,
                    maxPixelSize: 1600,
                    quality: 0.80
                ) else {
                    return .invalidImage
                }
                guard downsampled.count <= maxBytes else {
                    return .tooLarge
                }
                payloadData = downsampled
                outputExtension = "jpg"
            } else {
                payloadData = data
                outputExtension = sanitizedExtension
            }

            do {
                try FileManager.default.createDirectory(
                    at: stagingDir,
                    withIntermediateDirectories: true
                )
                let fileURL = stagingDir.appendingPathComponent("\(UUID().uuidString).\(outputExtension)")
                try payloadData.write(to: fileURL, options: .atomic)
                return .staged(fileURL)
            } catch {
                return .writeFailed
            }
        }.value

        let writtenURL: URL
        switch result {
        case .staged(let url):
            writtenURL = url
        case .tooLarge:
            logWarn("attachImageData rejected image exceeding \(maxBytes) bytes even after downsampling")
            alertTitleKey = "chat.attach.error.title"
            alertMessageKey = "chat.attach.error.too_large"
            return
        case .invalidImage:
            logWarn("attachImageData rejected undecodable oversized image data")
            alertTitleKey = "chat.attach.error.title"
            alertMessageKey = "chat.attach.error.invalid_image"
            return
        case .writeFailed:
            logWarn("attachImageData failed to write staged attachment file")
            alertTitleKey = "chat.attach.error.title"
            alertMessageKey = "chat.attach.error.failed"
            return
        }

        guard !isShutDown,
              !Task.isCancelled,
              (currentBoundAgentId ?? ObjectIdentifier(activeAgent as AnyObject)) == targetAgentId
        else {
            Self.deleteFilesInBackground([writtenURL])
            return
        }

        let uri = writtenURL.path
        stagedTempFiles[uri] = StagedTempFile(url: writtenURL, agentId: targetAgentId)
        var observed = observedPendingURIs[targetAgentId] ?? []
        observed.insert(uri)
        observedPendingURIs[targetAgentId] = observed
        runtime.chat.attachPendingImage(agent: targetAgent, uri: uri)
        applyDraft(targetAgent.draft.value, for: targetAgentId)
    }

    func removeDraftImage(_ key: String) {
        guard !key.isEmpty else { return }
        runtime.chat.removeDraftImage(agent: activeAgent, key: key)
    }

    func clearDraftAttachments() {
        let targetAgent = activeAgent
        let targetAgentId = currentBoundAgentId ?? ObjectIdentifier(targetAgent as AnyObject)
        runtime.chat.clearDraftAttachments(agent: targetAgent)
        draftImages = []
        draftFiles = []
        clearStagedTempFiles(for: targetAgentId)
    }

    func pruneStagedTempFiles(for agentId: ObjectIdentifier, keepingPendingURIs activePending: Set<String>) {
        guard var observed = observedPendingURIs[agentId] else { return }
        var toDelete: [URL] = []
        for (uri, entry) in stagedTempFiles
        where entry.agentId == agentId && !activePending.contains(uri) && observed.contains(uri) {
            toDelete.append(entry.url)
            stagedTempFiles.removeValue(forKey: uri)
            observed.remove(uri)
        }
        observedPendingURIs[agentId] = observed.isEmpty ? nil : observed
        guard !toDelete.isEmpty else { return }
        Self.deleteFilesInBackground(toDelete)
    }

    func clearStagedTempFiles(for agentId: ObjectIdentifier) {
        var toDelete: [URL] = []
        for (uri, entry) in stagedTempFiles where entry.agentId == agentId {
            toDelete.append(entry.url)
            stagedTempFiles.removeValue(forKey: uri)
        }
        observedPendingURIs.removeValue(forKey: agentId)
        guard !toDelete.isEmpty else { return }
        Self.deleteFilesInBackground(toDelete)
    }

    func cleanupAllStagedTempFiles() {
        let tracked = stagedTempFiles.values.map(\.url)
        stagedTempFiles.removeAll()
        observedPendingURIs.removeAll()
        let dir = tempAttachmentsDir
        Task.detached(priority: .utility) {
            let fm = FileManager.default
            for url in tracked {
                try? fm.removeItem(at: url)
            }
            if let contents = try? fm.contentsOfDirectory(at: dir, includingPropertiesForKeys: nil) {
                for url in contents {
                    try? fm.removeItem(at: url)
                }
            }
        }
    }

    static func deleteFilesInBackground(_ urls: [URL]) {
        guard !urls.isEmpty else { return }
        Task.detached(priority: .utility) {
            let fm = FileManager.default
            for url in urls {
                try? fm.removeItem(at: url)
            }
        }
    }

    static func sanitizedFileExtension(_ raw: String) -> String {
        let cleaned = raw
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
            .trimmingCharacters(in: CharacterSet(charactersIn: "."))
            .filter { $0.isASCII && ($0.isLetter || $0.isNumber) }
        return cleaned.isEmpty ? "jpg" : String(cleaned.prefix(8))
    }
}
