package com.niki914.store

import android.content.Context
import android.util.AtomicFile
import com.niki914.logging.Logger
import com.niki914.zafiro.api.util.runCatchingCancellable
import org.json.JSONException
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

internal object ConfigPersistence {

    private const val LOG_TAG = "niki914_zafiro_ConfigPersistence"

    private const val SNAPSHOT_SUFFIX = ".good"

    fun fileFor(context: Context, descriptor: StoreDescriptor): File =
        File(context.filesDir, descriptor.relativePath)

    fun readJson(context: Context, descriptor: StoreDescriptor): String? =
        readJsonFrom(fileFor(context, descriptor), descriptor.id)

    fun writeJson(context: Context, descriptor: StoreDescriptor, json: String) {
        writeJsonTo(fileFor(context, descriptor), descriptor.id, json)
    }

    internal fun readJsonFrom(file: File, storeId: String): String? {
        val text = readTextOrNull(file, storeId) ?: return null
        if (isWellFormedJson(text)) return text

        Logger.w(LOG_TAG, "malformed json storeId=$storeId path=${file.path} length=${text.length}")
        val snapshot = readTextOrNull(snapshotFileFor(file), storeId)
        if (snapshot == null || !isWellFormedJson(snapshot)) {
            // WHY: returns raw text when no valid snapshot exists so the upper codec handles recovery.
            Logger.w(LOG_TAG, "no usable snapshot storeId=$storeId")
            return text
        }
        Logger.i(LOG_TAG, "restore storeId=$storeId from snapshot length=${snapshot.length}")
        runCatchingCancellable { writeTextAtomically(file, snapshot) }
        return snapshot
    }

    internal fun writeJsonTo(file: File, storeId: String, json: String) {
        writeTextAtomically(file, json)
        if (!isWellFormedJson(json)) {
            // WHY: skip snapshot write on malformed JSON to preserve the last known-good snapshot.
            Logger.w(LOG_TAG, "skip snapshot storeId=$storeId reason=malformed-json")
            return
        }
        val snapshotResult = runCatchingCancellable {
            writeTextAtomically(snapshotFileFor(file), json)
        }
        if (snapshotResult.isFailure) {
            Logger.w(
                LOG_TAG,
                "snapshot write failed storeId=$storeId reason=${snapshotResult.exceptionOrNull()?.message}"
            )
        }
    }

    internal fun snapshotFileFor(file: File): File = File(file.path + SNAPSHOT_SUFFIX)

    internal fun isWellFormedJson(text: String): Boolean {
        if (text.isBlank()) return false
        return try {
            val tokener = JSONTokener(text)
            tokener.nextValue()
            // WHY: JSONTokener.nextValue() only consumes a prefix, so nextClean() verifies no trailing tokens remain.
            tokener.nextClean() == '\u0000'
        } catch (_: JSONException) {
            false
        }
    }

    private fun readTextOrNull(file: File, storeId: String): String? {
        return try {
            if (file.exists()) file.readText(Charsets.UTF_8) else null
        } catch (e: Exception) {
            when (e) {
                is IOException, is SecurityException -> {
                    Logger.w(LOG_TAG, "read failed storeId=$storeId path=${file.path} reason=${e.message}")
                    null
                }

                else -> throw e
            }
        }
    }

    private fun writeTextAtomically(target: File, text: String) {
        target.parentFile?.mkdirs()
        val atomicFile = AtomicFile(target)
        var stream: FileOutputStream? = null
        try {
            stream = atomicFile.startWrite()
            stream.write(text.toByteArray(Charsets.UTF_8))
            atomicFile.finishWrite(stream)
        } catch (t: Throwable) {
            stream?.let { atomicFile.failWrite(it) }
            throw t
        }
    }
}
