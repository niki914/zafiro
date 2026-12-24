package com.niki914.logging

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.locks.ReentrantLock

class FileBackend(
    private val maxBytes: Long,
    private val nextFile: () -> File,
) : Backend {

    // WHY: 调用线程同步落盘，日志路径禁止挂起等待
    private val lock = ReentrantLock()
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    private var stream: FileOutputStream? = null
    private var written = 0L

    override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) {
        val line = buildString {
            append(LocalDateTime.now().format(timeFormat))
            append(' ')
            append(level.name.first())
            append('/')
            append(tag)
            append(": ")
            append(msg)
            append('\n')
            throwable?.let { append(it.stackTraceToString()).append('\n') }
        }

        lock.lock()
        try {
            val out = stream?.takeIf { written < maxBytes } ?: openNext()
            val bytes = line.toByteArray()
            out.write(bytes)
            written += bytes.size
        } catch (_: Throwable) { // githooks:ignore bare-catch 落盘失败静默，业务不被日志拖崩
        } finally {
            lock.unlock()
        }
    }

    private fun openNext(): FileOutputStream {
        stream?.let {
            try {
                it.close()
            } catch (_: IOException) {
            }
        }
        stream = null
        val file = nextFile()
        file.parentFile?.mkdirs()
        val out = FileOutputStream(file, true)
        stream = out
        written = file.length()
        return out
    }
}
