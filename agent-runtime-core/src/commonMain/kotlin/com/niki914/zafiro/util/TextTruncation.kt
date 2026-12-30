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

    fun truncateTail(
        content: String,
        maxLines: Int = DEFAULT_MAX_LINES,
        maxBytes: Int = DEFAULT_MAX_BYTES,
    ): Truncation {
        val lines = content.split("\n")
        val totalBytes = content.encodeToByteArray().size
        if (lines.size <= maxLines && totalBytes <= maxBytes) {
            return Truncation(content, truncated = false, lines.size, totalBytes)
        }
        val kept = ArrayDeque<String>()
        var keptBytes = 0
        for (index in lines.indices.reversed()) {
            if (kept.size >= maxLines) break
            val lineBytes =
                lines[index].encodeToByteArray().size + if (kept.isNotEmpty()) 1 else 0
            if (keptBytes + lineBytes > maxBytes) {
                // WHY: when a single line exceeds maxBytes, keep its UTF-8-safe tail.
                if (kept.isEmpty()) {
                    val partial = takeLastUtf8(lines[index], maxBytes)
                    kept.addFirst(partial)
                    keptBytes = partial.encodeToByteArray().size
                }
                break
            }
            kept.addFirst(lines[index])
            keptBytes += lineBytes
        }
        return Truncation(kept.joinToString("\n"), truncated = true, lines.size, totalBytes)
    }

    fun formatTruncatedTail(
        fullContent: String,
        maxLines: Int = DEFAULT_MAX_LINES,
        maxBytes: Int = DEFAULT_MAX_BYTES,
        exportFullOutput: ((String) -> String?)? = null,
    ): String {
        val truncation = truncateTail(fullContent, maxLines = maxLines, maxBytes = maxBytes)
        if (!truncation.truncated) return fullContent
        val exportPath = exportFullOutput?.invoke(fullContent)
        return buildString {
            append(truncation.content)
            append("\n\n[Output truncated: showing last ")
            append(truncation.content.count { it == '\n' })
            append(" of ")
            append(truncation.totalLines)
            append(" lines]")
            if (exportPath != null) {
                append("\n[Full output: ")
                append(exportPath)
                append("]")
            }
        }
    }

    private fun takeLastUtf8(text: String, maxBytes: Int): String {
        val bytes = text.encodeToByteArray()
        if (bytes.size <= maxBytes) return text
        var start = bytes.size - maxBytes
        while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) start++
        return bytes.decodeToString(startIndex = start, endIndex = bytes.size)
    }
}
