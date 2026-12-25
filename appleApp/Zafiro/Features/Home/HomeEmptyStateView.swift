import SwiftUI

struct HomeEmptyStateView: View {
    let onContentTap: () -> Void

    init(onContentTap: @escaping () -> Void) {
        self.onContentTap = onContentTap
    }

    var body: some View {
        ZStack {
            Image("ZafiroGem")
                .renderingMode(.template)
                .resizable()
                .scaledToFit()
                .frame(width: 240, height: 240)
                .foregroundStyle(Color.accentColor.opacity(0.22))
                .accessibilityHidden(true)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .contentShape(Rectangle())
        .onTapGesture(perform: onContentTap)
    }
}

#Preview("Home Empty State") {
    HomeEmptyStateView(onContentTap: {})
}
