package com.niki914.store

import com.niki914.logging.Logger
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

internal object ConfigPersistence {

    private const val LOG_TAG = "niki914_zafiro_ConfigPersistence"

    private const val SNAPSHOT_SUFFIX = ".good"

    fun readJson(fs: PlatformFileSystem, descriptor: StoreDescriptor): String? =
        readJsonFrom(fs, descriptor.relativePath, descriptor.id)

    fun writeJson(fs: PlatformFileSystem, descriptor: StoreDescriptor, json: String) {
        writeJsonTo(fs, descriptor.relativePath, descriptor.id, json)
    }

    internal fun readJsonFrom(fs: PlatformFileSystem, relativePath: String, storeId: String): String? {
        val text = fs.readText(relativePath) ?: return null
        if (isWellFormedJson(text)) return text

        Logger.w(LOG_TAG, "malformed json storeId=$storeId path=$relativePath length=${text.length}")
        val snapshotPath = relativePath + SNAPSHOT_SUFFIX
        val snapshot = fs.readText(snapshotPath)
        if (snapshot == null || !isWellFormedJson(snapshot)) {
            // WHY: returns raw text when no valid snapshot exists so the upper codec handles recovery.
            Logger.w(LOG_TAG, "no usable snapshot storeId=$storeId")
            return text
        }
        Logger.i(LOG_TAG, "restore storeId=$storeId from snapshot length=${snapshot.length}")
        try {
            fs.writeTextAtomically(relativePath, snapshot)
        } catch (e: Exception) { // githooks:ignore bare-catch 快照恢复失败只打日志，原文照常上抛
            Logger.w(LOG_TAG, "snapshot restore write failed storeId=$storeId reason=${e.message}")
        }
        return snapshot
    }

    internal fun writeJsonTo(fs: PlatformFileSystem, relativePath: String, storeId: String, json: String) {
        fs.writeTextAtomically(relativePath, json)
        if (!isWellFormedJson(json)) {
            // WHY: skip snapshot write on malformed JSON to preserve the last known-good snapshot.
            Logger.w(LOG_TAG, "skip snapshot storeId=$storeId reason=malformed-json")
            return
        }
        try {
            fs.writeTextAtomically(relativePath + SNAPSHOT_SUFFIX, json)
        } catch (e: Exception) { // githooks:ignore bare-catch 快照写失败不阻塞主文件写入
            Logger.w(
                LOG_TAG,
                "snapshot write failed storeId=$storeId reason=${e.message}"
            )
        }
    }

    internal fun isWellFormedJson(text: String): Boolean {
        if (text.isBlank()) return false
        return try {
            Json.parseToJsonElement(text)
            true
        } catch (_: SerializationException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }
}
