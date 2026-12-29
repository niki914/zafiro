package com.niki914.zafiro.apple

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask

@OptIn(ExperimentalForeignApi::class)
data class ZafiroApplePaths(
    val dataDir: String,
    val logsDir: String,
    val imageCacheDir: String,
    val cachesDir: String,
    val databasePath: String,
    val skillsDir: String = "${dataDir.trimEnd('/').substringBeforeLast('/', dataDir)}/skills",
) {
    companion object {
        private const val APP_FOLDER = "Zafiro"

        fun under(rootDir: String): ZafiroApplePaths {
            val normalized = rootDir.trimEnd('/')
            return ZafiroApplePaths(
                dataDir = "$normalized/data",
                logsDir = "$normalized/logs",
                imageCacheDir = "$normalized/image_cache",
                cachesDir = "$normalized/caches",
                databasePath = "$normalized/conversations.db",
                skillsDir = "$normalized/skills",
            )
        }

        fun defaultSandbox(): ZafiroApplePaths {
            val manager = NSFileManager.defaultManager
            val appSupport = manager.URLForDirectory(
                directory = NSApplicationSupportDirectory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = true,
                error = null,
            )?.path?.trimEnd('/') ?: error("Unable to resolve Application Support directory")

            val caches = manager.URLForDirectory(
                directory = NSCachesDirectory,
                inDomain = NSUserDomainMask,
                appropriateForURL = null,
                create = true,
                error = null,
            )?.path?.trimEnd('/') ?: "$appSupport/$APP_FOLDER/caches"

            val baseDir = "$appSupport/$APP_FOLDER"
            val cachesDir = "$caches/$APP_FOLDER"
            return ZafiroApplePaths(
                dataDir = "$baseDir/data",
                logsDir = "$baseDir/logs",
                imageCacheDir = "$cachesDir/image_cache",
                cachesDir = cachesDir,
                databasePath = "$baseDir/conversations.db",
                skillsDir = "$baseDir/skills",
            )
        }
    }
}
