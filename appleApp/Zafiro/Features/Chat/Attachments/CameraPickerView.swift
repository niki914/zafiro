#if os(iOS)
import SwiftUI
import UIKit

struct CameraPickerView: UIViewControllerRepresentable {
    static var isAvailable: Bool {
        UIImagePickerController.isSourceTypeAvailable(.camera)
    }

    let onCapture: (Data) -> Void
    let onCancel: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onCapture: onCapture, onCancel: onCancel)
    }

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.mediaTypes = ["public.image"]
        picker.allowsEditing = false
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ uiViewController: UIImagePickerController, context: Context) {}

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        private let onCapture: (Data) -> Void
        private let onCancel: () -> Void

        init(
            onCapture: @escaping (Data) -> Void,
            onCancel: @escaping () -> Void
        ) {
            self.onCapture = onCapture
            self.onCancel = onCancel
        }

        func imagePickerController(
            _ picker: UIImagePickerController,
            didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]
        ) {
            guard let image = (info[.editedImage] as? UIImage) ?? (info[.originalImage] as? UIImage) else {
                onCancel()
                return
            }
            let onCapture = self.onCapture
            let onCancel = self.onCancel
            Task { @MainActor in
                let data = await Task.detached(priority: .userInitiated) {
                    Self.normalizedJpegData(from: image)
                }.value
                if let data {
                    onCapture(data)
                } else {
                    onCancel()
                }
            }
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            onCancel()
        }

        private nonisolated static let maxLongEdge: CGFloat = 1600

        private nonisolated static func normalizedJpegData(from image: UIImage) -> Data? {
            let size = image.size
            guard size.width > 0, size.height > 0 else { return nil }
            let pixelWidth = size.width * image.scale
            let pixelHeight = size.height * image.scale
            let longEdge = max(pixelWidth, pixelHeight)
            let ratio = longEdge > maxLongEdge ? (maxLongEdge / longEdge) : 1.0
            let targetSize = CGSize(
                width: max(1, floor(pixelWidth * ratio)),
                height: max(1, floor(pixelHeight * ratio))
            )
            if image.imageOrientation == .up && ratio == 1.0 {
                return image.jpegData(compressionQuality: 0.85)
            }
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1.0
            format.opaque = true
            let renderer = UIGraphicsImageRenderer(size: targetSize, format: format)
            let rendered = renderer.image { _ in
                image.draw(in: CGRect(origin: .zero, size: targetSize))
            }
            return rendered.jpegData(compressionQuality: 0.85)
        }
    }
}
#endif
