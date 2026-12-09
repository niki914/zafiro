package com.niki914.zafiro.api.text

import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.text.FilesBlock.FILE_PREFIX
import com.niki914.zafiro.api.text.FilesBlock.FOLDER_PREFIX
import com.niki914.zafiro.api.text.FilesBlock.strip

object FilesBlock {

    const val TAG = "files"

    // WHY: prompt text for the LLM; must remain unlocalized.
    private const val EXPLANATION = "The user attached these paths:"

    private const val BULLET = "- "
    private const val FILE_PREFIX = "file:"
    private const val FOLDER_PREFIX = "folder:"

    fun block(files: List<FileRef>): String? {
        if (files.isEmpty()) return null
        val body = buildString {
            append(EXPLANATION)
            files.forEach { file ->
                val prefix = if (file.path.endsWith('/')) FOLDER_PREFIX else FILE_PREFIX
                append('\n').append(BULLET).append(prefix).append(' ').append(file.path)
            }
        }
        return TurnTextComposer.wrapBlock(TAG, body)
    }

    // WHY: only "- file:" / "- folder:" lines are parsed so the explanation line is ignored.
    fun parse(body: String): List<FileRef> = body.lineSequence()
        .mapNotNull { line ->
            val entry = line
                .takeIf { it.startsWith(BULLET) }
                ?.removePrefix(BULLET)
                ?.trim()
                ?: return@mapNotNull null
            val path = when {
                entry.startsWith(FOLDER_PREFIX) -> entry.removePrefix(FOLDER_PREFIX)
                entry.startsWith(FILE_PREFIX) -> entry.removePrefix(FILE_PREFIX)
                else -> return@mapNotNull null
            }.trim()
            path.takeIf { it.isNotEmpty() }?.let(::FileRef)
        }
        .toList()

    data class Stripped(val text: String, val files: List<FileRef>)

    fun strip(text: String): Stripped {
        val cut = TurnTextComposer.cutLeadingBlocks(text)
        return Stripped(text = cut.text, files = of(cut.blocks))
    }

    fun of(blocks: List<TurnTextComposer.Block>): List<FileRef> =
        blocks.firstOrNull { it.tag == TAG }?.let { parse(it.body) }.orEmpty()
}
