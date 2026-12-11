package com.niki914.zafiro.mod.dynamic

import com.niki914.xposed.runtime.dynamic.ActiveDexBundle
import com.niki914.xposed.runtime.dynamic.HookEvent
import com.niki914.xposed.runtime.dynamic.HookEventCodec
import com.niki914.xposed.runtime.dynamic.HookEventType
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class HookStore(
    private val rootDir: File,
    private val crashWindowMs: Long = 60_000L,
    private val maxCrashAttempts: Int = 2,
    private val maxEventFileBytes: Long = 2L * 1024L * 1024L
) {
    private val lock = ReentrantLock()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val bundlesDir: File get() = File(rootDir, "bundles")
    private val eventsDir: File get() = File(rootDir, "events")
    private val crashLoopFile: File get() = File(rootDir, "crash_loop.json")

    fun saveBundle(
        meta: HookBundleMeta,
        sources: Map<String, String>,
        dexBytes: ByteArray
    ) {
        validateSafeId(meta.bundleId, "bundleId")
        val blocked = SystemPackageBlacklist.findBlocked(meta.targets)
        require(blocked.isEmpty()) {
            "Target packages are blacklisted: ${blocked.joinToString()}"
        }
        require(dexBytes.isNotEmpty()) { "dexBytes must not be empty" }

        lock.withLock {
            val dir = bundleDir(meta.bundleId)
            dir.mkdirs()
            writeTextAtomic(File(dir, "meta.json"), json.encodeToString(meta))
            writeTextAtomic(File(dir, "sources.json"), json.encodeToString(sources))
            writeBytesAtomic(File(dir, "classes.dex"), dexBytes)

            val states = readCrashLoopMap().toMutableMap()
            val prefix = "${meta.bundleId}::"
            val removed = states.keys.removeAll { it.startsWith(prefix) }
            if (removed) {
                writeCrashLoopMap(states)
            }
        }
    }

    fun getBundle(bundleId: String): HookBundleRecord? {
        if (!isSafeId(bundleId)) return null
        return lock.withLock {
            val dir = bundleDir(bundleId)
            val metaFile = File(dir, "meta.json")
            val sourcesFile = File(dir, "sources.json")
            val dexFile = File(dir, "classes.dex")
            if (!metaFile.isFile || !sourcesFile.isFile || !dexFile.isFile) return@withLock null
            val meta = runCatchingMeta {
                json.decodeFromString<HookBundleMeta>(metaFile.readText())
            } ?: return@withLock null
            val sources = runCatchingMeta {
                json.decodeFromString<Map<String, String>>(sourcesFile.readText())
            } ?: return@withLock null
            HookBundleRecord(meta = meta, sources = sources, dexBytes = dexFile.readBytes())
        }
    }

    fun listBundles(stage: HookStage? = null): List<HookBundleMeta> {
        return lock.withLock {
            val dirs = bundlesDir.listFiles()?.filter { it.isDirectory } ?: return@withLock emptyList()
            dirs.mapNotNull { dir ->
                val metaFile = File(dir, "meta.json")
                if (!metaFile.isFile) return@mapNotNull null
                runCatchingMeta { json.decodeFromString<HookBundleMeta>(metaFile.readText()) }
            }.filter { stage == null || it.stage == stage }
                .sortedByDescending { it.updatedAtMs }
        }
    }

    fun deleteBundle(bundleId: String): Boolean {
        if (!isSafeId(bundleId)) return false
        return lock.withLock {
            val dir = bundleDir(bundleId)
            val deleted = if (dir.exists()) dir.deleteRecursively() else false
            val states = readCrashLoopMap().toMutableMap()
            if (states.keys.removeAll { it.startsWith("$bundleId::") }) {
                writeCrashLoopMap(states)
            }
            deleted
        }
    }

    fun setEnabled(bundleId: String, enabled: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean {
        return updateMeta(bundleId) { it.copy(enabled = enabled, updatedAtMs = nowMs) }
    }

    fun setStage(bundleId: String, stage: HookStage, nowMs: Long = System.currentTimeMillis()): Boolean {
        return updateMeta(bundleId) { it.copy(stage = stage, updatedAtMs = nowMs) }
    }

    fun resetTrip(bundleId: String, packageName: String? = null, processName: String? = null) {
        if (!isSafeId(bundleId)) return
        lock.withLock {
            val states = readCrashLoopMap().toMutableMap()
            val changed = when {
                packageName != null && processName != null ->
                    states.remove(crashKey(bundleId, packageName, processName)) != null
                packageName != null ->
                    states.keys.removeAll { it.startsWith(crashKeyPrefix(bundleId, packageName)) }
                else ->
                    states.keys.removeAll { it.startsWith("$bundleId::") }
            }
            if (changed) writeCrashLoopMap(states)
        }
    }

    fun getCrashLoopStates(): Map<String, CrashLoopState> {
        return lock.withLock { readCrashLoopMap() }
    }

    fun queryActiveBundlesForPull(
        packageName: String,
        processName: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<ActiveDexBundle> {
        if (SystemPackageBlacklist.isBlocked(packageName)) return emptyList()
        return lock.withLock {
            val dirs = bundlesDir.listFiles()?.filter { it.isDirectory } ?: return@withLock emptyList()
            val states = readCrashLoopMap().toMutableMap()
            var statesDirty = false
            val result = mutableListOf<ActiveDexBundle>()

            for (dir in dirs) {
                val metaFile = File(dir, "meta.json")
                val dexFile = File(dir, "classes.dex")
                if (!metaFile.isFile || !dexFile.isFile) continue
                val meta = runCatchingMeta {
                    json.decodeFromString<HookBundleMeta>(metaFile.readText())
                } ?: continue
                if (!meta.enabled) continue

                val matchesTarget = meta.targets.any { rule ->
                    rule.packageName == packageName &&
                        (processName == packageName || rule.includeSubProcesses)
                }
                if (!matchesTarget) continue

                val key = crashKey(meta.bundleId, packageName, processName)
                val prev = states[key] ?: CrashLoopState()
                if (prev.tripped) continue

                val withinWindow = prev.lastDispatchAtMs > 0L && (nowMs - prev.lastDispatchAtMs) <= crashWindowMs
                if (withinWindow && prev.pendingCount >= maxCrashAttempts) {
                    states[key] = prev.copy(tripped = true, trippedAtMs = nowMs)
                    statesDirty = true
                    continue
                }

                val nextCount = if (withinWindow) prev.pendingCount + 1 else 1
                states[key] = CrashLoopState(
                    pendingCount = nextCount,
                    lastDispatchAtMs = nowMs,
                    tripped = false,
                    trippedAtMs = 0L
                )
                statesDirty = true

                result.add(
                    ActiveDexBundle(
                        bundleId = meta.bundleId,
                        entryClass = meta.entryClass,
                        dexBytes = dexFile.readBytes()
                    )
                )
            }

            if (statesDirty) {
                writeCrashLoopMap(states)
            }
            result
        }
    }

    fun recordEvents(packageName: String, events: List<HookEvent>) {
        if (events.isEmpty() || !isSafeId(packageName)) return
        lock.withLock {
            eventsDir.mkdirs()
            val file = File(eventsDir, "$packageName.jsonl")
            if (file.exists() && file.length() > maxEventFileBytes) {
                val backup = File(eventsDir, "$packageName.jsonl.1")
                if (backup.exists()) backup.delete()
                file.renameTo(backup)
            }
            val lines = events.joinToString("\n", postfix = "\n") { HookEventCodec.encodeSingle(it) }
            file.appendText(lines)

            val bootKeys = events.asSequence()
                .filter { it.type == HookEventType.BOOT }
                .map { it.bundleId to it.processName }
                .toSet()
            if (bootKeys.isNotEmpty()) {
                val states = readCrashLoopMap().toMutableMap()
                var changed = false
                for ((bundleId, processName) in bootKeys) {
                    if (states.remove(crashKey(bundleId, packageName, processName)) != null) {
                        changed = true
                    }
                }
                if (changed) writeCrashLoopMap(states)
            }
        }
    }

    fun readEvents(packageName: String, limit: Int = 200): List<HookEvent> {
        if (!isSafeId(packageName) || limit <= 0) return emptyList()
        return lock.withLock {
            val file = File(eventsDir, "$packageName.jsonl")
            if (!file.isFile) return@withLock emptyList()
            val lines = file.readLines().filter { it.isNotBlank() }
            val tail = if (lines.size > limit) lines.takeLast(limit) else lines
            tail.mapNotNull { line ->
                runCatchingMeta { HookEventCodec.decodeSingle(line) }
            }
        }
    }

    fun clearEvents(packageName: String): Boolean {
        if (!isSafeId(packageName)) return false
        return lock.withLock {
            val file = File(eventsDir, "$packageName.jsonl")
            val backup = File(eventsDir, "$packageName.jsonl.1")
            val deletedMain = if (file.exists()) file.delete() else false
            if (backup.exists()) backup.delete()
            deletedMain
        }
    }

    private fun updateMeta(bundleId: String, transform: (HookBundleMeta) -> HookBundleMeta): Boolean {
        if (!isSafeId(bundleId)) return false
        return lock.withLock {
            val metaFile = File(bundleDir(bundleId), "meta.json")
            if (!metaFile.isFile) return@withLock false
            val current = runCatchingMeta {
                json.decodeFromString<HookBundleMeta>(metaFile.readText())
            } ?: return@withLock false
            writeTextAtomic(metaFile, json.encodeToString(transform(current)))
            true
        }
    }

    private fun readCrashLoopMap(): Map<String, CrashLoopState> {
        if (!crashLoopFile.isFile) return emptyMap()
        return runCatchingMeta {
            json.decodeFromString<Map<String, CrashLoopState>>(crashLoopFile.readText())
        } ?: emptyMap()
    }

    private fun writeCrashLoopMap(map: Map<String, CrashLoopState>) {
        rootDir.mkdirs()
        writeTextAtomic(crashLoopFile, json.encodeToString(map))
    }

    private fun bundleDir(bundleId: String): File = File(bundlesDir, bundleId)

    // WHY: 熔断按进程计，按包聚合会让多进程正常拉取凑成伪崩溃循环
    private fun crashKey(bundleId: String, packageName: String, processName: String): String =
        "$bundleId::$packageName::$processName"

    private fun crashKeyPrefix(bundleId: String, packageName: String): String =
        "$bundleId::$packageName::"

    private fun isSafeId(id: String): Boolean =
        id.isNotBlank() && !id.contains('/') && !id.contains('\\') && !id.contains("..")

    private fun validateSafeId(id: String, field: String) {
        require(isSafeId(id)) { "Invalid $field: $id" }
    }

    private fun writeTextAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.writeText(text)
            tmp.delete()
        }
    }

    private fun writeBytesAtomic(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
    }

    private inline fun <T> runCatchingMeta(block: () -> T): T? {
        return try {
            block()
        } catch (_: SerializationException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
