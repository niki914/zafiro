package com.niki914.zafiro.app.trigger

// WHY: check blankness after trimming, but return untrimmed text so paragraph indentation is preserved.
object TextSelectionInput {

    private const val BOM = '\uFEFF'
    private const val ZERO_WIDTH_SPACE = '\u200B'
    private const val ZWNJ = '\u200C'
    private const val ZWJ = '\u200D'
    private const val WORD_JOINER = '\u2060'
    private const val SOFT_HYPHEN = '\u00AD'

    fun parse(rawText: CharSequence?): String? {
        if (rawText == null) return null

        var s = rawText.toString()
        s = s.removePrefix(BOM.toString())
        s = s.replace("\r\n", "\n").replace('\r', '\n')

        if (s.trim().all { it.isWhitespace() || isInvisible(it) }) return null
        return s
    }

    private fun isInvisible(c: Char): Boolean =
        c == ZERO_WIDTH_SPACE || c == ZWNJ || c == ZWJ || c == WORD_JOINER ||
                c == SOFT_HYPHEN || c == BOM ||
                c.category == CharCategory.FORMAT
}
