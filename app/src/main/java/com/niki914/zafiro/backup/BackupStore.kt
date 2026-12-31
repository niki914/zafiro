package com.niki914.zafiro.backup

import android.content.Context
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.zafiro.api.util.tryOrNull
import com.niki914.zafiro.conversation.ConversationEntity
import com.niki914.zafiro.conversation.ConversationEntryEntity
import com.niki914.zafiro.conversation.ConversationRepository
import com.niki914.zafiro.app.ui.model.ThemeController
import com.niki914.zafiro.repo.SkillApi
import com.niki914.zafiro.mod.dynamic.HookStore
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File
import java.nio.file.Files

internal data class ConversationEntryBatch(
    val entries: List<EntryBackup>,
    val images: Map<String, ByteArray> = emptyMap(),
)

internal interface BackupStore {
    suspend fun read(groups: Set<BackupGroup> = BackupGroup.entries.toSet()): BackupSnapshot

    suspend fun readLight(groups: Set<BackupGroup>): BackupSnapshot = read(groups)

    suspend fun writeSnapshotFile(
        groups: Set<BackupGroup>,
        nowMillis: Long,
        snapshot: BackupSnapshot,
        file: File,
    ) {
        BackupExporter.export(
            BackupRequest(groups = groups, includeSecrets = true, createdAtMillis = nowMillis),
            snapshot,
            file,
        )
    }

    suspend fun writeConversationsStreaming(
        conversations: List<ConversationBackup>,
        deleteIds: List<String>,
        appStateJson: suspend () -> String,
        entries: Flow<ConversationEntryBatch>,
    ) {
        val collected = mutableListOf<EntryBackup>()
        val images = linkedMapOf<String, ByteArray>()
        entries.collect { batch ->
            collected += batch.entries
            images.putAll(batch.images)
        }
        writeConversations(conversations, collected, deleteIds, appStateJson(), images)
    }
    fun contextForDb(): Context? = null
    suspend fun writeConversationsFromDb(
        sourceDb: File,
        replaceSame: Boolean,
        conversations: List<ConversationBackup>,
        deleteIds: List<String>,
        appStateJson: String,
        streamEntries: (
            emit: (
                conversationId: String,
                id: String,
                parentId: String?,
                timestamp: Long,
                messageJson: String,
            ) -> Unit,
        ) -> Unit,
    ): Unit = error("db import unsupported")
    fun imageDir(): File
    fun scratchDir(): File
    suspend fun writeDocument(partition: BackupPartition, json: String)
    suspend fun writeConversations(
        conversations: List<ConversationBackup>,
        entries: List<EntryBackup>,
        deleteIds: List<String>,
        appStateJson: String,
        imageFiles: Map<String, ByteArray>,
    )
    suspend fun writeSkills(
        statusJson: String,
        skills: List<SkillSnapshot>,
        deleteIds: List<String>,
    )
    suspend fun writeHooks(
        suites: List<HookSuiteSnapshot>,
        deleteIds: List<String>,
    )
}

internal fun BackupPartition.storeId(): String? {
    return when (this) {
        BackupPartition.Memory -> StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID
        BackupPartition.Models -> StoreDescriptorRegistry.LLM_CONFIGS_ID
        BackupPartition.Preferences -> StoreDescriptorRegistry.APP_STATE_ID
        BackupPartition.UiStyles -> StoreDescriptorRegistry.UI_STYLES_ID
        BackupPartition.McpServers -> StoreDescriptorRegistry.TOOLS_MCP_SERVERS_ID
        BackupPartition.McpService -> StoreDescriptorRegistry.TOOLS_MCP_SERVICE_ID
        BackupPartition.BuiltinTools -> StoreDescriptorRegistry.TOOLS_BUILTIN_ID
        BackupPartition.PyTools -> StoreDescriptorRegistry.TOOLS_PY_ID
        BackupPartition.TextActions -> StoreDescriptorRegistry.TOOLS_TEXT_ACTIONS_ID
        BackupPartition.QuickPrompts -> StoreDescriptorRegistry.PROMPTS_QUICK_ID
        BackupPartition.ExecutionRules -> StoreDescriptorRegistry.RULES_EXECUTION_ID
        BackupPartition.TakeoverRules -> StoreDescriptorRegistry.RULES_TAKEOVER_ID
        BackupPartition.MaskingRules -> StoreDescriptorRegistry.RULES_MASKING_ID
        BackupPartition.Conversations, BackupPartition.Skills, BackupPartition.Hooks -> null
    }
}

