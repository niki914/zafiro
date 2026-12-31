import CoreGraphics
import Foundation
import ImageIO
import SwiftUI

@MainActor
final class AttachmentThumbnailCache {
    static let shared = AttachmentThumbnailCache()

    private let cache = NSCache<NSString, CGImageBox>()

    private init() {
        cache.countLimit = 120
        cache.totalCostLimit = 64 * 1024 * 1024
    }

    func image(for key: String) -> CGImage? {
        cache.object(forKey: key as NSString)?.image
    }

    func insert(_ image: CGImage, for key: String) {
        let cost = image.bytesPerRow * image.height
        cache.setObject(CGImageBox(image: image), forKey: key as NSString, cost: cost)
    }
}

private final class CGImageBox: NSObject {
    let image: CGImage

    init(image: CGImage) {
        self.image = image
    }
}

enum AttachmentImageLoader {
    static func fileURL(from pathOrUri: String) -> URL? {
        let trimmed = pathOrUri.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if trimmed.lowercased().hasPrefix("file://") {
            if let url = URL(string: trimmed), url.isFileURL {
                return url
            }
            let stripped = String(trimmed.dropFirst("file://".count))
            return URL(fileURLWithPath: stripped)
        }
        if trimmed.contains("://") {
            return URL(string: trimmed)
        }
        return URL(fileURLWithPath: trimmed)
    }

    static func cacheKey(pathOrUri: String, maxPixelSize: Int) -> String {
        "\(maxPixelSize)|\(pathOrUri)"
    }

    nonisolated static func loadCGImage(pathOrUri: String, maxPixelSize: Int) -> CGImage? {
        guard let url = fileURL(from: pathOrUri), url.isFileURL else { return nil }
        let options: [CFString: Any] = [
            kCGImageSourceShouldCache: false,
        ]
        guard let source = CGImageSourceCreateWithURL(url as CFURL, options as CFDictionary) else {
            return nil
        }
        let thumbOptions: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
        ]
        return CGImageSourceCreateThumbnailAtIndex(source, 0, thumbOptions as CFDictionary)
    }

    nonisolated static func downsampleToJpegData(
        from data: Data,
        maxPixelSize: Int = 1600,
        quality: Double = 0.80
    ) -> Data? {
        let sourceOptions: [CFString: Any] = [
            kCGImageSourceShouldCache: false,
        ]
        guard let source = CGImageSourceCreateWithData(data as CFData, sourceOptions as CFDictionary) else {
            return nil
        }
        let thumbOptions: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceShouldCacheImmediately: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixelSize,
        ]
        guard let cgImage = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbOptions as CFDictionary) else {
            return nil
        }
        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(
            output,
            "public.jpeg" as CFString,
            1,
            nil
        ) else {
            return nil
        }
        let destOptions: [CFString: Any] = [
            kCGImageDestinationLossyCompressionQuality: quality,
        ]
        CGImageDestinationAddImage(destination, cgImage, destOptions as CFDictionary)
        guard CGImageDestinationFinalize(destination) else {
            return nil
        }
        return output as Data
    }

    @MainActor
    static func loadCachedCGImage(pathOrUri: String, maxPixelSize: Int) async -> CGImage? {
        let trimmed = pathOrUri.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let key = cacheKey(pathOrUri: trimmed, maxPixelSize: maxPixelSize)
        if let cached = AttachmentThumbnailCache.shared.image(for: key) {
            return cached
        }
        let loaded = await Task.detached(priority: .userInitiated) {
            loadCGImage(pathOrUri: trimmed, maxPixelSize: maxPixelSize)
        }.value
        if let loaded {
            AttachmentThumbnailCache.shared.insert(loaded, for: key)
        }
        return loaded
    }
}

struct AttachmentAsyncImage: View {
    let pathOrUri: String?
    let maxPixelSize: Int
    var contentMode: ContentMode = .fill
    var onLoadedSize: ((CGSize) -> Void)? = nil

    @State private var cgImage: CGImage?
    @State private var didAttemptLoad = false

    var body: some View {
        Group {
            if let cgImage {
                Image(decorative: cgImage, scale: 1.0)
                    .resizable()
                    .aspectRatio(contentMode: contentMode)
            } else if didAttemptLoad || (pathOrUri?.isEmpty ?? true) {
                ZStack {
                    Color.secondary.opacity(0.14)
                    Image(systemName: "photo")
                        .font(.system(size: 18, weight: .medium))
                        .foregroundStyle(.secondary)
                }
            } else {
                ZStack {
                    Color.secondary.opacity(0.12)
                    ProgressView()
                        .controlSize(.small)
                }
            }
        }
        .task(id: "\(maxPixelSize)|\(pathOrUri ?? "")") {
            let target = pathOrUri?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            guard !target.isEmpty else {
                cgImage = nil
                didAttemptLoad = true
                return
            }
            let key = AttachmentImageLoader.cacheKey(pathOrUri: target, maxPixelSize: maxPixelSize)
            if let cached = AttachmentThumbnailCache.shared.image(for: key) {
                cgImage = cached
                didAttemptLoad = true
                onLoadedSize?(CGSize(width: cached.width, height: cached.height))
                return
            }
            didAttemptLoad = false
            let loaded = await AttachmentImageLoader.loadCachedCGImage(
                pathOrUri: target,
                maxPixelSize: maxPixelSize
            )
            guard !Task.isCancelled else { return }
            cgImage = loaded
            didAttemptLoad = true
            if let loaded {
                onLoadedSize?(CGSize(width: loaded.width, height: loaded.height))
            }
        }
    }
}
