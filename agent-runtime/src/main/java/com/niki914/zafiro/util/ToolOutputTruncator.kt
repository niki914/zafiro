package com.niki914.zafiro.util

import com.niki914.logging.Logger
import com.niki914.xposed.api.util.ContextProvider
import java.io.File
import kotlin.random.Random

// WHY: enforces line and UTF-8 byte caps (first hit wins) without splitting multi-byte characters.
object ToolOutputTruncator {

    private const val LOG_TAG = "niki914_zafiro_ToolOutputTruncator"

    const val EXPORT_DIR_NAME = "tool_output"

    fun defaultExportDir(): File? {
        val context = ContextProvider.awaitIfAvailable() ?: return null
        return File(context.filesDir, EXPORT_DIR_NAME)
    }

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
        val totalBytes = content.toByteArray(Charsets.UTF_8).size
        if (lines.size <= maxLines && totalBytes <= maxBytes) {
            return Truncation(content, truncated = false, lines.size, totalBytes)
        }
        val kept = mutableListOf<String>()
        var keptBytes = 0
        for ((index, line) in lines.withIndex()) {
            if (kept.size >= maxLines) break
            val lineBytes = line.toByteArray(Charsets.UTF_8).size + if (index > 0) 1 else 0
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
        val totalBytes = content.toByteArray(Charsets.UTF_8).size
        if (lines.size <= maxLines && totalBytes <= maxBytes) {
            return Truncation(content, truncated = false, lines.size, totalBytes)
        }
        val kept = ArrayDeque<String>()
        var keptBytes = 0
        for (index in lines.indices.reversed()) {
            if (kept.size >= maxLines) break
            val lineBytes =
                lines[index].toByteArray(Charsets.UTF_8).size + if (kept.isNotEmpty()) 1 else 0
            if (keptBytes + lineBytes > maxBytes) {
                // WHY: when a single line exceeds maxBytes, keep its UTF-8-safe tail.
                if (kept.isEmpty()) {
                    val partial = takeLastUtf8(lines[index], maxBytes)
                    kept.addFirst(partial)
                    keptBytes = partial.toByteArray(Charsets.UTF_8).size
                }
                break
            }
            kept.addFirst(lines[index])
            keptBytes += lineBytes
        }
        return Truncation(kept.joinToString("\n"), truncated = true, lines.size, totalBytes)
    }

    private fun takeLastUtf8(text: String, maxBytes: Int): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text
        var start = bytes.size - maxBytes
        while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) start++
        return String(bytes, start, bytes.size - start, Charsets.UTF_8)
    }

    fun filterForAgent(
        fullContent: String,
        existingFile: File? = null,
        exportDir: File? = null,
        maxBytes: Int = DEFAULT_MAX_BYTES,
    ): String {
        val truncation = truncateTail(fullContent, maxBytes = maxBytes)
        if (!truncation.truncated) {
            // WHY: delete the transfer file once consumed when output is not truncated.
            existingFile?.takeIf { it.exists() }?.delete()
            return fullContent
        }
        val exportPath = exportTo(fullContent, existingFile, exportDir)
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

    private fun exportTo(fullContent: String, existingFile: File?, exportDir: File?): String? {
        if (exportDir == null) return null
        return try {
            exportDir.mkdirs()
            ToolOutputRetention.prune(exportDir)
            val target = File(exportDir, exportFileName())
            if (existingFile != null && existingFile.exists()) {
                if (!existingFile.renameTo(target)) {
                    existingFile.copyTo(target, overwrite = true)
                    existingFile.delete()
                }
            } else {
                target.writeText(fullContent, Charsets.UTF_8)
            }
            Logger.d(
                LOG_TAG,
                "tool output exported bytes=${target.length()} path=${target.absolutePath}"
            )
            target.absolutePath
        } catch (e: Exception) {
            // WHY: export failure is non-fatal so the truncated output still reaches the agent.
            Logger.w(LOG_TAG, "tool output export failed: ${e.message}")
            null
        }
    }

    private fun exportFileName(): String =
        (Random.nextBits(32).toLong() and 0xFFFFFFFFL).toString(16).padStart(8, '0') + ".log"
}
