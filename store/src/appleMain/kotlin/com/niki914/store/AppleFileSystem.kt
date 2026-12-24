package com.niki914.store

import com.niki914.logging.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.readBytes
import platform.Foundation.NSFileManager
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fopen
import platform.posix.fwrite
import platform.posix.getpid
import platform.posix.rename

@OptIn(ExperimentalForeignApi::class)
class AppleFileSystem(private val baseDir: String) : PlatformFileSystem {

    override fun readText(relativePath: String): String? {
        requireSafeRelativePath(relativePath)
        val fullPath = "$baseDir/$relativePath"
        val manager = NSFileManager.defaultManager
        if (!manager.fileExistsAtPath(fullPath)) return null
        val data = manager.contentsAtPath(fullPath)
        if (data == null) {
            Logger.w(LOG_TAG, "read failed path=$fullPath")
            return null
        }
        val length = data.length.toInt()
        if (length == 0) return ""
        val bytes = data.bytes?.readBytes(length) ?: return null
        return bytes.decodeToString()
    }

    override fun writeTextAtomically(relativePath: String, text: String) {
        requireSafeRelativePath(relativePath)
        val fullPath = "$baseDir/$relativePath"
        val parent = fullPath.substringBeforeLast('/')
        if (parent.isNotEmpty()) {
            NSFileManager.defaultManager.createDirectoryAtPath(parent, true, null, null)
        }
        // WHY: rename 要求临时文件与目标同目录，pid 后缀避免并发直写撞名
        val tempPath = "$fullPath.tmp-${getpid()}"
        val stream = fopen(tempPath, "w") ?: throw IllegalStateException("open temp failed path=$tempPath")
        try {
            memScoped {
                val count = text.encodeToByteArray().size.toULong()
                if (fwrite(text.cstr, 1uL, count, stream) != count) {
                    throw IllegalStateException("write failed path=$tempPath")
                }
            }
            if (fflush(stream) != 0) {
                throw IllegalStateException("flush failed path=$tempPath")
            }
        } finally {
            fclose(stream)
        }
        if (rename(tempPath, fullPath) != 0) {
            NSFileManager.defaultManager.removeItemAtPath(tempPath, null)
            throw IllegalStateException("rename failed path=$fullPath")
        }
    }

    private companion object {
        const val LOG_TAG = "niki914_zafiro_AppleFileSystem"
    }
}

actual fun platformFileSystem(baseDir: String): PlatformFileSystem =
    AppleFileSystem(baseDir)
