import SwiftUI

enum ZafiroBottomSheetDetent {
    case fitted(minHeight: CGFloat = 220)
    case largeOnly
}

struct ZafiroBottomSheet<Content: View>: View {
    private let titleKey: LocalizedStringKey
    private let detent: ZafiroBottomSheetDetent
    private let macMinWidth: CGFloat?
    private let macMinHeight: CGFloat?
    private let content: Content

    @State private var measuredHeight: CGFloat

    init(
        titleKey: LocalizedStringKey,
        detent: ZafiroBottomSheetDetent,
        macMinWidth: CGFloat? = nil,
        macMinHeight: CGFloat? = nil,
        @ViewBuilder content: () -> Content
    ) {
        self.titleKey = titleKey
        self.detent = detent
        self.macMinWidth = macMinWidth
        self.macMinHeight = macMinHeight
        self.content = content()
        switch detent {
        case .fitted(let minHeight):
            self._measuredHeight = State(initialValue: minHeight)
        case .largeOnly:
            self._measuredHeight = State(initialValue: 0)
        }
    }

    var body: some View {
        switch detent {
        case .fitted(let minHeight):
            fittedBody(minHeight: minHeight)
        case .largeOnly:
            largeOnlyBody
        }
    }

    private var titleHeader: some View {
        Text(titleKey)
            .font(.headline.weight(.semibold))
            .foregroundStyle(.primary)
            .padding(.horizontal, 24)
            .padding(.top, 28)
            .padding(.bottom, 14)
    }

    private func fittedBody(minHeight: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            titleHeader
            content
        }
        .fixedSize(horizontal: false, vertical: true)
        #if os(macOS)
        .frame(width: macMinWidth, alignment: .leading)
        #else
        .frame(maxWidth: .infinity, alignment: .leading)
        #endif
        .onGeometryChange(for: CGFloat.self) { proxy in
            ceil(proxy.size.height)
        } action: { _, newHeight in
            guard newHeight > 0, abs(newHeight - measuredHeight) > 1 else { return }
            measuredHeight = newHeight
        }
        #if os(iOS)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        #endif
        .presentationDetents([.height(max(minHeight, measuredHeight + 16))])
        .presentationDragIndicator(.visible)
    }

    private var largeOnlyBody: some View {
        VStack(alignment: .leading, spacing: 0) {
            titleHeader
            content
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        #if os(macOS)
        .frame(minWidth: macMinWidth, minHeight: macMinHeight)
        #endif
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
    }
}
