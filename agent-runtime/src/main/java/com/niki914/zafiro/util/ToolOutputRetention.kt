package com.niki914.zafiro.util

import com.niki914.logging.Logger
import java.io.File

// WHY: non-positive limits disable that dimension; prunes by age first, then oldest lastModified.
object ToolOutputRetention {

    private const val LOG_TAG = "niki914_zafiro_ToolOutputRetention"

    const val DEFAULT_MAX_FILES = 200

    const val DEFAULT_MAX_BYTES = 256L * 1024 * 1024

    const val DEFAULT_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

    data class Result(
        val deletedFiles: Int,
        val freedBytes: Long,
    ) {
        val changed: Boolean get() = deletedFiles > 0
    }

    private data class FileItem(
        val file: File,
        val lastModified: Long,
        val length: Long,
    )

    fun prune(
        dir: File?,
        maxFiles: Int = DEFAULT_MAX_FILES,
        maxBytes: Long = DEFAULT_MAX_BYTES,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        nowMs: Long = System.currentTimeMillis(),
    ): Result {
        if (dir == null || !dir.isDirectory) return Result(0, 0)
        val all = dir.listFiles() ?: return Result(0, 0)
        val candidates = all.filter { it.isFile }
        if (candidates.isEmpty()) return Result(0, 0)

        val ageLimit = if (maxAgeMs > 0) maxAgeMs else Long.MAX_VALUE
        val fileLimit = if (maxFiles > 0) maxFiles else Int.MAX_VALUE
        val byteLimit = if (maxBytes > 0) maxBytes else Long.MAX_VALUE

        var deletedFiles = 0
        var freedBytes = 0L

        val survivors = ArrayList<FileItem>(candidates.size)
        for (file in candidates) {
            val lastModified = file.lastModified()
            val size = file.length()
            if (nowMs - lastModified > ageLimit) {
                if (deleteQuietly(file)) {
                    deletedFiles++
                    freedBytes += size
                }
            } else {
                survivors.add(FileItem(file, lastModified, size))
            }
        }

        survivors.sortBy { it.lastModified }
        var remainingFiles = survivors.size
        var remainingBytes = survivors.sumOf { it.length }
        for (item in survivors) {
            if (remainingFiles <= fileLimit && remainingBytes <= byteLimit) break
            if (deleteQuietly(item.file)) {
                deletedFiles++
                freedBytes += item.length
                remainingFiles--
                remainingBytes -= item.length
            }
        }

        if (deletedFiles > 0) {
            Logger.i(
                LOG_TAG,
                "pruned dir=${dir.name} deleted=$deletedFiles freedBytes=$freedBytes " +
                        "remainingFiles=$remainingFiles remainingBytes=$remainingBytes"
            )
        }
        return Result(deletedFiles, freedBytes)
    }

    private fun deleteQuietly(file: File): Boolean {
        if (file.delete()) return true
        if (file.exists()) {
            Logger.w(LOG_TAG, "delete failed name=${file.name} bytes=${file.length()}")
        }
        return false
    }
}
