import SwiftUI

struct ConversationsDrawerView: View {
    let onClose: () -> Void

    var body: some View {
        NavigationStack {
            ContentUnavailableView {
                Label("conversations.drawer.empty_title", systemImage: "bubble.left.and.bubble.right")
            } description: {
                Text("conversations.drawer.empty_body")
            }
            .navigationTitle(Text("conversations.drawer.title"))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("common.close") {
                        onClose()
                    }
                }
            }
        }
    }
}
