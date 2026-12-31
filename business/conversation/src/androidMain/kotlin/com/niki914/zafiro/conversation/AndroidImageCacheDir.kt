package com.niki914.zafiro.conversation

import java.io.File

class AndroidImageCacheDir(private val dir: File) : ImageCacheDir {

    override fun listFiles(): List<CachedImageFile> {
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile }
            ?.map { CachedImageFile(name = it.name, lastModifiedMs = it.lastModified()) }
            .orEmpty()
    }

    override fun delete(fileName: String): Boolean {
        if (!isSafeCacheFileName(fileName)) return false
        val file = File(dir, fileName)
        return file.exists() && file.isFile && file.delete()
    }
}

actual fun platformImageCacheDir(baseDir: String): ImageCacheDir =
    AndroidImageCacheDir(File(baseDir))
