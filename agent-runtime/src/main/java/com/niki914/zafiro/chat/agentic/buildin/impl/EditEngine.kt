package com.niki914.zafiro.chat.agentic.buildin.impl

import java.text.Normalizer

// WHY: 移植 Pi edit-diff 核心（双空间匹配/模糊归一化/校验）；两处有意识分叉——模糊命中整文件按归一化内容写回、全文 LF 写回，不做 Pi 的逐行保真拼接。
internal object EditEngine {

    data class Edit(val oldText: String, val newText: String)

    data class Replacement(val matchIndex: Int, val matchLength: Int, val newText: String)

    data class Applied(
        val baseContent: String,
        val newContent: String,
        val replacements: List<Replacement>,
    )

    class EditFailure(val code: String, message: String) : Exception(message)

    fun normalizeToLF(text: String): String =
        text.replace("\r\n", "\n").replace('\r', '\n')

    fun normalizeForFuzzyMatch(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC)
            .split("\n")
            .joinToString("\n") { it.trimEnd() }
            .replace(Regex("[\u2018\u2019\u201A\u201B]"), "'")
            .replace(Regex("[\u201C\u201D\u201E\u201F]"), "\"")
            .replace(Regex("[\u2010\u2011\u2012\u2013\u2014\u2015\u2212]"), "-")
            .replace(Regex("[\u00A0\u2002-\u200A\u202F\u205F\u3000]"), " ")

    fun apply(normalizedContent: String, rawEdits: List<Edit>, pathLabel: String): Applied {
        val edits = rawEdits.map { Edit(normalizeToLF(it.oldText), normalizeToLF(it.newText)) }
        edits.forEachIndexed { index, edit ->
            if (edit.oldText.isEmpty()) {
                throw EditFailure(
                    "EDIT_EMPTY_OLD_TEXT",
                    if (edits.size == 1) "oldText must not be empty in $pathLabel."
                    else "edits[$index].oldText must not be empty in $pathLabel.",
                )
            }
        }

        val usedFuzzy = edits.any { fuzzyFind(normalizedContent, it.oldText).fuzzy }
        val baseContent = if (usedFuzzy) normalizeForFuzzyMatch(normalizedContent) else normalizedContent

        val matched = mutableListOf<Pair<Int, Replacement>>()
        edits.forEachIndexed { index, edit ->
            val match = fuzzyFind(baseContent, edit.oldText)
            if (!match.found) {
                throw EditFailure(
                    "EDIT_NOT_FOUND",
                    if (edits.size == 1) {
                        "Could not find the exact text in $pathLabel. The old text must match exactly including all whitespace and newlines."
                    } else {
                        "Could not find edits[$index] in $pathLabel. The oldText must match exactly including all whitespace and newlines."
                    },
                )
            }
            val occurrences = countOccurrences(baseContent, edit.oldText)
            if (occurrences > 1) {
                throw EditFailure(
                    "EDIT_DUPLICATE",
                    if (edits.size == 1) {
                        "Found $occurrences occurrences of the text in $pathLabel. The text must be unique. Please provide more context to make it unique."
                    } else {
                        "Found $occurrences occurrences of edits[$index] in $pathLabel. Each oldText must be unique. Please provide more context to make it unique."
                    },
                )
            }
            matched += index to Replacement(match.index, match.length, edit.newText)
        }

        matched.sortBy { it.second.matchIndex }
        for (i in 1 until matched.size) {
            val previous = matched[i - 1]
            val current = matched[i]
            if (previous.second.matchIndex + previous.second.matchLength > current.second.matchIndex) {
                throw EditFailure(
                    "EDIT_OVERLAP",
                    "edits[${previous.first}] and edits[${current.first}] overlap in $pathLabel. Merge them into one edit or target disjoint regions.",
                )
            }
        }

        val replacements = matched.map { it.second }
        var newContent = baseContent
        for (replacement in replacements.asReversed()) {
            newContent = newContent.substring(0, replacement.matchIndex) +
                replacement.newText +
                newContent.substring(replacement.matchIndex + replacement.matchLength)
        }
        if (newContent == baseContent) {
            throw EditFailure(
                "EDIT_NO_CHANGE",
                if (edits.size == 1) {
                    "No changes made to $pathLabel. The replacement produced identical content."
                } else {
                    "No changes made to $pathLabel. The replacements produced identical content."
                },
            )
        }
        return Applied(baseContent, newContent, replacements)
    }

