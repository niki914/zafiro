package com.niki914.zafiro.api.text

import com.niki914.zafiro.api.text.TurnTextComposer.cutLeadingBlocks


// WHY: tagged blocks must precede untagged transient notices because cutLeadingBlocks stops at the first non-tag line.
object TurnTextComposer {

    const val TAG_PREFIX = "zfr-"

    data class Block(val tag: String, val body: String)

    data class Cut(val text: String, val blocks: List<Block>)

    fun wrapBlock(tag: String, body: String): String =
        "<$TAG_PREFIX$tag>\n$body\n</$TAG_PREFIX$tag>"

    fun cutLeadingBlocks(text: String): Cut {
        if (text.isEmpty()) return Cut(text, emptyList())
        val lines = text.split('\n')
        val blocks = mutableListOf<Block>()
        var index = 0
        while (index < lines.size) {
            val tag = openTagOrNull(lines[index]) ?: break
            val close = "</$TAG_PREFIX$tag>"
            val closeIndex =
                (index + 1 until lines.size).firstOrNull { lines[it] == close } ?: break
            blocks += Block(
                tag = tag,
                body = lines.subList(index + 1, closeIndex).joinToString("\n")
            )
            index = closeIndex + 1
            // WHY: consumes the blank separator line added between injected blocks and user text.
            if (index < lines.size && lines[index].isBlank()) index++
        }
        if (blocks.isEmpty()) return Cut(text, emptyList())
        return Cut(lines.subList(index, lines.size).joinToString("\n"), blocks)
    }

    private fun openTagOrNull(line: String): String? {
        if (!line.startsWith("<$TAG_PREFIX") || !line.endsWith(">")) return null
        val tag = line.substring(TAG_PREFIX.length + 1, line.length - 1)
        if (tag.isEmpty() || !tag.all(::isTagChar)) return null
        return tag
    }

    private fun isTagChar(char: Char): Boolean =
        char.isLetterOrDigit() || char == '-' || char == '_'
}
