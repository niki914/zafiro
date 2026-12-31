package com.niki914.logging

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSFileManager
import platform.Foundation.NSLock
import platform.posix.FILE
import platform.posix.SEEK_END
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fseek
import platform.posix.ftell
import platform.posix.fwrite

@OptIn(ExperimentalForeignApi::class)
class FileBackend(
    private val maxBytes: Long,
    private val nextFile: () -> String,
) : Backend {

    private val lock = NSLock()
    private val timeFormat = NSDateFormatter().apply {
        dateFormat = "HH:mm:ss.SSS"
    }

    private var stream: CPointer<FILE>? = null
    private var written = 0L

    override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) {
        lock.lock()
        try {
            val line = buildString {
                append(timeFormat.stringFromDate(NSDate()))
                append(' ')
                append(level.name.first())
                append('/')
                append(tag)
                append(": ")
                append(msg)
                append('\n')
                throwable?.let { append(it.stackTraceToString()).append('\n') }
            }
            val out = stream?.takeIf { written < maxBytes } ?: openNext()
            val size = line.encodeToByteArray().size
            memScoped {
                val count = size.toULong()
                if (fwrite(line.cstr, 1uL, count, out) == count) {
                    written += size
                    fflush(out)
                }
            }
        } catch (_: Throwable) { // githooks:ignore bare-catch 落盘失败静默，业务不被日志拖崩
        } finally {
            lock.unlock()
        }
    }

    fun close() {
        lock.lock()
        try {
            stream?.let { fclose(it) }
            stream = null
            written = 0L
        } finally {
            lock.unlock()
        }
    }

    private fun openNext(): CPointer<FILE> {
        stream?.let { fclose(it) }
        stream = null
        val file = nextFile()
        val parent = file.substringBeforeLast('/', "")
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(parent, true, null, null)
        }
        val out = fopen(file, "a+") ?: throw IllegalArgumentException(file)
        fseek(out, 0L, SEEK_END)
        stream = out
        written = ftell(out)
        return out
    }
}