    // WHY: 替换区间已知，直接拼增删行，不做 Myers 行级最小对齐。
    fun displayDiff(applied: Applied, contextLines: Int = 4): String {
        val oldSpans = lineSpans(applied.baseContent)
        val newSpans = lineSpans(applied.newContent)
        val oldLines = linesOf(applied.baseContent)
        val newLines = linesOf(applied.newContent)
        val width = maxOf(oldLines.size, newLines.size).toString().length
        val skipMarker = " ${" ".repeat(width)} ..."

        val output = mutableListOf<String>()
        var oldCursor = 0
        var newCursor = 0
        var oldLineNum = 1
        var newLineNum = 1
        var charDelta = 0

        fun emitContext(fromOld: Int, toOldExclusive: Int) {
            for (i in fromOld until toOldExclusive) {
                output += " ${oldLineNum.toString().padStart(width)} ${oldLines[i]}"
                oldLineNum++
                newLineNum++
                oldCursor++
                newCursor++
            }
        }

        for (replacement in applied.replacements) {
            val (oldStartLine, oldEndLine) = lineRange(oldSpans, replacement.matchIndex, replacement.matchIndex + replacement.matchLength)
            val newStartChar = replacement.matchIndex + charDelta
            val (newStartLine, newEndLine) = lineRange(newSpans, newStartChar, newStartChar + replacement.newText.length)

            val contextFromOld = maxOf(oldCursor, oldStartLine - contextLines)
            if (contextFromOld > oldCursor) {
                if (output.lastOrNull() != skipMarker) output += skipMarker
                val skipped = contextFromOld - oldCursor
                oldLineNum += skipped
                newLineNum += skipped
                oldCursor = contextFromOld
                newCursor = maxOf(newCursor, newStartLine - contextLines)
            }
            emitContext(contextFromOld, oldStartLine)

            for (i in oldStartLine until oldEndLine) {
                output += "-${oldLineNum.toString().padStart(width)} ${oldLines[i]}"
                oldLineNum++
                oldCursor++
            }
            for (i in newStartLine until newEndLine) {
                output += "+${newLineNum.toString().padStart(width)} ${newLines[i]}"
                newLineNum++
                newCursor++
            }
            charDelta += replacement.newText.length - replacement.matchLength
        }

        val tailToOld = minOf(oldLines.size, oldCursor + contextLines)
        emitContext(oldCursor, tailToOld)
        if (oldCursor < oldLines.size && output.lastOrNull() != skipMarker) {
            output += skipMarker
        }
        return output.joinToString("\n")
    }

    private data class Match(val found: Boolean, val index: Int, val length: Int, val fuzzy: Boolean)

    private fun fuzzyFind(content: String, oldText: String): Match {
        val exactIndex = content.indexOf(oldText)
        if (exactIndex >= 0) return Match(true, exactIndex, oldText.length, false)
        val fuzzyContent = normalizeForFuzzyMatch(content)
        val fuzzyOldText = normalizeForFuzzyMatch(oldText)
        if (fuzzyOldText.isEmpty()) return Match(false, -1, 0, false)
        val fuzzyIndex = fuzzyContent.indexOf(fuzzyOldText)
        return if (fuzzyIndex >= 0) {
            Match(true, fuzzyIndex, fuzzyOldText.length, true)
        } else {
            Match(false, -1, 0, false)
        }
    }

    private fun countOccurrences(content: String, oldText: String): Int {
        val fuzzyOldText = normalizeForFuzzyMatch(oldText)
        if (fuzzyOldText.isEmpty()) return 0
        return normalizeForFuzzyMatch(content).split(fuzzyOldText).size - 1
    }

    private fun linesOf(content: String): List<String> {
        if (content.isEmpty()) return emptyList()
        val lines = content.split("\n")
        return if (content.endsWith("\n")) lines.dropLast(1) else lines
    }

    private fun lineSpans(content: String): List<Pair<Int, Int>> {
        if (content.isEmpty()) return emptyList()
        val spans = mutableListOf<Pair<Int, Int>>()
        var start = 0
        while (start < content.length) {
            val newline = content.indexOf('\n', start)
            val end = if (newline == -1) content.length else newline + 1
            spans += start to end
            start = end
        }
        return spans
    }

    private fun lineRange(spans: List<Pair<Int, Int>>, startChar: Int, endCharExclusive: Int): Pair<Int, Int> {
        if (spans.isEmpty()) return 0 to 0
        fun lineOf(position: Int): Int {
            val index = spans.indexOfFirst { position < it.second }
            return if (index >= 0) index else spans.size - 1
        }
        val first = lineOf(startChar)
        if (endCharExclusive <= startChar) return first to first
        return first to (lineOf(endCharExclusive - 1) + 1)
    }
}
