// githooks:ignore-file bare-catch 宿主防御：本地种植文件异常不得逃逸进目标进程
package com.niki914.xposed.runtime.dynamic

import android.content.Context
import java.io.File
import java.security.MessageDigest

class FileHookDexTransport(
    private val rootDir: File
) : HookDexTransport {

    @Volatile
    private var lastProcessName: String? = null

    override fun pullActiveBundles(
        context: Context,
        packageName: String,
        processName: String
    ): List<ActiveDexBundle> = pullLocalBundles(packageName, processName)

    internal fun pullLocalBundles(packageName: String, processName: String): List<ActiveDexBundle> {
        lastProcessName = processName
        val suiteDirs = rootDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith(TMP_PREFIX) }
            ?.sortedBy { it.name }
            ?: return emptyList()
        return suiteDirs.mapNotNull { dir -> loadLocalBundle(dir, packageName, processName) }
    }

    fun onBundleLoaded(bundleId: String) {
        val processName = lastProcessName ?: return
        try {
            File(File(rootDir, bundleId), attemptsFileName(processName)).delete()
        } catch (_: Throwable) {
        }
    }

    private fun loadLocalBundle(dir: File, packageName: String, processName: String): ActiveDexBundle? {
        return try {
            val manifest = parseManifest(File(dir, HookTransportContract.LOCAL_MANIFEST_FILE))
                ?: return null
            if (manifest.bundleId != dir.name || manifest.entryClass.isBlank()) {
                return null
            }
            if (!manifest.includeSubProcesses && processName != packageName) {
                return null
            }
            val dexFile = File(dir, HookTransportContract.LOCAL_DEX_FILE)
            if (!dexFile.isFile) {
                return null
            }
            val dexLength = dexFile.length()
            if (dexLength <= 0L || dexLength > MAX_LOCAL_DEX_BYTES) {
                return null
            }
            if (manifest.dexSizeBytes > 0 && manifest.dexSizeBytes != dexLength) {
                return null
            }
            val attemptsFile = File(dir, attemptsFileName(processName))
            val previousAttempts = if (attemptsFile.isFile) {
                attemptsFile.readText(Charsets.UTF_8).trim().toIntOrNull() ?: 0
            } else {
                0
            }
            if (previousAttempts >= MAX_LOCAL_ATTEMPTS) {
                dir.deleteRecursively()
                return null
            }
            val dexBytes = dexFile.readBytes()
            if (!dexBytes.sha256Hex().equals(manifest.sha256, ignoreCase = true)) {
                return null
            }
            attemptsFile.writeText((previousAttempts + 1).toString(), Charsets.UTF_8)
            ActiveDexBundle(
                bundleId = manifest.bundleId,
                entryClass = manifest.entryClass,
                dexBytes = dexBytes,
                fromLocalFile = true
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseManifest(file: File): LocalManifest? {
        if (!file.isFile) {
            return null
        }
        val fields = HashMap<String, String>()
        for (line in file.readLines(Charsets.UTF_8)) {
            val separator = line.indexOf('=')
            if (separator <= 0) {
                continue
            }
            fields[line.substring(0, separator).trim()] = line.substring(separator + 1).trim()
        }
        val bundleId = fields[KEY_BUNDLE_ID].orEmpty()
        val entryClass = fields[KEY_ENTRY_CLASS].orEmpty()
        val sha256 = fields[KEY_SHA256].orEmpty()
        if (bundleId.isEmpty() || entryClass.isEmpty() || sha256.isEmpty()) {
            return null
        }
        return LocalManifest(
            bundleId = bundleId,
            entryClass = entryClass,
            sha256 = sha256,
            dexSizeBytes = fields[KEY_DEX_SIZE]?.toLongOrNull() ?: 0L,
            includeSubProcesses = (fields[KEY_INCLUDE_SUB] ?: "").equals("true", ignoreCase = true)
        )
    }

    private fun attemptsFileName(processName: String): String =
        ATTEMPTS_PREFIX + processName.replace(UNSAFE_FILE_CHARS, "_")

    private fun ByteArray.sha256Hex(): String =
        MessageDigest.getInstance("SHA-256").digest(this)
            .joinToString("") { "%02x".format(it) }

    private data class LocalManifest(
        val bundleId: String,
        val entryClass: String,
        val sha256: String,
        val dexSizeBytes: Long,
        val includeSubProcesses: Boolean
    )

    private companion object {
        const val TMP_PREFIX = ".tmp"
        const val ATTEMPTS_PREFIX = "attempts-"
        const val MAX_LOCAL_ATTEMPTS = 2
        const val MAX_LOCAL_DEX_BYTES = 2L * 1024L * 1024L
        const val KEY_BUNDLE_ID = "bundleId"
        const val KEY_ENTRY_CLASS = "entryClass"
        const val KEY_SHA256 = "sha256"
        const val KEY_DEX_SIZE = "dexSizeBytes"
        const val KEY_INCLUDE_SUB = "includeSubProcesses"
        val UNSAFE_FILE_CHARS = Regex("[^A-Za-z0-9._-]")
    }
}