internal fun writeImageIfAbsent(imageDir: File, path: String, bytes: ByteArray): Boolean {
    val root = imageDir.canonicalFile
    root.mkdirs()
    val file = File(path).canonicalFile
    if (!staysInside(root, file)) error("image path escapes cache")
    if (file.isFile) return false
    file.parentFile?.mkdirs()
    file.writeBytes(bytes)
    return true
}

internal fun writeSkillTree(
    skillsRoot: File,
    statusJson: String,
    skills: List<SkillSnapshot>,
    deleteIds: List<String>,
) {
    val root = skillsRoot.canonicalFile
    root.mkdirs()
    deleteIds.forEach { id -> deleteSkillDir(root, id) }
    skills.forEach { skill ->
        if (!safeSkillId(skill.id)) return@forEach
        deleteSkillDir(root, skill.id)
        skill.files.forEach { (relative, bytes) ->
            if (!safeRelative(relative)) return@forEach
            val target = File(root, "${skill.id}/$relative").canonicalFile
            if (!staysInside(root, target)) return@forEach
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
    }
    val statusFile = tryOrNull { File(root, "status.json").canonicalFile } ?: error("status")
    if (statusFile.parentFile?.path != root.path) error("status escapes skills root")
    statusFile.writeText(statusJson, Charsets.UTF_8)
}

internal fun writeHookTree(
    hooksRoot: File,
    suites: List<HookSuiteSnapshot>,
    deleteIds: List<String>,
) {
    val root = hooksRoot.canonicalFile
    root.mkdirs()
    deleteIds.forEach { name -> deleteHookDir(root, name) }
    suites.forEach { suite ->
        if (!HookStore.isValidSuiteName(suite.name)) return@forEach
        deleteHookDir(root, suite.name)
        suite.files.forEach { (relative, bytes) ->
            if (!safeHookFile(relative)) return@forEach
            val target = File(root, "${suite.name}/$relative").canonicalFile
            if (!staysInside(root, target)) return@forEach
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
    }
}

internal class LiveBackupStore(
    private val context: Context,
) : BackupStore {
    override suspend fun read(groups: Set<BackupGroup>): BackupSnapshot = BackupLiveSource.read(groups)

    override suspend fun readLight(groups: Set<BackupGroup>): BackupSnapshot =
        BackupLiveSource.read(groups, includeEntries = false)

    override fun contextForDb(): Context = context

    override suspend fun writeSnapshotFile(
        groups: Set<BackupGroup>,
        nowMillis: Long,
        snapshot: BackupSnapshot,
        file: File,
    ) {
        BackupExporter.exportStreaming(
            BackupRequest(groups = groups, includeSecrets = true, createdAtMillis = nowMillis),
            snapshot,
            pager = null,
            output = file,
            dbExporter = LiveConversationDbExporter(context, requireService()),
            scratchDir = scratchDir(),
        )
    }

    override suspend fun writeConversationsFromDb(
        sourceDb: File,
        replaceSame: Boolean,
        conversations: List<ConversationBackup>,
        deleteIds: List<String>,
        appStateJson: String,
        streamEntries: (
            emit: (
                conversationId: String,
                id: String,
                parentId: String?,
                timestamp: Long,
                messageJson: String,
            ) -> Unit,
        ) -> Unit,
    ) {
        requireService<ConversationRepository>().applyBackupFromDb(
            sourceDbPath = sourceDb.absolutePath,
            deleteIds = deleteIds,
            replaceSame = replaceSame,
            conversations = conversations.map { it.toEntity() },
            streamEntries = streamEntries,
        )
        XRepo.writeJson(StoreDescriptorRegistry.APP_STATE_ID, appStateJson)
    }

    override suspend fun writeConversationsStreaming(
        conversations: List<ConversationBackup>,
        deleteIds: List<String>,
        appStateJson: suspend () -> String,
        entries: Flow<ConversationEntryBatch>,
    ) {
        val repository = requireService<ConversationRepository>()
        val entityBatches = entries.map { batch ->
            batch.images.forEach { (path, bytes) -> writeImageIfAbsent(imageDir(), path, bytes) }
            batch.entries.map { it.toEntity() }
        }
        repository.applyBackupStreaming(
            deleteIds = deleteIds,
            conversations = conversations.map { it.toEntity() },
            entryBatches = entityBatches,
        )
        XRepo.writeJson(StoreDescriptorRegistry.APP_STATE_ID, appStateJson())
    }

    override fun imageDir(): File = File(context.filesDir, IMAGE_CACHE_DIR)

    override fun scratchDir(): File = context.cacheDir

    override suspend fun writeDocument(partition: BackupPartition, json: String) {
        val storeId = partition.storeId() ?: error(partition.id)
        XRepo.writeJson(storeId, json)
    }

    override suspend fun writeConversations(
        conversations: List<ConversationBackup>,
        entries: List<EntryBackup>,
        deleteIds: List<String>,
        appStateJson: String,
        imageFiles: Map<String, ByteArray>,
    ) {
        imageFiles.forEach { (path, bytes) -> writeImageIfAbsent(imageDir(), path, bytes) }
        requireService<ConversationRepository>().applyBackup(
            deleteIds = deleteIds,
            conversations = conversations.map { it.toEntity() },
            entries = entries.map { it.toEntity() },
        )
        XRepo.writeJson(StoreDescriptorRegistry.APP_STATE_ID, appStateJson)
    }

    override suspend fun writeSkills(
        statusJson: String,
        skills: List<SkillSnapshot>,
        deleteIds: List<String>,
    ) {
        val root = File(context.filesDir, SkillApi.SKILLS_DIR_NAME)
        writeSkillTree(root, statusJson, skills, deleteIds)
    }

    override suspend fun writeHooks(
        suites: List<HookSuiteSnapshot>,
        deleteIds: List<String>,
    ) {
        val root = File(context.filesDir, "$DYNAMIC_HOOKS_DIR/${HookStore.HOOKS_DIR_NAME}")
        writeHookTree(root, suites, deleteIds)
    }
}

// WHY: reload in-memory settings and theme state after writing preference files.
internal suspend fun syncPreferenceRuntime() {
    XRepo.hydrateSettings()
    ThemeController.load()
}

private fun ConversationBackup.toEntity(): ConversationEntity {
    return ConversationEntity(
        id = id,
        title = title,
        titleEdited = titleEdited,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastMessagePreview = lastMessagePreview,
        turnCount = turnCount,
        leafId = leafId,
        configId = configId,
        hasUnread = hasUnread,
        rootId = rootId.ifBlank { id },
        parentId = parentId,
        forkTurn = forkTurn,
    )
}

private fun EntryBackup.toEntity(): ConversationEntryEntity {
    return ConversationEntryEntity(
        conversationId = conversationId,
        id = id,
        parentId = parentId,
        timestamp = timestamp,
        messageJson = messageJson,
    )
}

private fun deleteSkillDir(root: File, id: String) = deleteDir(root, id, ::safeSkillId)

private fun staysInside(root: File, file: File): Boolean {
    val canonical = tryOrNull { file.canonicalFile } ?: return false
    return canonical.path == root.path || canonical.path.startsWith(root.path + File.separator)
}

private fun deleteHookDir(root: File, name: String) = deleteDir(root, name, HookStore::isValidSuiteName)

private fun deleteDir(root: File, name: String, isValid: (String) -> Boolean) {
    if (!isValid(name)) return
    val dir = File(root, name)
    if (Files.isSymbolicLink(dir.toPath())) {
        dir.delete()
        return
    }
    val canonical = tryOrNull { dir.canonicalFile } ?: return
    if (!staysInside(root, canonical) || canonical.path == root.path) return
    if (canonical.isDirectory) canonical.deleteRecursively()
}

private const val DYNAMIC_HOOKS_DIR = "dynamic_hooks"
private const val IMAGE_CACHE_DIR = "image_cache"
