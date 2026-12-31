package com.niki914.zafiro.apple

import com.niki914.logging.Backend
import com.niki914.logging.FileBackend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import com.niki914.logging.OSLogBackend
import com.niki914.logging.TeeBackend
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readBytes
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.timeIntervalSince1970
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class AppleLogFile(
    val name: String,
    val path: String,
    val sizeBytes: Long,
    val modifiedAtMs: Long,
)

@OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class, ExperimentalTime::class)
class AppleLogsFacade internal constructor(
    val logsDir: String,
    subsystem: String,
    maxBytesPerFile: Long,
    private val maxRetainedFiles: Int,
) {
    private val sequence = AtomicInt(0)

    private val fileBackend = FileBackend(maxBytes = maxBytesPerFile, nextFile = ::nextLogFilePath)

    internal val backend: Backend = TeeBackend(
        OSLogBackend(subsystem = subsystem),
        fileBackend,
    )

    fun log(level: Level, tag: String, message: String) {
        when (level) {
            Level.VERBOSE -> Logger.v(tag, message)
            Level.DEBUG -> Logger.d(tag, message)
            Level.INFO -> Logger.i(tag, message)
            Level.WARN -> Logger.w(tag, message)
            Level.ERROR -> Logger.e(tag, message)
        }
    }

    fun listLogFiles(): List<AppleLogFile> {
        val manager = NSFileManager.defaultManager
        val entries = manager.contentsOfDirectoryAtPath(logsDir, error = null) ?: return emptyList()
        return entries.mapNotNull { raw ->
            val name = raw as? String ?: return@mapNotNull null
            if (!name.endsWith(LOG_EXTENSION)) return@mapNotNull null
            val fullPath = "$logsDir/$name"
            val attrs = manager.attributesOfItemAtPath(fullPath, error = null) ?: return@mapNotNull null
            if (attrs[NSFileType] != NSFileTypeRegular) return@mapNotNull null
            val sizeBytes = (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
            val modifiedAtMs = (attrs[NSFileModificationDate] as? NSDate)
                ?.timeIntervalSince1970
                ?.times(1000.0)
                ?.toLong()
                ?: 0L
            AppleLogFile(
                name = name,
                path = fullPath,
                sizeBytes = sizeBytes,
                modifiedAtMs = modifiedAtMs,
            )
        }.sortedWith(
            compareByDescending<AppleLogFile> { it.modifiedAtMs }
                .thenByDescending { it.name }
        )
    }

    fun readLogText(fileName: String): String? {
        if (!isSafeLogFileName(fileName)) return null
        val fullPath = "$logsDir/$fileName"
        val manager = NSFileManager.defaultManager
        if (!manager.fileExistsAtPath(fullPath)) return null
        val data = manager.contentsAtPath(fullPath) ?: return null
        val length = data.length.toInt()
        if (length == 0) return ""
        return data.bytes?.readBytes(length)?.decodeToString()
    }

    fun exportAllLogsText(): String {
        val ordered = listLogFiles().sortedWith(
            compareBy<AppleLogFile> { it.modifiedAtMs }
                .thenBy { it.name }
        )
        if (ordered.isEmpty()) return ""
        return buildString {
            ordered.forEachIndexed { index, file ->
                if (index > 0) append('\n')
                append("=== ").append(file.name).append(" ===\n")
                append(readLogText(file.name).orEmpty())
            }
        }
    }

    fun clearLogs() {
        val manager = NSFileManager.defaultManager
        listLogFiles().forEach { file ->
            manager.removeItemAtPath(file.path, error = null)
        }
        // WHY: close the cached FILE* after unlinking so subsequent logs open a new visible file instead of writing into a deleted inode.
        fileBackend.close()
    }

    internal fun close() {
        fileBackend.close()
    }

    private fun nextLogFilePath(): String {
        val manager = NSFileManager.defaultManager
        manager.createDirectoryAtPath(logsDir, true, null, null)
        pruneExcessLogs()
        val nowMs = Clock.System.now().toEpochMilliseconds()
        val seq = sequence.fetchAndAdd(1)
        val seqPadded = seq.toString().padStart(4, '0')
        return "$logsDir/zafiro-$nowMs-$seqPadded$LOG_EXTENSION"
    }

    private fun pruneExcessLogs() {
        if (maxRetainedFiles <= 0) return
        val existing = listLogFiles()
        // WHY: keep (maxRetainedFiles - 1) prior files so creating the next file stays within the cap.
        val dropCount = existing.size - (maxRetainedFiles - 1)
        if (dropCount <= 0) return
        val manager = NSFileManager.defaultManager
        existing.takeLast(dropCount).forEach { file ->
            manager.removeItemAtPath(file.path, error = null)
        }
    }

    private fun isSafeLogFileName(fileName: String): Boolean {
        if (fileName.isBlank()) return false
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) return false
        return fileName.endsWith(LOG_EXTENSION)
    }

    private companion object {
        const val LOG_EXTENSION = ".log"
    }
}
