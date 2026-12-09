package com.niki914.zafiro.app.conversation

object SearchSnippetHelper {
    private const val ELLIPSIS = "..."
    private val WHITESPACE_REGEX = Regex("""\s+""")

    // WHY: preserve formatting characters (users search for asterisks) and keep leadingRadius small (5) so matches stay visible before single-line ellipsis.
    fun extractSnippet(
        fullText: String,
        query: String,
        leadingRadius: Int = 5,
        trailingRadius: Int = 18,
    ): String {
        val trimmedQuery = query.trim()
        val cleaned = fullText
            .replace(WHITESPACE_REGEX, " ")
            .trim()

        if (trimmedQuery.isEmpty() || cleaned.isEmpty()) {
            val maxLen = leadingRadius + trailingRadius
            return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen) + ELLIPSIS
        }

        val startIndex = cleaned.indexOf(trimmedQuery, ignoreCase = true)
        if (startIndex < 0) {
            val maxLen = leadingRadius + trailingRadius + trimmedQuery.length
            return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen) + ELLIPSIS
        }

        val endIndex = startIndex + trimmedQuery.length
        val windowStart = (startIndex - leadingRadius).coerceAtLeast(0)
        val windowEnd = (endIndex + trailingRadius).coerceAtMost(cleaned.length)

        val prefix = if (windowStart > 0) ELLIPSIS else ""
        val suffix = if (windowEnd < cleaned.length) ELLIPSIS else ""
        val snippet = cleaned.substring(windowStart, windowEnd)

        return "$prefix$snippet$suffix"
    }

    fun extractSnippet(
        fullText: String,
        query: String,
        radius: Int,
    ): String = extractSnippet(
        fullText = fullText,
        query = query,
        leadingRadius = radius,
        trailingRadius = radius,
    )

    fun findMatchRanges(text: String, query: String): List<IntRange> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty() || text.isEmpty()) return emptyList()

        val ranges = mutableListOf<IntRange>()
        var searchIndex = 0
        while (searchIndex < text.length) {
            val found = text.indexOf(trimmedQuery, searchIndex, ignoreCase = true)
            if (found < 0) break
            ranges.add(found until (found + trimmedQuery.length))
            searchIndex = found + trimmedQuery.length
        }
        return ranges
    }
}
