package com.niki914.store

import com.niki914.logging.Logger
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

class JvmFileSystem(private val baseDir: File) : PlatformFileSystem {

    override fun readText(relativePath: String): String? {
        requireSafeRelativePath(relativePath)
        val file = File(baseDir, relativePath)
        return try {
            if (file.exists()) file.readText(Charsets.UTF_8) else null
        } catch (e: IOException) {
            Logger.w(LOG_TAG, "read failed path=${file.path} reason=${e.message}")
            null
        } catch (e: SecurityException) {
            Logger.w(LOG_TAG, "read failed path=${file.path} reason=${e.message}")
            null
        }
    }

    override fun writeTextAtomically(relativePath: String, text: String) {
        requireSafeRelativePath(relativePath)
        val target = File(baseDir, relativePath)
        target.parentFile?.mkdirs()
        // WHY: rename 要求临时文件与目标同目录，UUID 后缀避免并发写撞名
        val temp = File(target.parentFile, ".${target.name}.tmp-${UUID.randomUUID()}")
        try {
            temp.writeText(text, Charsets.UTF_8)
            try {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    private companion object {
        const val LOG_TAG = "niki914_zafiro_JvmFileSystem"
    }
}

actual fun platformFileSystem(baseDir: String): PlatformFileSystem =
    JvmFileSystem(File(baseDir))
