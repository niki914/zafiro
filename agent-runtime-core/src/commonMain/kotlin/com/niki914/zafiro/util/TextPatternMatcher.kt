package com.niki914.zafiro.util

object TextPatternMatcher {
    fun matches(text: String, pattern: String): Boolean = find(text, pattern) != null

    fun find(text: String, pattern: String): String? {
        val trimmed = pattern.trim()
        if (trimmed.isBlank()) {
            return null
        }
        return try {
            Regex(trimmed).find(text)?.value?.takeIf(String::isNotEmpty)
        } catch (_: IllegalArgumentException) {
            trimmed.takeIf { text.contains(it, ignoreCase = true) }
        }
    }

    fun matchesAny(text: String, patterns: List<String>): Boolean {
        return patterns.any { pattern -> matches(text, pattern) }
    }
}
