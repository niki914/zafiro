// githooks:ignore-file file-token-limit HookStore 是单锁、单根目录的套件持久化整体（目录布局/缓存/熔断账本共用一把锁保证一致性），拆分需先引入跨文件协调，不值当
package com.niki914.zafiro.mod.dynamic

import com.niki914.xposed.runtime.dynamic.ActiveDexBundle
import com.niki914.xposed.runtime.dynamic.HookEvent
import com.niki914.xposed.runtime.dynamic.HookEventCodec
import com.niki914.xposed.runtime.dynamic.HookEventType
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import com.niki914.zafiro.api.telemetry.Metrics
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class HookStore(
    private val rootDir: File,
    private val crashWindowMs: Long = 60_000L,
    private val maxCrashAttempts: Int = 2,
    private val maxEventFileBytes: Long = 2L * 1024L * 1024L,
    private val maxPullTotalBytes: Int = MAX_PULL_TOTAL_BYTES
) {
    private val lock = ReentrantLock()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    val hooksDir: File get() = File(rootDir, HOOKS_DIR_NAME)
    val eventsDir: File get() = File(rootDir, EVENTS_DIR_NAME)
    private val crashLoopFile: File get() = File(rootDir, CRASH_LOOP_FILE_NAME)

    fun suiteDir(name: String): File = File(hooksDir, name)

    fun srcDir(name: String): File = File(suiteDir(name), SRC_DIR_NAME)

    fun buildDir(name: String): File = File(suiteDir(name), BUILD_DIR_NAME)

    fun createSuite(
        name: String,
        targets: List<TargetRule>,
        description: String = "",
        stage: HookStage = HookStage.DRAFT,
        enabled: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): HookSuiteManifest {
        validateSuiteName(name)
        require(targets.isNotEmpty()) { "At least one target package is required" }

        return lock.withLock {
            val dir = suiteDir(name)
            val manifestFile = File(dir, MANIFEST_FILE_NAME)
            require(!manifestFile.exists()) { "Patch suite '$name' already exists" }

            dir.mkdirs()
            File(dir, SRC_DIR_NAME).mkdirs()
            val manifest = HookSuiteManifest(
                name = name,
                description = description,
                targets = targets,
                stage = stage,
                enabled = enabled,
                createdAtMs = nowMs,
                updatedAtMs = nowMs
            )
            writeTextAtomic(manifestFile, json.encodeToString(manifest))
            manifest
        }
    }

    fun getManifest(name: String): HookSuiteManifest? {
        if (!isValidSuiteName(name)) return null
        return lock.withLock {
            readManifestLocked(suiteDir(name))
        }
    }

    fun getBuildState(name: String): HookBuildState? {
        if (!isValidSuiteName(name)) return null
        return lock.withLock {
            readBuildStateLocked(suiteDir(name))
        }
    }

    fun readDexBytes(name: String): ByteArray? {
        if (!isValidSuiteName(name)) return null
        return lock.withLock {
            val dexFile = File(buildDir(name), DEX_FILE_NAME)
            if (dexFile.isFile) dexFile.readBytes() else null
        }
    }

    fun readSources(name: String): Map<String, String> {
        if (!isValidSuiteName(name)) return emptyMap()
        return lock.withLock {
            collectSourceFilesLocked(srcDir(name))
                .associate { (relPath, file) -> relPath to file.readText(Charsets.UTF_8) }
        }
    }

    fun computeSourceHash(name: String, toolchainFingerprint: String): String? {
        if (!isValidSuiteName(name)) return null
        return lock.withLock {
            computeSourceHashLocked(srcDir(name), toolchainFingerprint)
        }
    }

    fun saveBuild(
        name: String,
        buildState: HookBuildState,
        dexBytes: ByteArray
    ) {
        validateSuiteName(name)
        require(dexBytes.isNotEmpty()) { "dexBytes must not be empty" }
        lock.withLock {
            val dir = suiteDir(name)
            require(File(dir, MANIFEST_FILE_NAME).isFile) { "Patch suite '$name' does not exist" }
            val outDir = File(dir, BUILD_DIR_NAME)
            outDir.mkdirs()
            writeBytesAtomic(File(outDir, DEX_FILE_NAME), dexBytes)
            writeTextAtomic(File(outDir, BUILD_STATE_FILE_NAME), json.encodeToString(buildState))

            val states = readCrashLoopMap().toMutableMap()
            if (states.keys.removeAll { it.startsWith("$name::") }) {
                writeCrashLoopMap(states)
            }
        }
    }

    fun listSuites(
        toolchainFingerprint: String,
        stage: HookStage? = null
    ): List<HookSuiteInfo> {
        return lock.withLock {
            val dirs = hooksDir.listFiles()?.filter { it.isDirectory } ?: return@withLock emptyList()
            val crashStates = readCrashLoopMap()
            dirs.mapNotNull { dir ->
                val suiteName = dir.name
                if (!isValidSuiteName(suiteName)) return@mapNotNull null
                val manifest = readManifestLocked(dir) ?: return@mapNotNull null
                if (stage != null && manifest.stage != stage) return@mapNotNull null

                val src = File(dir, SRC_DIR_NAME)
                val sourceFiles = collectSourceFilesLocked(src)
                val buildState = readBuildStateLocked(dir)
                val dexFile = File(File(dir, BUILD_DIR_NAME), DEX_FILE_NAME)
                val hasBuild = buildState != null && dexFile.isFile && dexFile.length() > 0L
                val currentHash = computeSourceHashFromFiles(sourceFiles, toolchainFingerprint)
                val dirty = when {
                    !hasBuild -> true
                    currentHash == null -> true
                    else -> currentHash != buildState!!.sourceHash ||
                        buildState.toolchainFingerprint != toolchainFingerprint
                }
                val tripped = crashStates.entries.any { (key, state) ->
                    key.startsWith("$suiteName::") && state.tripped
                }

                HookSuiteInfo(
                    name = suiteName,
                    manifest = manifest,
                    suiteDir = dir,
                    srcDir = src,
                    sourceFileCount = sourceFiles.size,
                    buildState = buildState,
                    hasBuild = hasBuild,
                    dirty = dirty,
                    tripped = tripped
                )
            }.sortedByDescending { it.manifest.updatedAtMs }
        }
    }

    fun moveSuite(
        fromName: String,
        toName: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        validateSuiteName(fromName)
        validateSuiteName(toName)
        require(fromName != toName) { "Destination suite name must differ from source" }
        return lock.withLock {
            val fromDir = suiteDir(fromName)
            val toDir = suiteDir(toName)
            if (!File(fromDir, MANIFEST_FILE_NAME).isFile) return@withLock false
            require(!toDir.exists()) { "Destination suite '$toName' already exists" }

            if (!fromDir.renameTo(toDir)) {
                return@withLock false
            }
            val manifestFile = File(toDir, MANIFEST_FILE_NAME)
            val current = readManifestLocked(toDir)
            if (current != null) {
                writeTextAtomic(
                    manifestFile,
                    json.encodeToString(current.copy(name = toName, updatedAtMs = nowMs))
                )
            }

            val states = readCrashLoopMap().toMutableMap()
            val prefix = "$fromName::"
            val migrated = states.entries.filter { it.key.startsWith(prefix) }
            if (migrated.isNotEmpty()) {
                for ((oldKey, state) in migrated) {
                    states.remove(oldKey)
                    states["$toName::${oldKey.removePrefix(prefix)}"] = state
                }
                writeCrashLoopMap(states)
            }
            true
        }
    }

    fun deleteSuite(name: String): Boolean {
        if (!isValidSuiteName(name)) return false
        return lock.withLock {
            val dir = suiteDir(name)
            val deleted = if (dir.exists()) dir.deleteRecursively() else false
            val states = readCrashLoopMap().toMutableMap()
            if (states.keys.removeAll { it.startsWith("$name::") }) {
                writeCrashLoopMap(states)
            }
            deleted
        }
    }

    fun setEnabled(name: String, enabled: Boolean, nowMs: Long = System.currentTimeMillis()): Boolean {
        return updateManifest(name) { it.copy(enabled = enabled, updatedAtMs = nowMs) }
    }

    fun setStage(name: String, stage: HookStage, nowMs: Long = System.currentTimeMillis()): Boolean {
        return updateManifest(name) { it.copy(stage = stage, updatedAtMs = nowMs) }
    }

    fun resetTrip(name: String, packageName: String? = null, processName: String? = null) {
        if (!isValidSuiteName(name)) return
        lock.withLock {
            val states = readCrashLoopMap().toMutableMap()
            val changed = when {
                packageName != null && processName != null ->
                    states.remove(crashKey(name, packageName, processName)) != null
                packageName != null ->
                    states.keys.removeAll { it.startsWith(crashKeyPrefix(name, packageName)) }
                else ->
                    states.keys.removeAll { it.startsWith("$name::") }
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
        return lock.withLock {
            val dirs = hooksDir.listFiles()?.filter { it.isDirectory } ?: return@withLock emptyList()
            val states = readCrashLoopMap().toMutableMap()
            var statesDirty = false
            val result = mutableListOf<ActiveDexBundle>()
            var totalDexBytes = 0

            for (dir in dirs) {
                val suiteName = dir.name
                if (!isValidSuiteName(suiteName)) continue
                val manifest = readManifestLocked(dir) ?: continue
                if (!manifest.enabled) continue

                val buildState = readBuildStateLocked(dir) ?: continue
                val dexFile = File(File(dir, BUILD_DIR_NAME), DEX_FILE_NAME)
                if (!dexFile.isFile || dexFile.length() == 0L) continue

                val matchesTarget = manifest.targets.any { rule ->
                    rule.packageName == packageName &&
                        (processName == packageName || rule.includeSubProcesses)
                }
                if (!matchesTarget) continue

                val key = crashKey(suiteName, packageName, processName)
                val prev = states[key] ?: CrashLoopState()
                if (prev.tripped) continue

                val withinWindow = prev.lastDispatchAtMs > 0L && (nowMs - prev.lastDispatchAtMs) <= crashWindowMs
                if (withinWindow && prev.pendingCount >= maxCrashAttempts) {
                    states[key] = prev.copy(tripped = true, trippedAtMs = nowMs)
                    statesDirty = true
                    continue
                }

                val dexBytes = dexFile.readBytes()
                if (result.isNotEmpty() && totalDexBytes + dexBytes.size > maxPullTotalBytes) {
                    break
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
                        bundleId = suiteName,
                        entryClass = buildState.entryClass,
                        dexBytes = dexBytes
                    )
                )
                totalDexBytes += dexBytes.size
            }

            if (statesDirty) {
                writeCrashLoopMap(states)
            }
            result
        }
    }

    fun recordEvents(packageName: String, events: List<HookEvent>) {
        if (events.isEmpty() || !isSafePackageId(packageName)) return
        reportLoadTelemetry(events)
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
                for ((suiteName, processName) in bootKeys) {
                    if (states.remove(crashKey(suiteName, packageName, processName)) != null) {
                        changed = true
                    }
                }
                if (changed) writeCrashLoopMap(states)
            }
        }
    }

    private fun reportLoadTelemetry(events: List<HookEvent>) {
        for (event in events) {
            if (event.type != HookEventType.BOOT && event.type != HookEventType.RUNTIME_ERR) continue
            if (event.type == HookEventType.RUNTIME_ERR && !event.tag.startsWith("onLoad:")) continue
            val payload: JsonObject = runCatchingMeta {
                Json.parseToJsonElement(event.payloadJson) as? JsonObject
            } ?: continue
            val source = (payload["source"] as? JsonPrimitive)?.contentOrNull ?: continue
            when (event.type) {
                HookEventType.BOOT -> Metrics.hookLoad(source)
                HookEventType.RUNTIME_ERR -> Metrics.hookLoadFail(source)
                else -> Unit
            }
        }
    }

    fun readEvents(packageName: String, limit: Int = 200): List<HookEvent> {
        if (!isSafePackageId(packageName) || limit <= 0) return emptyList()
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
        if (!isSafePackageId(packageName)) return false
        return lock.withLock {
            val file = File(eventsDir, "$packageName.jsonl")
            val backup = File(eventsDir, "$packageName.jsonl.1")
            val deletedMain = if (file.exists()) file.delete() else false
            if (backup.exists()) backup.delete()
            deletedMain
        }
    }

    private fun updateManifest(name: String, transform: (HookSuiteManifest) -> HookSuiteManifest): Boolean {
        if (!isValidSuiteName(name)) return false
        return lock.withLock {
            val dir = suiteDir(name)
            val manifestFile = File(dir, MANIFEST_FILE_NAME)
            val current = readManifestLocked(dir) ?: return@withLock false
            writeTextAtomic(manifestFile, json.encodeToString(transform(current)))
            true
        }
    }

    private fun readManifestLocked(dir: File): HookSuiteManifest? {
        val manifestFile = File(dir, MANIFEST_FILE_NAME)
        if (!manifestFile.isFile) return null
        return runCatchingMeta {
            json.decodeFromString<HookSuiteManifest>(manifestFile.readText(Charsets.UTF_8))
        }
    }

    private fun readBuildStateLocked(dir: File): HookBuildState? {
        val stateFile = File(File(dir, BUILD_DIR_NAME), BUILD_STATE_FILE_NAME)
        if (!stateFile.isFile) return null
        return runCatchingMeta {
            json.decodeFromString<HookBuildState>(stateFile.readText(Charsets.UTF_8))
        }
    }

    private fun collectSourceFilesLocked(srcRoot: File): List<Pair<String, File>> {
        if (!srcRoot.isDirectory) return emptyList()
        return srcRoot.walkTopDown()
            .filter { it.isFile && it.extension == "java" }
            .map { file ->
                val rel = file.relativeTo(srcRoot).path.replace(File.separatorChar, '/')
                rel to file
            }
            .sortedBy { it.first }
            .toList()
    }

    private fun computeSourceHashLocked(srcRoot: File, toolchainFingerprint: String): String? {
        val files = collectSourceFilesLocked(srcRoot)
        return computeSourceHashFromFiles(files, toolchainFingerprint)
    }

    private fun computeSourceHashFromFiles(
        files: List<Pair<String, File>>,
        toolchainFingerprint: String
    ): String? {
        if (files.isEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(toolchainFingerprint.toByteArray(Charsets.UTF_8))
        digest.update(0)
        for ((relPath, file) in files) {
            digest.update(relPath.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(file.readBytes())
            digest.update(0)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readCrashLoopMap(): Map<String, CrashLoopState> {
        if (!crashLoopFile.isFile) return emptyMap()
        return runCatchingMeta {
            json.decodeFromString<Map<String, CrashLoopState>>(crashLoopFile.readText(Charsets.UTF_8))
        } ?: emptyMap()
    }

    private fun writeCrashLoopMap(map: Map<String, CrashLoopState>) {
        rootDir.mkdirs()
        writeTextAtomic(crashLoopFile, json.encodeToString(map))
    }

    // WHY: 熔断按进程计，按包聚合会让多进程正常拉取凑成伪崩溃循环
    private fun crashKey(suiteName: String, packageName: String, processName: String): String =
        "$suiteName::$packageName::$processName"

    private fun crashKeyPrefix(suiteName: String, packageName: String): String =
        "$suiteName::$packageName::"

    private fun validateSuiteName(name: String) {
        require(isValidSuiteName(name)) {
            "Invalid patch suite name '$name': use 1-64 characters matching [a-zA-Z0-9][a-zA-Z0-9_-]*"
        }
    }

    private fun writeTextAtomic(target: File, text: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(text, Charsets.UTF_8)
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

    companion object {
        const val HOOKS_DIR_NAME = "hooks"
        const val EVENTS_DIR_NAME = "events"
        const val SRC_DIR_NAME = "src"
        const val BUILD_DIR_NAME = "build"
        const val MANIFEST_FILE_NAME = "hook.json"
        const val BUILD_STATE_FILE_NAME = "build_state.json"
        const val DEX_FILE_NAME = "classes.dex"
        const val CRASH_LOOP_FILE_NAME = "crash_loop.json"
        const val MAX_PULL_TOTAL_BYTES = 512 * 1024

        private val SUITE_NAME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}$")

        fun isValidSuiteName(name: String): Boolean = SUITE_NAME_REGEX.matches(name)

        fun isSafePackageId(id: String): Boolean =
            id.isNotBlank() && !id.contains('/') && !id.contains('\\') && !id.contains("..")
    }
}
