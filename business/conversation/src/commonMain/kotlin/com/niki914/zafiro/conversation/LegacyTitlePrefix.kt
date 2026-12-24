package com.niki914.zafiro.conversation

enum class ConversationOriginKind {
    Regenerate,
    Fork,
    Rewind,
}

data class ParsedConversationTitle(
    val cleanTitle: String,
    val originKind: ConversationOriginKind?,
)

// WHY: schema V4 has no origin_kind column, so list origin icons and legacy localized titles rely on title prefixes isolated here.
object LegacyTitlePrefix {
    private const val FORK_PREFIX = "Fork · "
    private const val REWIND_PREFIX = "Rewind · "

    private val REGENERATE_KEYWORDS = setOf(
        "Regenerate",
        "Regenerated",
        "Regenerar",
        "Regenerado",
        "重新生成",
        "重新產生",
        "再生成",
    )

    private val FORK_KEYWORDS = setOf(
        "Fork",
        "Forked",
        "派生",
        "分支",
        "Ответвление",
    )

    private val REWIND_KEYWORDS = setOf(
        "Rewind",
        "倒回",
        "回退",
        "Откат",
    )

    private val ALL_PREFIX_KEYWORDS = (REGENERATE_KEYWORDS + FORK_KEYWORDS + REWIND_KEYWORDS)
        .sortedByDescending { it.length }
        .joinToString("|") { Regex.escape(it) }

    // WHY: match only middle-dot/colon delimiters so dots in filenames are not treated as prefixes.
    private val PREFIX_REGEX = Regex(
        """^\s*($ALL_PREFIX_KEYWORDS)\s*[·•:：]\s*""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(rawTitle: String): ParsedConversationTitle {
        var remainder = rawTitle.trim()
        var firstKind: ConversationOriginKind? = null

        while (true) {
            val match = PREFIX_REGEX.find(remainder) ?: break
            if (match.range.first != 0) break

            val keyword = match.groupValues[1]
            if (firstKind == null) {
                firstKind = when {
                    REGENERATE_KEYWORDS.any { keyword.equals(it, ignoreCase = true) } ->
                        ConversationOriginKind.Regenerate

                    FORK_KEYWORDS.any { keyword.equals(it, ignoreCase = true) } ->
                        ConversationOriginKind.Fork

                    REWIND_KEYWORDS.any { keyword.equals(it, ignoreCase = true) } ->
                        ConversationOriginKind.Rewind

                    else -> null
                }
            }
            remainder = remainder.substring(match.range.last + 1).trimStart()
        }

        return ParsedConversationTitle(
            cleanTitle = remainder.trim(),
            originKind = firstKind,
        )
    }

    fun sanitize(rawTitle: String): String = parse(rawTitle).cleanTitle

    fun markFork(rawTitle: String): String {
        val clean = sanitize(rawTitle).ifBlank { rawTitle.trim() }
        return "$FORK_PREFIX$clean"
    }

    fun markRewind(rawTitle: String): String {
        val clean = sanitize(rawTitle).ifBlank { rawTitle.trim() }
        return "$REWIND_PREFIX$clean"
    }
}
