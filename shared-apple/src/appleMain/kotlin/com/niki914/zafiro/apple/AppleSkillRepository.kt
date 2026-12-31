package com.niki914.zafiro.apple

import com.niki914.zafiro.repo.SettingsJsonCodecUtils
import com.niki914.zafiro.repo.SkillFrontmatterParser
import com.niki914.zafiro.settings.model.RuntimeLoadedSkill
import com.niki914.zafiro.settings.model.RuntimeSkillMetadata
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeDirectory
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSFileTypeSymbolicLink
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import platform.posix.memcpy

sealed interface AppleSkillImportResult {
    data class Success(val skill: RuntimeSkillMetadata) : AppleSkillImportResult
    data object NoSkillFile : AppleSkillImportResult
    data class Conflict(val targetName: String) : AppleSkillImportResult
    data class Error(val message: String) : AppleSkillImportResult
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class AppleSkillRepository(
    skillsDir: String,
) {
    private val rawRoot = skillsDir.trimEnd('/')
    private val fileManager = NSFileManager.defaultManager
    private val parser = SkillFrontmatterParser()
    private val mutex = Mutex()

    private val statusFilePath: String
        get() = "$rawRoot/$STATUS_FILE_NAME"

    private val canonicalRoot: String
        get() = resolveSymlinks(rawRoot)

    suspend fun listAll(): List<RuntimeSkillMetadata> = withContext(Dispatchers.IO) {
        listAllSync()
    }

    suspend fun listEnabled(): List<RuntimeSkillMetadata> = withContext(Dispatchers.IO) {
        listAllSync().filter { it.enabled }
    }

    suspend fun load(id: String): RuntimeLoadedSkill? = withContext(Dispatchers.IO) {
        loadSync(id)
    }

    suspend fun seedDefaults(seedSkills: Map<String, String>) = withContext(Dispatchers.IO) {
        mutex.withLock { seedDefaultsSync(seedSkills) }
    }

    // WHY: startup seeds synchronously to avoid runBlocking on the main thread before first agent refresh.
    fun seedDefaultsSync(seedSkills: Map<String, String>) {
        if (seedSkills.isEmpty()) return
        ensureDirectory(rawRoot)
        for ((skillId, content) in seedSkills) {
            val normalized = skillId.trim()
            if (!isValidId(normalized)) continue
            reseedSingleSkill(normalized, content)
        }
    }

    suspend fun setEnabled(id: String, enabled: Boolean): List<RuntimeSkillMetadata> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val resolved = requireExisting(id)
                val next = readEnabledStates().toMutableMap()
                next[resolved.id] = enabled
                writeEnabledStates(next)
                listAllSync()
            }
        }

    suspend fun saveContent(id: String, content: String): RuntimeLoadedSkill =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val resolved = requireExisting(id)
                if (!writeUtf8Atomically(resolved.skillFile, content)) {
                    throw IllegalStateException("Failed to save skill '${resolved.id}'.")
                }
                loadSync(resolved.id)
                    ?: throw IllegalStateException("Failed to reload skill '${resolved.id}'.")
            }
        }

    suspend fun delete(id: String): List<RuntimeSkillMetadata> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val resolved = requireExisting(id)
            memScoped {
                val err = alloc<ObjCObjectVar<NSError?>>()
                val removed = fileManager.removeItemAtPath(resolved.skillFile, err.ptr)
                if (!removed && fileManager.fileExistsAtPath(resolved.skillFile)) {
                    throw IllegalStateException(
                        err.value?.localizedDescription ?: "Failed to delete skill."
                    )
                }
            }
            val nextStates = readEnabledStates().toMutableMap()
            nextStates.remove(resolved.id)
            writeEnabledStates(nextStates)
            cleanEmptySkillDirs(resolved.skillDir)
            listAllSync()
        }
    }

    suspend fun importSkill(
        sourceDirPath: String,
        overwrite: Boolean = false,
    ): AppleSkillImportResult = withContext(Dispatchers.IO) {
        mutex.withLock {
            val normalizedSource = sourceDirPath.trimEnd('/')
            val sourceSkillFile = "$normalizedSource/$SKILL_FILE_NAME"
            if (!isRegularFile(sourceSkillFile)) {
                return@withLock AppleSkillImportResult.NoSkillFile
            }
            val targetName = normalizedSource.substringAfterLast('/')
            if (!isValidImportName(targetName)) {
                return@withLock AppleSkillImportResult.Error("Invalid directory name: $targetName")
            }
            ensureDirectory(rawRoot)
            val targetDir = "$rawRoot/$targetName"
            val sourceCanonical = resolveSymlinks(normalizedSource)
            val targetCanonical = resolveSymlinks(targetDir)
            if (sourceCanonical == targetCanonical ||
                sourceCanonical.startsWith("$targetCanonical/") ||
                targetCanonical.startsWith("$sourceCanonical/")
            ) {
                return@withLock AppleSkillImportResult.Error(
                    "Source and target directories overlap: $targetName"
                )
            }
            val exists = fileManager.fileExistsAtPath(targetDir)
            if (exists && !overwrite) {
                return@withLock AppleSkillImportResult.Conflict(targetName)
            }
            val backupDir = if (exists && overwrite) {
                val backupPath = "$rawRoot/.$targetName.bak-${NSUUID().UUIDString}"
                val moveError = memScoped {
                    val err = alloc<ObjCObjectVar<NSError?>>()
                    val moved = fileManager.moveItemAtPath(targetDir, backupPath, err.ptr)
                    if (moved) null else (err.value?.localizedDescription ?: "Move failed")
                }
                if (moveError != null) {
                    return@withLock AppleSkillImportResult.Error(
                        "Failed to replace existing skill: $moveError"
                    )
                }
                backupPath
            } else {
                null
            }
            val copyError = memScoped {
                val err = alloc<ObjCObjectVar<NSError?>>()
                val copied = fileManager.copyItemAtPath(normalizedSource, targetDir, err.ptr)
                if (copied) null else (err.value?.localizedDescription ?: "Copy failed")
            }
            if (copyError != null || !isRegularFile("$targetDir/$SKILL_FILE_NAME")) {
                if (fileManager.fileExistsAtPath(targetDir)) {
                    fileManager.removeItemAtPath(targetDir, null)
                }
                if (backupDir != null) {
                    fileManager.moveItemAtPath(backupDir, targetDir, null)
                }
                return@withLock AppleSkillImportResult.Error(
                    copyError ?: "Copy failed: unable to read source directory"
                )
            }
            val resolved = resolveSkillFile(targetName)
            val metadata = resolved?.let { metadataFor(it, readEnabledStates()) }
            if (metadata == null) {
                fileManager.removeItemAtPath(targetDir, null)
                if (backupDir != null) {
                    fileManager.moveItemAtPath(backupDir, targetDir, null)
                }
                AppleSkillImportResult.Error("Imported skill is invalid: $targetName")
            } else {
                if (backupDir != null) {
                    fileManager.removeItemAtPath(backupDir, null)
                }
                AppleSkillImportResult.Success(metadata)
            }
        }
    }

    private fun reseedSingleSkill(skillId: String, content: String) {
        val targetDir = "$rawRoot/$skillId"
        val skillFile = "$targetDir/$SKILL_FILE_NAME"
        val seedFile = "$targetDir/$SEED_MARKER_FILE_NAME"
        val attrs = fileManager.attributesOfItemAtPath(targetDir, null)
        val isDir = attrs?.get(NSFileType) as? String == NSFileTypeDirectory
        if (isDir) {
            val marker = if (isRegularFile(seedFile)) readUtf8(seedFile)?.trim() else null
            val currentHash = if (isRegularFile(skillFile)) sha256FileHex(skillFile) else null
            val unmodified = marker == null || (currentHash != null && marker == currentHash)
            if (!unmodified) return
        } else {
            if (!ensureDirectory(targetDir)) return
        }
        if (writeUtf8Atomically(skillFile, content)) {
            val hash = sha256Hex(content.encodeToByteArray())
            writeUtf8Atomically(seedFile, hash)
        }
    }

    private fun listAllSync(): List<RuntimeSkillMetadata> {
        val states = readEnabledStates()
        val candidates = scanSkillFiles()
        return candidates.mapNotNull { metadataFor(it, states) }
    }

    private fun loadSync(id: String): RuntimeLoadedSkill? {
        val resolved = resolveSkillFile(id) ?: return null
        if (!isRegularFile(resolved.skillFile)) return null
        val content = readUtf8(resolved.skillFile) ?: return null
        val parsed = parser.parse(resolved.id, content)
        val enabled = readEnabledStates()[resolved.id] ?: true
        return RuntimeLoadedSkill(
            id = resolved.id,
            name = parsed.name,
            description = parsed.description,
            relativePath = resolved.relativePath,
            absolutePath = resolveSymlinks(resolved.skillFile),
            absoluteDir = resolveSymlinks(resolved.skillDir),
            content = content,
            enabled = enabled,
        )
    }

    private fun metadataFor(
        resolved: ResolvedSkill,
        states: Map<String, Boolean>,
    ): RuntimeSkillMetadata? {
        val content = readUtf8(resolved.skillFile) ?: return null
        val parsed = parser.parse(resolved.id, content)
        return RuntimeSkillMetadata(
            id = resolved.id,
            name = parsed.name,
            description = parsed.description,
            relativePath = resolved.relativePath,
            absolutePath = resolveSymlinks(resolved.skillFile),
            absoluteDir = resolveSymlinks(resolved.skillDir),
            enabled = states[resolved.id] ?: true,
        )
    }

    private fun requireExisting(id: String): ResolvedSkill {
        val normalized = id.trim()
        require(isValidId(normalized)) { "Invalid skill id." }
        val resolved = resolveSkillFile(normalized)
            ?: throw IllegalArgumentException("Invalid skill id.")
        if (!isRegularFile(resolved.skillFile)) {
            throw IllegalArgumentException("Skill not found.")
        }
        return resolved
    }

    private fun scanSkillFiles(): List<ResolvedSkill> {
        val firstLevel = listDirectoryNames(rawRoot)
        val ids = buildList {
            for (first in firstLevel) {
                val firstPath = "$rawRoot/$first"
                if (!isDirectoryNotSymlink(firstPath)) continue
                if (isRegularFile("$firstPath/$SKILL_FILE_NAME")) {
                    add(first)
                }
                for (second in listDirectoryNames(firstPath)) {
                    val secondPath = "$firstPath/$second"
                    if (!isDirectoryNotSymlink(secondPath)) continue
                    if (isRegularFile("$secondPath/$SKILL_FILE_NAME")) {
                        add("$first/$second")
                    }
                }
            }
        }
        return ids.mapNotNull(::resolveSkillFile).sortedBy { it.id }
    }

    private fun resolveSkillFile(id: String): ResolvedSkill? {
        val normalized = id.trim()
        if (!isValidId(normalized)) return null
        val skillDir = "$rawRoot/$normalized"
        val skillFile = "$skillDir/$SKILL_FILE_NAME"
        if (containsSymbolicLink(normalized)) return null
        val root = canonicalRoot
        val target = resolveSymlinks(skillFile)
        if (target != root && !target.startsWith("$root/")) return null
        return ResolvedSkill(
            id = normalized,
            relativePath = "$normalized/$SKILL_FILE_NAME",
            skillDir = skillDir,
            skillFile = skillFile,
        )
    }

    private fun containsSymbolicLink(normalizedId: String): Boolean {
        val segments = normalizedId.split('/')
        var current = rawRoot
        for (segment in segments) {
            current = "$current/$segment"
            if (isSymbolicLink(current)) return true
        }
        return isSymbolicLink("$current/$SKILL_FILE_NAME")
    }

    private fun cleanEmptySkillDirs(startDir: String) {
        val root = canonicalRoot
        var current = startDir
        while (true) {
            val resolved = resolveSymlinks(current)
            if (resolved == root || !resolved.startsWith("$root/")) return
            val entries = listDirectoryNames(current)
            if (entries.isNotEmpty()) return
            if (!fileManager.removeItemAtPath(current, null)) return
            current = current.substringBeforeLast('/', "")
            if (current.isEmpty()) return
        }
    }

    private fun readEnabledStates(): Map<String, Boolean> {
        if (!isRegularFile(statusFilePath)) return emptyMap()
        val text = readUtf8(statusFilePath) ?: return emptyMap()
        val root = SettingsJsonCodecUtils.parseObject(text)
        val enabled = with(SettingsJsonCodecUtils) { root.obj("enabled") } ?: return emptyMap()
        return enabled.mapNotNull { (id, value) ->
            val flag = (value as? JsonPrimitive)?.booleanOrNull ?: return@mapNotNull null
            id to flag
        }.toMap()
    }

    private fun writeEnabledStates(states: Map<String, Boolean>) {
        ensureDirectory(rawRoot)
        val sorted = states.entries.sortedBy { it.key }.associate { it.key to JsonPrimitive(it.value) }
        val json = JsonObject(mapOf("enabled" to JsonObject(sorted))).toString()
        if (!writeUtf8Atomically(statusFilePath, json)) {
            throw IllegalStateException("Failed to persist skill enabled states.")
        }
    }

    private fun isValidId(id: String): Boolean {
        if (id.isBlank() || id.startsWith("/") || id.contains('\\')) return false
        val segments = id.split('/')
        if (segments.size !in 1..2) return false
        if (segments.any { it.isBlank() || it == "." || it == ".." }) return false
        if (segments.first() == STATUS_FILE_NAME) return false
        return true
    }

    private fun isValidImportName(name: String): Boolean {
        return name.isNotBlank() &&
            !name.contains('/') &&
            !name.contains('\\') &&
            name != "." &&
            name != ".." &&
            name != STATUS_FILE_NAME
    }

    private fun listDirectoryNames(path: String): List<String> {
        val raw = fileManager.contentsOfDirectoryAtPath(path, null) ?: return emptyList()
        return raw.mapNotNull { it as? String }
    }

    private fun isRegularFile(path: String): Boolean {
        val attrs = fileManager.attributesOfItemAtPath(path, null) ?: return false
        return attrs[NSFileType] as? String == NSFileTypeRegular
    }

    private fun isDirectoryNotSymlink(path: String): Boolean {
        val attrs = fileManager.attributesOfItemAtPath(path, null) ?: return false
        return attrs[NSFileType] as? String == NSFileTypeDirectory
    }

    private fun isSymbolicLink(path: String): Boolean {
        val attrs = fileManager.attributesOfItemAtPath(path, null) ?: return false
        return attrs[NSFileType] as? String == NSFileTypeSymbolicLink
    }

    private fun ensureDirectory(path: String): Boolean {
        return fileManager.createDirectoryAtPath(path, true, null, null)
    }

    private fun resolveSymlinks(path: String): String {
        val url = NSURL.fileURLWithPath(path)
        return (url.URLByResolvingSymlinksInPath?.path ?: path).trimEnd('/')
    }

    private fun readUtf8(path: String): String? {
        return NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)
    }

    private fun writeUtf8Atomically(path: String, content: String): Boolean {
        val bytes = content.encodeToByteArray()
        val data = if (bytes.isEmpty()) {
            NSData()
        } else {
            bytes.usePinned { pinned ->
                NSData.create(bytes = pinned.addressOf(0), length = bytes.size.convert())
            }
        }
        return data.writeToFile(path, atomically = true)
    }

    private fun sha256FileHex(path: String): String? {
        val data = NSData.dataWithContentsOfFile(path) ?: return null
        val sizeLong = data.length.toLong()
        if (sizeLong < 0L || sizeLong > Int.MAX_VALUE.toLong()) return null
        val size = sizeLong.toInt()
        if (size == 0) return sha256Hex(ByteArray(0))
        val src = data.bytes ?: return null
        val bytes = ByteArray(size)
        bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), src, data.length) }
        return sha256Hex(bytes)
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        if (bytes.isEmpty()) {
            digest.usePinned { dst -> CC_SHA256(null, 0u, dst.addressOf(0)) }
        } else {
            bytes.usePinned { src ->
                digest.usePinned { dst ->
                    CC_SHA256(src.addressOf(0), bytes.size.convert(), dst.addressOf(0))
                }
            }
        }
        val sb = StringBuilder(digest.size * 2)
        for (byte in digest) {
            val value = byte.toInt()
            sb.append(HEX_DIGITS[(value ushr 4) and 0x0F])
            sb.append(HEX_DIGITS[value and 0x0F])
        }
        return sb.toString()
    }

    private data class ResolvedSkill(
        val id: String,
        val relativePath: String,
        val skillDir: String,
        val skillFile: String,
    )

    companion object {
        const val SKILL_FILE_NAME = "SKILL.md"
        const val SEED_MARKER_FILE_NAME = ".seed"
        const val STATUS_FILE_NAME = "status.json"
        private const val HEX_DIGITS = "0123456789abcdef"
    }
}
