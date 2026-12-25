import Foundation
import SwiftUI
@preconcurrency import ZafiroCore

enum ConversationRunState: Equatable, Hashable, Sendable {
    case idle
    case running
    case waitingApproval
    case unreadCompleted
}

enum ConversationOrigin: Equatable, Hashable, Sendable {
    case fork
    case rewind
}

struct ConversationPinnedItem: Equatable, Hashable, Sendable {
    let id: String
    let pinnedAt: Int64

    init(id: String, pinnedAt: Int64) {
        self.id = id
        self.pinnedAt = pinnedAt
    }

    init(pinned: PinnedConversation) {
        self.id = pinned.id
        self.pinnedAt = pinned.pinnedAt
    }
}

struct ConversationListItem: Identifiable, Equatable, Hashable, Sendable {
    let id: String
    let rootId: String
    let rawTitle: String
    let cleanTitle: String
    let origin: ConversationOrigin?
    let lastMessagePreview: String
    let strippedPreview: String
    let createdAt: Int64
    let updatedAt: Int64
    let turnCount: Int
    let hasUnread: Bool

    init(
        id: String,
        rootId: String,
        rawTitle: String,
        cleanTitle: String,
        origin: ConversationOrigin?,
        lastMessagePreview: String,
        strippedPreview: String,
        createdAt: Int64,
        updatedAt: Int64,
        turnCount: Int,
        hasUnread: Bool
    ) {
        self.id = id
        self.rootId = rootId
        self.rawTitle = rawTitle
        self.cleanTitle = cleanTitle
        self.origin = origin
        self.lastMessagePreview = lastMessagePreview
        self.strippedPreview = strippedPreview
        self.createdAt = createdAt
        self.updatedAt = updatedAt
        self.turnCount = turnCount
        self.hasUnread = hasUnread
    }

    init(summary: ConversationSummary) {
        let parsed = LegacyTitlePrefix.shared.parse(rawTitle: summary.title)
        let mappedOrigin: ConversationOrigin?
        switch parsed.originKind {
        case .fork:
            mappedOrigin = .fork
        case .rewind:
            mappedOrigin = .rewind
        case .regenerate, .none:
            mappedOrigin = nil
        }

        let resolvedRootId = summary.rootId.isEmpty ? summary.id : summary.rootId

        self.id = summary.id
        self.rootId = resolvedRootId
        self.rawTitle = summary.title
        self.cleanTitle = parsed.cleanTitle
        self.origin = mappedOrigin
        self.lastMessagePreview = summary.lastMessagePreview
        self.strippedPreview = PreviewMarkers.shared.strip(text: summary.lastMessagePreview)
        self.createdAt = summary.createdAt
        self.updatedAt = summary.updatedAt
        self.turnCount = Int(summary.turnCount)
        self.hasUnread = summary.hasUnread
    }
}

struct ConversationSearchHit: Identifiable, Equatable, Hashable, Sendable {
    let item: ConversationListItem
    let matchedSnippet: String?
    let matchedInTitle: Bool
    let matchedInBody: Bool

    var id: String { item.id }

    init(
        item: ConversationListItem,
        matchedSnippet: String?,
        matchedInTitle: Bool,
        matchedInBody: Bool
    ) {
        self.item = item
        self.matchedSnippet = matchedSnippet
        self.matchedInTitle = matchedInTitle
        self.matchedInBody = matchedInBody
    }

    init(result: ConversationSearchResult) {
        self.item = ConversationListItem(summary: result.summary)
        self.matchedSnippet = result.matchedSnippet
        self.matchedInTitle = result.matchedInTitle
        self.matchedInBody = result.matchedInBody
    }
}

enum ConversationTimelineBucket: String, CaseIterable, Identifiable, Hashable, Sendable {
    case pinned
    case today
    case thisWeek
    case thisMonth
    case older

    var id: String { rawValue }

    var titleKey: LocalizedStringKey {
        switch self {
        case .pinned:
            return "conversations.bucket.pinned"
        case .today:
            return "conversations.bucket.today"
        case .thisWeek:
            return "conversations.bucket.this_week"
        case .thisMonth:
            return "conversations.bucket.this_month"
        case .older:
            return "conversations.bucket.older"
        }
    }

