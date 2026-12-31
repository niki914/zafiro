import SwiftUI

struct ConversationRowView: View {
    let item: ConversationListItem
    let inPinnedSection: Bool
    let isPinned: Bool
    let isActive: Bool
    let isSelecting: Bool
    let isSelected: Bool
    let runState: ConversationRunState
    let searchQuery: String
    let matchedSnippet: String?
    let nowMillis: Int64

    private var isSearching: Bool {
        !searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    private var displayTitle: String {
        item.cleanTitle.isEmpty ? String(localized: "conversations.untitled") : item.cleanTitle
    }

    private var displayPreview: String {
        if isSearching {
            return matchedSnippet ?? item.lastMessagePreview
        }
        return item.strippedPreview
    }

    private var relativeTimeText: String {
        ConversationFormatters.relativeTime(
            updatedAtMillis: item.updatedAt,
            nowMillis: nowMillis
        )
    }

    private var originIconName: String? {
        guard !inPinnedSection, let origin = item.origin else { return nil }
        switch origin {
        case .fork:
            return "arrow.triangle.branch"
        case .rewind:
            return "arrow.uturn.backward"
        }
    }

    private var showPinBadge: Bool {
        isPinned && !inPinnedSection
    }

    var body: some View {
        HStack(spacing: 12) {
            if isSelecting {
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? Color.accentColor : Color.secondary.opacity(0.6))
                    .accessibilityHidden(true)
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack(alignment: .center, spacing: 8) {
                    titleText
                        .font(.body.weight(isActive && !isSelecting ? .semibold : .medium))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    metadataCluster
                }

                if !displayPreview.isEmpty {
                    previewText
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .padding(.vertical, 2)
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    @ViewBuilder
    private var titleText: some View {
        if isSearching {
            Text(ConversationSearchHighlighter.highlightTitle(displayTitle, query: searchQuery))
        } else {
            Text(displayTitle)
        }
    }

    @ViewBuilder
    private var previewText: some View {
        if isSearching {
            Text(ConversationSearchHighlighter.highlightPreview(displayPreview, query: searchQuery))
        } else {
            Text(displayPreview)
        }
    }

    @ViewBuilder
    private var metadataCluster: some View {
        let hasIndicators = runState != .idle || originIconName != nil || showPinBadge || !relativeTimeText.isEmpty
        if hasIndicators {
            HStack(spacing: 4) {
                switch runState {
                case .idle:
                    EmptyView()
                case .running:
                    ProgressView()
                        .controlSize(.mini)
                        .tint(.accentColor)
                        .accessibilityLabel(Text("conversations.status.running"))
                case .waitingApproval:
                    Image(systemName: "bell.fill")
                        .font(.caption2)
                        .foregroundStyle(Color.accentColor)
                        .accessibilityLabel(Text("conversations.status.waiting_approval"))
                case .unreadCompleted:
                    Image(systemName: "bell.fill")
                        .font(.caption2)
                        .foregroundStyle(Color.accentColor)
                        .accessibilityLabel(Text("conversations.status.unread"))
                }

                if let originIconName {
                    Image(systemName: originIconName)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }

                if showPinBadge {
                    Image(systemName: "pin.fill")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .accessibilityHidden(true)
                }

                if !relativeTimeText.isEmpty {
                    Text(relativeTimeText)
                        .font(.caption)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
        }
    }
}

struct TimelineSectionHeaderView: View {
    let bucket: ConversationTimelineBucket
    let isExpanded: Bool
    let onToggle: () -> Void

    var body: some View {
        Button(action: onToggle) {
            HStack(spacing: 6) {
                if bucket.showsLeadingPinIcon {
                    Image(systemName: "pin.fill")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Color.accentColor)
                }

                Text(bucket.titleKey)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(Color.accentColor)
                    .textCase(nil)

                Spacer()

                Image(systemName: "chevron.right")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Color.accentColor.opacity(0.65))
                    .rotationEffect(.degrees(isExpanded ? 90 : 0))
                    .animation(.snappy(duration: 0.22), value: isExpanded)
            }
            .padding(.vertical, 2)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(.isHeader)
    }
}
