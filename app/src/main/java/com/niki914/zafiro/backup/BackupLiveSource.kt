package com.niki914.zafiro.backup

import android.content.Context
import com.niki914.store.StoreDescriptorRegistry
import com.niki914.zafiro.api.util.tryOrNull
import com.niki914.zafiro.conversation.ConversationEntity
import com.niki914.zafiro.conversation.ConversationEntryEntity
import com.niki914.zafiro.conversation.ConversationRepository
import com.niki914.zafiro.repo.SkillApi
import com.niki914.zafiro.repo.SkillPathResolver
import com.niki914.zafiro.mod.dynamic.HookStore
import com.niki914.zafiro.repo.XRepo
import com.niki914.zafiro.service.requireService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal object BackupLiveSource {

    // WHY: includeEntries=false keeps conversation headers (small) but streams entries via conversationPager().
    suspend fun read(
        groups: Set<BackupGroup> = BackupGroup.entries.toSet(),
        includeEntries: Boolean = true,
    ): BackupSnapshot = withContext(Dispatchers.IO) {
        val context = XRepo.context()
        val includeConversations = BackupGroup.Conversations in groups
        val includeConfig = BackupGroup.Config in groups
        val includeTools = BackupGroup.Tools in groups
        val includeSkills = BackupGroup.Skills in groups
        val includeExecutionRules = BackupGroup.ExecutionRules in groups
        val includeTakeoverRules = BackupGroup.TakeoverRules in groups
        val includeMaskingRules = BackupGroup.MaskingRules in groups
        val includeHooks = BackupGroup.Hooks in groups

        val (conversations, entries) = if (includeConversations) {
            val repository = requireService<ConversationRepository>()
            val headers = repository.backupConversations().map { it.toBackup() }
            val rows = if (includeEntries) {
                val collected = mutableListOf<EntryBackup>()
                PageWalker(repository).forEachPage { page -> collected += page }
                collected
            } else {
                emptyList()
            }
            headers to rows
        } else {
            emptyList<ConversationBackup>() to emptyList<EntryBackup>()
        }
        val skillsRoot = File(context.filesDir, SkillApi.SKILLS_DIR_NAME)
        val imageRoot = File(context.filesDir, IMAGE_CACHE_DIR)
        BackupSnapshot(
            appStateJson = readJsonIf(includeConfig || includeConversations, StoreDescriptorRegistry.APP_STATE_ID),
            uiStylesJson = readJsonIf(includeConfig, StoreDescriptorRegistry.UI_STYLES_ID),
            modelsJson = readJsonIf(includeConfig, StoreDescriptorRegistry.LLM_CONFIGS_ID),
            memoryJson = readJsonIf(includeConversations, StoreDescriptorRegistry.AGENT_MAIN_MEMORY_ID),
            mcpServersJson = readJsonIf(includeTools, StoreDescriptorRegistry.TOOLS_MCP_SERVERS_ID),
            mcpServiceJson = readJsonIf(includeTools, StoreDescriptorRegistry.TOOLS_MCP_SERVICE_ID),
            builtinToolsJson = readJsonIf(includeTools, StoreDescriptorRegistry.TOOLS_BUILTIN_ID),
            pyToolsJson = readJsonIf(includeTools, StoreDescriptorRegistry.TOOLS_PY_ID),
            textActionsJson = readJsonIf(includeTools, StoreDescriptorRegistry.TOOLS_TEXT_ACTIONS_ID),
            quickPromptsJson = readJsonIf(includeTools, StoreDescriptorRegistry.PROMPTS_QUICK_ID),
            executionRulesJson = readJsonIf(includeExecutionRules, StoreDescriptorRegistry.RULES_EXECUTION_ID),
            takeoverRulesJson = readJsonIf(includeTakeoverRules, StoreDescriptorRegistry.RULES_TAKEOVER_ID),
            maskingRulesJson = readJsonIf(includeMaskingRules, StoreDescriptorRegistry.RULES_MASKING_ID),
            skillsStatusJson = if (includeSkills) readStatus(skillsRoot) else EMPTY_STATUS,
            skills = if (includeSkills) readSkills(context, skillsRoot) else emptyList(),
            hooks = if (includeHooks) readHooks(HookStore(File(context.filesDir, "dynamic_hooks")).hooksDir) else emptyList(),
            conversations = conversations,
            entries = entries,
            readImage = { path -> readCachedImage(imageRoot, path) },
            pyInstallApkDir = File(context.filesDir, "downloads/py_install_apk").absolutePath,
            pyDownloadFileDir = File(context.filesDir, "downloads/py_download_file").absolutePath,
        )
    }

    fun conversationPager(): ConversationPager = PageWalker(requireService<ConversationRepository>())

    private class PageWalker(private val repository: ConversationRepository) : ConversationPager {
        override suspend fun conversations(): List<ConversationBackup> =
            repository.backupConversations().map { it.toBackup() }

        override suspend fun forEachPage(block: suspend (List<EntryBackup>) -> Unit) {
            var afterConversationId = ""
            var afterId = ""
            while (true) {
                val page = repository.backupEntryPage(afterConversationId, afterId, PAGE_SIZE)
                if (page.isEmpty()) return
                block(page.map { it.toBackup() })
                val last = page.last()
                afterConversationId = last.conversationId
                afterId = last.id
            }
        }
    }

    private suspend fun readJsonIf(include: Boolean, id: String): String =
        if (include) XRepo.readJson(id) else "{}"

    private fun readStatus(skillsRoot: File): String {
        val root = tryOrNull { skillsRoot.canonicalFile } ?: return EMPTY_STATUS
        val file = tryOrNull { File(root, STATUS_FILE).canonicalFile } ?: return EMPTY_STATUS
        if (file.parentFile?.path != root.path || !file.isFile) return EMPTY_STATUS
        return tryOrNull { file.readText(Charsets.UTF_8) } ?: EMPTY_STATUS
    }

    private fun readSkills(context: Context, skillsRoot: File): List<SkillSnapshot> {
        return SkillPathResolver(skillsRoot).scanSkillFiles().map { resolved ->
            SkillSnapshot(
                id = resolved.id,
                files = readFileTree(resolved.skillDir),
                bundledSkillMd = bundledSkill(context, resolved.id),
            )
        }
    }

    private fun bundledSkill(context: Context, id: String): ByteArray? {
        if (id.contains('/')) return null
        return tryOrNull {
            context.assets.open("$SKILL_ASSET_DIR/$id/SKILL.md").use { it.readBytes() }
        }
    }

    private fun readHooks(hooksRoot: File): List<HookSuiteSnapshot> {
        val root = tryOrNull { hooksRoot.canonicalFile } ?: return emptyList()
        if (!root.isDirectory) return emptyList()
        val dirs = tryOrNull { root.listFiles()?.sortedBy { it.name } } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            if (!HookStore.isValidSuiteName(dir.name)) return@mapNotNull null
            val suiteDir = tryOrNull { dir.canonicalFile } ?: return@mapNotNull null
            if (!suiteDir.isDirectory || !staysInside(root, suiteDir)) return@mapNotNull null
            val manifest = File(suiteDir, HookStore.MANIFEST_FILE_NAME)
            if (!manifest.isFile) return@mapNotNull null
            val manifestBytes = tryOrNull { manifest.readBytes() } ?: return@mapNotNull null
            val files = linkedMapOf(HookStore.MANIFEST_FILE_NAME to manifestBytes)
            readFileTree(File(suiteDir, HookStore.SRC_DIR_NAME)).forEach { (relative, bytes) ->
                files["${HookStore.SRC_DIR_NAME}/$relative"] = bytes
            }
            HookSuiteSnapshot(name = dir.name, files = files)
        }
    }

    private fun readFileTree(dir: File): Map<String, ByteArray> {
        val root = tryOrNull { dir.canonicalFile } ?: return emptyMap()
        val out = linkedMapOf<String, ByteArray>()
        val files = tryOrNull {
            root.walkTopDown()
                .onEnter { entered -> staysInside(root, entered) }
                .filter { it.isFile }
                .toList()
        } ?: return emptyMap()
        files.forEach { file ->
            val canonical = tryOrNull { file.canonicalFile } ?: return@forEach
            if (!staysInside(root, canonical)) return@forEach
            val relative = canonical.relativeTo(root).invariantSeparatorsPath
            if (!safeRelative(relative)) return@forEach
            val bytes = tryOrNull { canonical.readBytes() } ?: return@forEach
            out[relative] = bytes
        }
        return out
    }

    private fun readCachedImage(imageRoot: File, path: String): ByteArray? {
        val root = tryOrNull { imageRoot.canonicalFile } ?: return null
        val file = tryOrNull { File(path).canonicalFile } ?: return null
        if (!file.isFile || !staysInside(root, file)) return null
        return tryOrNull { file.readBytes() }
    }

    private fun staysInside(root: File, file: File): Boolean {
        val canonical = tryOrNull { file.canonicalFile } ?: return false
        return canonical.path == root.path || canonical.path.startsWith(root.path + File.separator)
    }
}

private const val PAGE_SIZE = 256
private const val IMAGE_CACHE_DIR = "image_cache"
private const val SKILL_ASSET_DIR = "skills"
private const val STATUS_FILE = "status.json"
private const val EMPTY_STATUS = """{"enabled":{}}"""

private fun ConversationEntity.toBackup(): ConversationBackup {
    return ConversationBackup(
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
        rootId = rootId,
        parentId = parentId,
        forkTurn = forkTurn,
    )
}

private fun ConversationEntryEntity.toBackup(): EntryBackup {
    return EntryBackup(
        conversationId = conversationId,
        id = id,
        parentId = parentId,
        timestamp = timestamp,
        messageJson = messageJson,
    )
}
