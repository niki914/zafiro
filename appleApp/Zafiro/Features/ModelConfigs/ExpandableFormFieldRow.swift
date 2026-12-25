import SwiftUI

enum ModelConfigField: Hashable, Sendable {
    case name
    case proxy
    case apiKey
    case model
    case endpoint
    case headers
    case maxTokens
    case contextWindow
}

struct ExpandableFormFieldRow<Editor: View>: View {
    let field: ModelConfigField
    let titleKey: LocalizedStringKey
    let isLocked: Bool
    let errorMessage: String?
    let isExpanded: Bool
    let isEnabled: Bool
    let onToggle: () -> Void
    @ViewBuilder let editor: () -> Editor

    init(
        field: ModelConfigField,
        titleKey: LocalizedStringKey,
        isLocked: Bool = false,
        errorMessage: String? = nil,
        isExpanded: Bool,
        isEnabled: Bool = true,
        onToggle: @escaping () -> Void,
        @ViewBuilder editor: @escaping () -> Editor
    ) {
        self.field = field
        self.titleKey = titleKey
        self.isLocked = isLocked
        self.errorMessage = errorMessage
        self.isExpanded = isExpanded
        self.isEnabled = isEnabled
        self.onToggle = onToggle
        self.editor = editor
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Button {
                guard isEnabled || isLocked else { return }
                onToggle()
            } label: {
                HStack(spacing: 10) {
                    HStack(spacing: 5) {
                        Text(titleKey)
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        if isLocked {
                            Image(systemName: "lock.fill")
                                .font(.caption2)
                                .foregroundStyle(.tertiary)
                        }
                    }
                    .layoutPriority(1)

                    Spacer(minLength: 8)

                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.tertiary)
                        .rotationEffect(.degrees(isExpanded ? 90 : 0))
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)

            if let errorMessage, !errorMessage.isEmpty {
                Text(errorMessage)
                    .font(.caption)
                    .foregroundStyle(.red)
            }

            if isExpanded {
                editor()
                    .padding(.top, 2)
                    .transition(.opacity.combined(with: .move(edge: .top)))
            }
        }
        .padding(.vertical, 2)
    }
}
