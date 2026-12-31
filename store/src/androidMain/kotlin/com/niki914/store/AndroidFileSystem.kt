package com.niki914.store

import android.util.AtomicFile
import com.niki914.logging.Logger
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class AndroidFileSystem(private val baseDir: File) : PlatformFileSystem {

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
        val atomicFile = AtomicFile(target)
        var stream: FileOutputStream? = null
        try {
            stream = atomicFile.startWrite()
            stream.write(text.toByteArray(Charsets.UTF_8))
            atomicFile.finishWrite(stream)
        } catch (t: Throwable) { // githooks:ignore bare-catch 写失败必须先关流再上抛
            stream?.let { atomicFile.failWrite(it) }
            throw t
        }
    }

    private companion object {
        const val LOG_TAG = "niki914_zafiro_AndroidFileSystem"
    }
}

actual fun platformFileSystem(baseDir: String): PlatformFileSystem =
    AndroidFileSystem(File(baseDir))
