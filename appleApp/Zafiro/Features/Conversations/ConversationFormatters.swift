import Foundation
import SwiftUI
#if os(iOS)
import UIKit
#endif

@MainActor
enum ConversationFormatters {
    private static let sameYearDateFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = .autoupdatingCurrent
        formatter.setLocalizedDateFormatFromTemplate("MMMd")
        return formatter
    }()

    private static let otherYearDateFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = .autoupdatingCurrent
        formatter.setLocalizedDateFormatFromTemplate("yMMMd")
        return formatter
    }()

    static func relativeTime(
        updatedAtMillis: Int64,
        nowMillis: Int64,
        calendar: Calendar = .current
    ) -> String {
        guard updatedAtMillis > 0 else { return "" }
        let diff = max(Int64(0), nowMillis - updatedAtMillis)

        if diff < 60_000 {
            return String(localized: "conversations.time.just_now")
        }
        if diff < 3_600_000 {
            let minutes = max(Int64(1), diff / 60_000)
            return String(localized: "conversations.time.minutes_ago \(minutes)")
        }

        let nowDate = Date(timeIntervalSince1970: TimeInterval(nowMillis) / 1000.0)
        let targetDate = Date(timeIntervalSince1970: TimeInterval(updatedAtMillis) / 1000.0)

        if calendar.isDate(targetDate, inSameDayAs: nowDate) {
            let hours = max(Int64(1), diff / 3_600_000)
            return String(localized: "conversations.time.hours_ago \(hours)")
        }

        if let yesterday = calendar.date(byAdding: .day, value: -1, to: nowDate),
           calendar.isDate(targetDate, inSameDayAs: yesterday) {
            return String(localized: "conversations.time.yesterday")
        }

        let nowYear = calendar.component(.year, from: nowDate)
        let targetYear = calendar.component(.year, from: targetDate)
        if targetYear == nowYear {
            return sameYearDateFormatter.string(from: targetDate)
        }
        return otherYearDateFormatter.string(from: targetDate)
    }
}

enum ConversationSearchHighlighter {
    static func highlightTitle(_ text: String, query: String) -> AttributedString {
        highlight(
            text: text,
            query: query,
            highlightBackground: nil
        )
    }

    static func highlightPreview(_ text: String, query: String) -> AttributedString {
        highlight(
            text: text,
            query: query,
            highlightBackground: Color.accentColor.opacity(0.16)
        )
    }

    private static func highlight(
        text: String,
        query: String,
        highlightBackground: Color?
    ) -> AttributedString {
        let trimmedQuery = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedQuery.isEmpty, !text.isEmpty else {
            return AttributedString(text)
        }

        var attributed = AttributedString(text)
        var searchStart = text.startIndex
        while searchStart < text.endIndex,
              let matchRange = text.range(
                  of: trimmedQuery,
                  options: [.caseInsensitive],
                  range: searchStart..<text.endIndex
              ) {
            if let attrRange = Range(matchRange, in: attributed) {
                attributed[attrRange].foregroundColor = Color.accentColor
                attributed[attrRange].inlinePresentationIntent = .stronglyEmphasized
                if let highlightBackground {
                    attributed[attrRange].backgroundColor = highlightBackground
                }
            }
            searchStart = matchRange.upperBound
        }
        return attributed
    }
}

@MainActor
enum ConversationsHaptics {
    static func selection() {
        #if os(iOS)
        let generator = UISelectionFeedbackGenerator()
        generator.selectionChanged()
        #endif
    }

    static func lightImpact() {
        #if os(iOS)
        let generator = UIImpactFeedbackGenerator(style: .light)
        generator.impactOccurred()
        #endif
    }

    static func warning() {
        #if os(iOS)
        let generator = UINotificationFeedbackGenerator()
        generator.notificationOccurred(.warning)
        #endif
    }
}
