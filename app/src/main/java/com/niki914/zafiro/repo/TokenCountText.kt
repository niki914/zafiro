package com.niki914.zafiro.repo

// WHY: shared by UI validation and gateway parsing; uses multiplyExact so overflow returns null.
internal object TokenCountText {
    private val pattern = Regex("""^(\d+)([kmb])?$""")

    fun parse(text: String): Long? {
        val normalized = text.trim().lowercase().filterNot(Char::isWhitespace)
        val match = pattern.matchEntire(normalized) ?: return null
        val (numberPart, suffix) = match.destructured
        val number = numberPart.toLongOrNull() ?: return null
        val multiplier = when (suffix) {
            "k" -> 1_000L
            "m" -> 1_000_000L
            "b" -> 1_000_000_000L
            else -> 1L
        }
        return runCatching { Math.multiplyExact(number, multiplier) }.getOrNull()
    }
}
