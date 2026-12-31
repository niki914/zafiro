package com.niki914.zafiro.apple

import com.niki914.logging.Logger
import com.niki914.zafiro.chat.agentic.codemode.CodeModeOutputExporter
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.create
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class, ExperimentalTime::class)
internal class AppleToolOutputExporter(
    private val toolOutputDir: String,
    private val maxFiles: Int = DEFAULT_MAX_FILES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    private val nowMsProvider: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : CodeModeOutputExporter {

    private val fileManager = NSFileManager.defaultManager

    override fun invoke(content: String): String? {
        val normalizedDir = toolOutputDir.trimEnd('/')
        if (normalizedDir.isEmpty()) return null
        if (!fileManager.createDirectoryAtPath(normalizedDir, true, null, null)) {
            Logger.w(LOG_TAG, "tool output dir creation failed path=$normalizedDir")
            return null
        }
        val targetPath = "$normalizedDir/${exportFileName()}"
        val bytes = content.encodeToByteArray()
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.convert())
            }
        }
        if (!data.writeToFile(targetPath, atomically = true)) {
            Logger.w(LOG_TAG, "tool output write failed path=$targetPath")
            return null
        }
        prune(excludePath = targetPath)
        Logger.d(LOG_TAG, "tool output exported bytes=${bytes.size} path=$targetPath")
        return targetPath
    }

    internal fun prune(excludePath: String? = null) {
        val normalizedDir = toolOutputDir.trimEnd('/')
        if (normalizedDir.isEmpty()) return
        val rawNames = fileManager.contentsOfDirectoryAtPath(normalizedDir, null) ?: return
        val nowMs = nowMsProvider()
        val ageLimit = if (maxAgeMs > 0) maxAgeMs else Long.MAX_VALUE
        val fileLimit = if (maxFiles > 0) maxFiles else Int.MAX_VALUE
        val byteLimit = if (maxBytes > 0) maxBytes else Long.MAX_VALUE

        var deletedFiles = 0
        var freedBytes = 0L
        val survivors = ArrayList<FileItem>(rawNames.size)

        for (entry in rawNames) {
            val name = entry as? String ?: continue
            val path = "$normalizedDir/$name"
            val attrs = fileManager.attributesOfItemAtPath(path, null) ?: continue
            if (attrs[NSFileType] as? String != NSFileTypeRegular) continue
            val modifiedMs = (attrs[NSFileModificationDate] as? NSDate)
                ?.timeIntervalSince1970
                ?.let { (it * 1000.0).toLong() }
                ?: 0L
            val size = (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L
            if (path != excludePath && nowMs - modifiedMs > ageLimit) {
                if (fileManager.removeItemAtPath(path, null)) {
                    deletedFiles++
                    freedBytes += size
                }
            } else {
                survivors.add(FileItem(path = path, modifiedMs = modifiedMs, size = size))
            }
        }

        survivors.sortBy { it.modifiedMs }
        var remainingFiles = survivors.size
        var remainingBytes = survivors.sumOf { it.size }
        for (item in survivors) {
            if (remainingFiles <= fileLimit && remainingBytes <= byteLimit) break
            if (item.path == excludePath) continue
            if (fileManager.removeItemAtPath(item.path, null)) {
                deletedFiles++
                freedBytes += item.size
                remainingFiles--
                remainingBytes -= item.size
            }
        }

        if (deletedFiles > 0) {
            Logger.i(
                LOG_TAG,
                "pruned dir=$normalizedDir deleted=$deletedFiles freedBytes=$freedBytes " +
                    "remainingFiles=$remainingFiles remainingBytes=$remainingBytes",
            )
        }
    }

    private fun exportFileName(): String =
        (Random.nextBits(32).toLong() and 0xFFFFFFFFL).toString(16).padStart(8, '0') + ".log"

    private data class FileItem(
        val path: String,
        val modifiedMs: Long,
        val size: Long,
    )

    companion object {
        private const val LOG_TAG = "niki914_zafiro_AppleToolOutputExporter"
        const val DEFAULT_MAX_FILES = 200
        const val DEFAULT_MAX_BYTES = 256L * 1024L * 1024L
        const val DEFAULT_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    }
}
