package com.niki914.zafiro.conversation

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.timeIntervalSince1970

@OptIn(ExperimentalForeignApi::class)
class AppleImageCacheDir(private val baseDir: String) : ImageCacheDir {

    override fun listFiles(): List<CachedImageFile> {
        val manager = NSFileManager.defaultManager
        val names = manager.contentsOfDirectoryAtPath(baseDir, error = null) ?: return emptyList()
        return names.mapNotNull { rawName ->
            val name = rawName as? String ?: return@mapNotNull null
            val fullPath = "$baseDir/$name"
            val attrs = manager.attributesOfItemAtPath(fullPath, error = null) ?: return@mapNotNull null
            if (attrs[NSFileType] != NSFileTypeRegular) return@mapNotNull null
            val modifiedMs = (attrs[NSFileModificationDate] as? NSDate)
                ?.timeIntervalSince1970
                ?.times(1000.0)
                ?.toLong()
                ?: 0L
            CachedImageFile(name = name, lastModifiedMs = modifiedMs)
        }
    }

    override fun delete(fileName: String): Boolean {
        if (!isSafeCacheFileName(fileName)) return false
        val manager = NSFileManager.defaultManager
        val fullPath = "$baseDir/$fileName"
        val attrs = manager.attributesOfItemAtPath(fullPath, error = null) ?: return false
        if (attrs[NSFileType] != NSFileTypeRegular) return false
        return manager.removeItemAtPath(fullPath, error = null)
    }
}

actual fun platformImageCacheDir(baseDir: String): ImageCacheDir =
    AppleImageCacheDir(baseDir)
