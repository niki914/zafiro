import SwiftUI

struct HomeTitleConfigChip: View {
    let titleText: String
    let hasConfigs: Bool
    let onTap: () -> Void

    init(
        titleText: String,
        hasConfigs: Bool,
        onTap: @escaping () -> Void
    ) {
        self.titleText = titleText
        self.hasConfigs = hasConfigs
        self.onTap = onTap
    }

    var body: some View {
        if hasConfigs {
            Button(action: onTap) {
                HStack(spacing: 4) {
                    Text(titleText)
                        .font(.headline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                        .truncationMode(.tail)

                    Image(systemName: "chevron.down")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text("chat.model_sheet.title"))
            .accessibilityValue(Text(titleText))
        } else {
            Text(titleText)
                .font(.headline.weight(.semibold))
                .foregroundStyle(.primary)
                .lineLimit(1)
                .truncationMode(.tail)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
        }
    }
}

#Preview("Without Configs") {
    HomeTitleConfigChip(
        titleText: "Zafiro",
        hasConfigs: false,
        onTap: {}
    )
    .padding()
}

#Preview("With Active Config") {
    HomeTitleConfigChip(
        titleText: "OpenAI",
        hasConfigs: true,
        onTap: {}
    )
    .padding()
}
