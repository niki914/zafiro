import SwiftUI

struct ImageLightboxSheet: View {
    let attachment: ChatImageAttachment
    let onClose: () -> Void

    @State private var scale: CGFloat = 1.0
    @State private var lastScale: CGFloat = 1.0
    @State private var offset: CGSize = .zero
    @State private var lastOffset: CGSize = .zero
    @State private var shareableURL: URL?

    var body: some View {
        NavigationStack {
            GeometryReader { proxy in
                ZStack {
                    Color.black
                        .ignoresSafeArea()

                    AttachmentAsyncImage(
                        pathOrUri: attachment.path,
                        maxPixelSize: 2048,
                        contentMode: .fit
                    )
                    .frame(width: proxy.size.width, height: proxy.size.height)
                    .scaleEffect(scale)
                    .offset(offset)
                    .gesture(zoomGesture)
                    .simultaneousGesture(panGesture(in: proxy.size), isEnabled: scale > 1.01)
                    .onTapGesture(count: 2) {
                        withAnimation(.snappy(duration: 0.25)) {
                            if scale > 1.01 {
                                resetTransform()
                            } else {
                                scale = 2.5
                                lastScale = 2.5
                            }
                        }
                    }
                }
            }
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.black.opacity(0.6), for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbarColorScheme(.dark, for: .navigationBar)
            #endif
            .toolbar {
                if let shareableURL {
                    ToolbarItem(placement: .cancellationAction) {
                        ShareLink(item: shareableURL) {
                            Label("common.share", systemImage: "square.and.arrow.up")
                        }
                    }
                }

                ToolbarItem(placement: .confirmationAction) {
                    Button("common.close") {
                        onClose()
                    }
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 520, minHeight: 420)
        #endif
        .task(id: attachment.path) {
            if let url = AttachmentImageLoader.fileURL(from: attachment.path),
               url.isFileURL,
               FileManager.default.fileExists(atPath: url.path) {
                shareableURL = url
            } else {
                shareableURL = nil
            }
        }
    }

    private var zoomGesture: some Gesture {
        MagnifyGesture()
            .onChanged { value in
                let next = lastScale * value.magnification
                scale = min(max(next, 1.0), 5.0)
            }
            .onEnded { _ in
                if scale <= 1.02 {
                    withAnimation(.snappy(duration: 0.2)) {
                        resetTransform()
                    }
                } else {
                    lastScale = scale
                }
            }
    }

    private func panGesture(in size: CGSize) -> some Gesture {
        DragGesture()
            .onChanged { value in
                let maxX = (size.width * (scale - 1)) / 2
                let maxY = (size.height * (scale - 1)) / 2
                let nextX = min(max(lastOffset.width + value.translation.width, -maxX), maxX)
                let nextY = min(max(lastOffset.height + value.translation.height, -maxY), maxY)
                offset = CGSize(width: nextX, height: nextY)
            }
            .onEnded { _ in
                lastOffset = offset
            }
    }

    private func resetTransform() {
        scale = 1.0
        lastScale = 1.0
        offset = .zero
        lastOffset = .zero
    }
}
