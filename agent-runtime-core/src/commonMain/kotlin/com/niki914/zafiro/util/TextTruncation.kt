package com.niki914.zafiro.util

object TextTruncation {
    const val DEFAULT_MAX_LINES = 2000
    const val DEFAULT_MAX_BYTES = 50 * 1024

    data class Truncation(
        val content: String,
        val truncated: Boolean,
        val totalLines: Int,
        val totalBytes: Int,
    )

    fun truncateHead(
        content: String,
        maxLines: Int = DEFAULT_MAX_LINES,
        maxBytes: Int = DEFAULT_MAX_BYTES,
    ): Truncation {
        val lines = content.split("\n")
        val totalBytes = content.encodeToByteArray().size
        if (lines.size <= maxLines && totalBytes <= maxBytes) {
            return Truncation(content, truncated = false, lines.size, totalBytes)
        }
        val kept = mutableListOf<String>()
        var keptBytes = 0
        for ((index, line) in lines.withIndex()) {
            if (kept.size >= maxLines) break
            val lineBytes = line.encodeToByteArray().size + if (index > 0) 1 else 0
            if (keptBytes + lineBytes > maxBytes) break
            kept += line
            keptBytes += lineBytes
        }
        return Truncation(kept.joinToString("\n"), truncated = true, lines.size, totalBytes)
    }
}