    var showsLeadingPinIcon: Bool {
        self == .pinned
    }
}

struct ConversationRowEntry: Identifiable, Equatable, Hashable, Sendable {
    let bucket: ConversationTimelineBucket
    let item: ConversationListItem

    var id: String {
        "\(bucket.rawValue)_\(item.id)"
    }
}

struct ConversationTimelineSection: Identifiable, Equatable, Sendable {
    let bucket: ConversationTimelineBucket
    let entries: [ConversationRowEntry]

    var id: ConversationTimelineBucket { bucket }
}

enum ConversationTimelineGrouping {
    static func group(
        conversations: [ConversationListItem],
        pinned: [ConversationPinnedItem],
        now: Date = Date(),
        calendar: Calendar = .current
    ) -> [ConversationTimelineSection] {
        guard !conversations.isEmpty else { return [] }

        var pinnedAtById: [String: Int64] = [:]
        pinnedAtById.reserveCapacity(pinned.count)
        for entry in pinned {
            pinnedAtById[entry.id] = entry.pinnedAt
        }

        let pinnedItems: [ConversationListItem] = conversations
            .compactMap { item -> (ConversationListItem, Int64)? in
                guard let pinnedAt = pinnedAtById[item.rootId] ?? pinnedAtById[item.id] else {
                    return nil
                }
                return (item, max(pinnedAt, item.updatedAt))
            }
            .sorted { $0.1 > $1.1 }
            .map(\.0)

        let weekStartMillis = mondayStartOfWeekMillis(for: now, calendar: calendar)
        var byBucket: [ConversationTimelineBucket: [ConversationListItem]] = [:]
        for item in conversations {
            let bucket = bucketOf(
                updatedAtMillis: item.updatedAt,
                now: now,
                weekStartMillis: weekStartMillis,
                calendar: calendar
            )
            byBucket[bucket, default: []].append(item)
        }

        var sections: [ConversationTimelineSection] = []
        if !pinnedItems.isEmpty {
            sections.append(
                ConversationTimelineSection(
                    bucket: .pinned,
                    entries: pinnedItems.map { ConversationRowEntry(bucket: .pinned, item: $0) }
                )
            )
        }

        for bucket in ConversationTimelineBucket.allCases where bucket != .pinned {
            if let bucketItems = byBucket[bucket], !bucketItems.isEmpty {
                sections.append(
                    ConversationTimelineSection(
                        bucket: bucket,
                        entries: bucketItems.map { ConversationRowEntry(bucket: bucket, item: $0) }
                    )
                )
            }
        }
        return sections
    }

    private static func bucketOf(
        updatedAtMillis: Int64,
        now: Date,
        weekStartMillis: Int64,
        calendar: Calendar
    ) -> ConversationTimelineBucket {
        guard updatedAtMillis > 0 else { return .older }
        let date = Date(timeIntervalSince1970: TimeInterval(updatedAtMillis) / 1000.0)
        if calendar.isDate(date, inSameDayAs: now) {
            return .today
        }
        if updatedAtMillis >= weekStartMillis {
            return .thisWeek
        }
        let nowComponents = calendar.dateComponents([.year, .month], from: now)
        let dateComponents = calendar.dateComponents([.year, .month], from: date)
        if nowComponents.year == dateComponents.year && nowComponents.month == dateComponents.month {
            return .thisMonth
        }
        return .older
    }

    private static func mondayStartOfWeekMillis(for now: Date, calendar: Calendar) -> Int64 {
        let startOfToday = calendar.startOfDay(for: now)
        // Sunday = 1, Monday = 2 ... Saturday = 7; (weekday + 5) % 7 yields days since Monday.
        let weekday = calendar.component(.weekday, from: startOfToday)
        let daysSinceMonday = (weekday + 5) % 7
        let weekStart = calendar.date(byAdding: .day, value: -daysSinceMonday, to: startOfToday) ?? startOfToday
        return Int64(weekStart.timeIntervalSince1970 * 1000.0)
    }
}
