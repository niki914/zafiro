package com.niki914.zafiro.app.debug

import android.app.Application
import android.os.Process
import com.niki914.logging.FileBackend
import com.niki914.logging.LogcatBackend
import com.niki914.logging.Logger
import com.niki914.logging.TeeBackend
import com.niki914.zafiro.app.BuildConfig
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

// WHY: each process writes its own timestamped file so multi-process logging needs no lock; Xposed host logs only to logcat.
object DebugLogFile {

    private const val LOG_TAG = "niki914_zafiro_DebugLogFile"
    private const val DIR_NAME = "logs"
    private const val MAX_FILE_BYTES = 8L * 1024 * 1024
    private const val MAX_FILES = 10

    private val stampFormat = DateTimeFormatter.ofPattern("MMdd-HHmmss")

    fun install(application: Application) {
        if (!BuildConfig.DEBUG) return
        val dir = File(application.filesDir, DIR_NAME)
        runCatching { dir.mkdirs() }
        prune(dir)
        Logger.install(TeeBackend(LogcatBackend, FileBackend(MAX_FILE_BYTES) { newFile(dir) }))
        Logger.i(
            LOG_TAG,
            "log file enabled dir=${dir.absolutePath} proc=${processLabel()} pid=${Process.myPid()} v=${BuildConfig.VERSION_NAME}",
        )
    }

    private fun newFile(dir: File): File {
        return File(dir, "${processLabel()}-${LocalDateTime.now().format(stampFormat)}.log")
    }

    private fun prune(dir: File) {
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".log") } ?: return
        files.sortedByDescending { it.lastModified() }.drop(MAX_FILES).forEach { it.delete() }
    }

    // WHY: fall back to pid when /proc/self/cmdline is unavailable so concurrent processes do not collide on one file.
    private fun processLabel(): String {
        val name = runCatching {
            File("/proc/self/cmdline").readBytes()
                .takeWhile { it != 0.toByte() }
                .toByteArray()
                .decodeToString()
        }.getOrNull()
        return name?.takeIf { it.isNotBlank() }?.substringAfter(':', "main")
            ?: "proc${Process.myPid()}"
    }
}
