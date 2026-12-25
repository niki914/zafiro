import SwiftUI

struct TextPreviewSheet: View {
    let target: ChatTextPreviewTarget
    let onCopy: (String) -> Void
    let onClose: () -> Void

    @State private var didCopy: Bool = false
    @State private var copyPulse: Int = 0

    var body: some View {
        NavigationStack {
            ScrollView {
                Text(target.content)
                    .font(.body)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .textSelection(.enabled)
                    .padding(16)
            }
            .navigationTitle(Text(LocalizedStringKey(target.titleKey)))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button {
                        onCopy(target.content)
                        ChatHaptics.impactLight()
                        withAnimation(.snappy(duration: 0.2)) {
                            didCopy = true
                        }
                        copyPulse += 1
                    } label: {
                        Label(
                            didCopy ? "common.copied" : "common.copy",
                            systemImage: didCopy ? "checkmark" : "doc.on.doc"
                        )
                        .contentTransition(.symbolEffect(.replace))
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("common.close") {
                        onClose()
                    }
                }
            }
            .task(id: copyPulse) {
                guard copyPulse > 0 else { return }
                try? await Task.sleep(for: .milliseconds(1500))
                guard !Task.isCancelled else { return }
                withAnimation(.snappy(duration: 0.2)) {
                    didCopy = false
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 460, minHeight: 380)
        #endif
    }
}
