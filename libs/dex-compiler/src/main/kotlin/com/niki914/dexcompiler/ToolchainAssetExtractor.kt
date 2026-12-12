package com.niki914.dexcompiler

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.io.IOException

internal data class ExtractedToolchain(
    val rootDir: File,
    val ecjDexJar: File,
    val d8DexJar: File,
    val stubsJar: File,
    val optimizedDexDir: File
)

internal class ToolchainAssetExtractor(private val context: Context) {
    @Throws(IOException::class)
    fun ensureExtracted(): ExtractedToolchain {
        val assets = context.assets
        val fingerprint = assets.open("$ASSET_DIR/$FINGERPRINT_FILE").bufferedReader().use {
            it.readText().trim()
        }
        val baseDir = File(context.codeCacheDir, CACHE_SUBDIR)
        val versionDir = File(baseDir, fingerprint)
        val ecjFile = File(versionDir, ECJ_DEX_JAR)
        val d8File = File(versionDir, D8_DEX_JAR)
        val stubsFile = File(versionDir, STUBS_JAR)
        val optDir = File(versionDir, OPT_DEX_DIR)
        val marker = File(versionDir, READY_MARKER)

        if (marker.isFile && ecjFile.isFile && d8File.isFile && stubsFile.isFile) {
            optDir.mkdirs()
            return ExtractedToolchain(versionDir, ecjFile, d8File, stubsFile, optDir)
        }

        versionDir.mkdirs()
        optDir.mkdirs()
        copyAssetAtomic(assets, "$ASSET_DIR/$ECJ_DEX_JAR", ecjFile)
        copyAssetAtomic(assets, "$ASSET_DIR/$D8_DEX_JAR", d8File)
        copyAssetAtomic(assets, "$ASSET_DIR/$STUBS_JAR", stubsFile)
        marker.writeText(fingerprint)
        cleanupStaleVersions(baseDir, fingerprint)
        return ExtractedToolchain(versionDir, ecjFile, d8File, stubsFile, optDir)
    }

    private fun copyAssetAtomic(assets: AssetManager, assetPath: String, dest: File) {
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        assets.open(assetPath).use { input ->
            tmp.outputStream().buffered().use { output ->
                input.copyTo(output)
            }
        }
        // WHY: Android 14+ rejects writable DEX files loaded via DexClassLoader unless marked read-only.
        tmp.setReadOnly()
        if (dest.exists()) {
            dest.setWritable(true)
            dest.delete()
        }
        if (!tmp.renameTo(dest)) {
            throw IOException("Failed to move extracted asset into ${dest.absolutePath}")
        }
    }

    private fun cleanupStaleVersions(baseDir: File, activeFingerprint: String) {
        baseDir.listFiles()?.forEach { child ->
            if (child.name != activeFingerprint) {
                child.deleteRecursively()
            }
        }
    }

    companion object {
        private const val ASSET_DIR = "dex-compiler"
        private const val CACHE_SUBDIR = "dex-compiler"
        private const val FINGERPRINT_FILE = "fingerprint.txt"
        private const val ECJ_DEX_JAR = "ecj-dex.jar"
        private const val D8_DEX_JAR = "d8-dex.jar"
        private const val STUBS_JAR = "stubs.jar"
        private const val OPT_DEX_DIR = "oat"
        private const val READY_MARKER = ".ready"
    }
}
