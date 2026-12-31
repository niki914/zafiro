import SwiftUI

extension View {
    @ViewBuilder
    func zafiroGlassCard(cornerRadius: CGFloat = 20) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        if #available(iOS 26.0, macOS 26.0, *) {
            self
                .background(.clear, in: shape)
                .glassEffect(.regular, in: shape)
        } else {
            self
                .background(.regularMaterial, in: shape)
                .overlay(shape.strokeBorder(.primary.opacity(0.08), lineWidth: 1))
        }
    }

    @ViewBuilder
    func zafiroGlassCapsule() -> some View {
        if #available(iOS 26.0, macOS 26.0, *) {
            self.glassEffect(.regular, in: .capsule)
        } else {
            self
                .background(.thinMaterial, in: .capsule)
                .overlay(Capsule().strokeBorder(.primary.opacity(0.08), lineWidth: 1))
        }
    }
}
