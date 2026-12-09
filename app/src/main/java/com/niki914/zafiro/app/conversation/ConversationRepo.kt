package com.niki914.zafiro.app.conversation

import android.content.Context
import com.niki914.logging.Logger
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.zafiro.api.AgentManager
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.DraftImage
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.text.FilesBlock
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.app.R
import com.niki914.zafiro.app.conversation.ConversationRepo.getConversation
import com.niki914.zafiro.service.findService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

enum class ForkKind {
    Fork,
    Regenerate,
    Rewind,
}

// WHY: Fork keeps the whole turn with an empty draft; Regenerate/Rewind truncate before the turn and return stripped text/files for draft refill.
data class ForkResult(
    val newConversationId: String,
    val promptText: String = "",
    val images: List<Attachment> = emptyList(),
    val files: List<FileRef> = emptyList(),
)

object ConversationRepo {
    private const val LOG_TAG = "niki914_zafiro_ConversationRepo"
    private const val SNAPSHOT_VERSION = 1
    private const val IMAGE_CACHE_DIR_NAME = "image_cache"
    private const val DEFAULT_ORPHAN_GRACE_PERIOD_MS = 5 * 60 * 1000L
    private val IMAGE_CACHE_REGEX = Regex("""image_cache[/\\]+([a-zA-Z0-9_.-]+)""")
    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile
    private var database: ConversationDatabase? = null

    @Volatile
    private var imageCacheDir: File? = null

    internal var cleanupScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal var lastCleanupJob: Job? = null

    @Volatile
    private var forkTitleFormat = "Fork · %1\$s"

    @Volatile
    private var rewindTitleFormat = "Rewind · %1\$s"

    fun init(context: Context) {
        imageCacheDir = File(context.applicationContext.filesDir, IMAGE_CACHE_DIR_NAME)
        if (database != null) return
        synchronized(this) {
            if (database == null) {
                database = buildConversationDatabase(context.applicationContext)
                // WHY: Robolectric 4.13 + AGP 9 throws Bad identifier on getString; fall back to defaults in tests.
                forkTitleFormat = runCatching {
                    context.getString(R.string.conversation_fork_title)
                }.getOrDefault(forkTitleFormat)
                rewindTitleFormat = runCatching {
                    context.getString(R.string.conversation_rewind_title)
                }.getOrDefault(rewindTitleFormat)
            }
        }
    }

    fun observeConversations(): Flow<List<ConversationSummary>> {
        return dao().observeLatestBranches().map { rows ->
            rows.map { it.toSummary() }
        }
    }

    suspend fun branchGroup(conversationId: String): List<ConversationSummary> {
        val row = dao().getConversation(conversationId) ?: return emptyList()
        val group = dao().listBranchGroup(row.rootId.ifBlank { row.id })
        return if (group.size <= 1) emptyList() else group.map { it.toSummary() }
    }

    suspend fun latestBranchId(rootId: String): String? = dao().latestBranch(rootId)?.id

    // WHY: createConversation uses ABORT conflict strategy, so callers check exists() without loading the full snapshot.
    suspend fun exists(id: String): Boolean = dao().getConversation(id) != null

    suspend fun getConversation(id: String): ConversationRecord? {
        val startedAtMs = System.currentTimeMillis()
        val conversation = dao().getConversation(id)
        if (conversation == null) {
            Logger.d(
                LOG_TAG,
                "get conversation id=$id notFound " +
                        "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
            return null
        }
        val snapshot = readSnapshot(id, conversation.leafId)
        return ConversationRecord(
            summary = conversation.toSummary(),
            draftText = "",
            snapshot = snapshot,
            configId = conversation.configId,
        ).also {
            Logger.i(
                LOG_TAG,
                "get conversation id=$id entries=${snapshot.entries.size} " +
                        "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
            )
        }
    }

    suspend fun createConversation(
        id: String,
        firstUserInput: String,
        title: String? = null,
        configId: String = "",
        now: Long = System.currentTimeMillis(),
    ): String {
        val startedAtMs = System.currentTimeMillis()
        val finalTitle = title?.takeIf { it.isNotBlank() }
            ?: ConversationFormatter.titleFromFirstInput(firstUserInput)
        val titleEdited = title?.isNotBlank() == true
        dao().insertConversation(
            ConversationEntity(
                id = id,
                title = finalTitle,
                titleEdited = titleEdited,
                createdAt = now,
                updatedAt = now,
                lastMessagePreview = ConversationFormatter.previewFromText(firstUserInput),
                turnCount = 0,
                draftText = "",
                leafId = null,
                configId = configId,
                rootId = id,
                parentId = null,
                forkTurn = null,
            ),
        )
        Logger.i(
            LOG_TAG,
            "conversation created id=$id " +
                    "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
        )
        return id
    }

    suspend fun forkAtTurn(
        sourceId: String,
        turnIndex: Int,
        kind: ForkKind,
        now: Long = System.currentTimeMillis(),
    ): ForkResult? {
        val startedAtMs = System.currentTimeMillis()
        val source = dao().getConversation(sourceId) ?: return null

        val projected = ConversationFormatter.projectLeaf(
            dao().listEntries(sourceId).mapNotNull { it.toConversationEntry() },
            source.leafId,
        )
        val userEntryIndex = projected.indexOfUserTurn(turnIndex)
        if (userEntryIndex < 0) return null
        val keepEntryCount = when (kind) {
            ForkKind.Fork -> projected.indexOfNextUserTurn(userEntryIndex + 1) ?: projected.size
            ForkKind.Regenerate, ForkKind.Rewind -> userEntryIndex
        }
        val truncated = projected.take(keepEntryCount)

        val newId = UUID.randomUUID().toString()
        val isRegenerate = kind == ForkKind.Regenerate
        val titleFormat = when (kind) {
            ForkKind.Fork -> forkTitleFormat
            ForkKind.Regenerate, ForkKind.Rewind -> rewindTitleFormat
        }
        // WHY: only Regenerate joins the source branch group (sharing title); Fork and Rewind start independent roots.
        val rootId = if (isRegenerate) source.rootId.ifBlank { source.id } else newId
        val parentId = if (isRegenerate) source.id else null
        val forkTurn = if (isRegenerate) turnIndex else null
        val preview = ConversationFormatter.previewFromEntries(truncated)

        dao().forkConversationTransaction(
            conversation = ConversationEntity(
                id = newId,
                title = if (isRegenerate) {
                    source.title
                } else {
                    String.format(titleFormat, source.title)
                },
                titleEdited = source.titleEdited || !isRegenerate,
                createdAt = now,
                updatedAt = now,
                lastMessagePreview = preview,
                turnCount = truncated.size,
                draftText = "",
                leafId = truncated.lastOrNull()?.id,
                configId = source.configId,
                rootId = rootId,
                parentId = parentId,
                forkTurn = forkTurn,
            ),
            entries = truncated.map { entry -> entry.toEntity(newId) },
        )
        Logger.i(
            LOG_TAG,
            "fork done sourceId=$sourceId kind=$kind turnIndex=$turnIndex " +
                    "keepEntryCount=$keepEntryCount newId=$newId entries=${truncated.size} " +
                    "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
        )
        if (kind == ForkKind.Fork) return ForkResult(newId)
        val userMessage = projected[userEntryIndex].message as Message.User
        // WHY: strip <zfr-files> markup from the draft text while preserving its FileRefs for the input box.
        val stripped = FilesBlock.strip(userMessage.text())
        return ForkResult(
            newConversationId = newId,
            promptText = stripped.text,
            images = userMessage.images(),
            files = stripped.files,
        )
    }

    suspend fun forkConversation(
        sourceId: String,
        now: Long = System.currentTimeMillis(),
    ): String? {
        val startedAtMs = System.currentTimeMillis()
        val source = dao().getConversation(sourceId) ?: return null

        val entries = dao().listEntries(sourceId)
        val newId = UUID.randomUUID().toString()
        val cleanTitle =
            ConversationFormatter.sanitizeDisplayTitle(source.title).ifBlank { source.title }
        val newTitle = String.format(forkTitleFormat, cleanTitle)

        dao().forkConversationTransaction(
            conversation = source.copy(
                id = newId,
                title = newTitle,
                titleEdited = true,
                createdAt = now,
                updatedAt = now,
                rootId = newId,
                parentId = null,
                forkTurn = null,
            ),
            entries = entries.map { it.copy(conversationId = newId) },
        )
        Logger.i(
            LOG_TAG,
            "fork conversation sourceId=$sourceId newId=$newId entries=${entries.size} " +
                    "elapsedMs=${System.currentTimeMillis() - startedAtMs}"
        )
        return newId
    }

    private fun List<ConversationEntry>.indexOfUserTurn(turnIndex: Int): Int {
        var seen = 0
        forEachIndexed { index, entry ->
            if (entry.message is Message.User) {
                if (seen == turnIndex) return index
                seen++
            }
        }
        return -1
    }

    private fun List<ConversationEntry>.indexOfNextUserTurn(fromEntryIndex: Int): Int? {
        for (index in fromEntryIndex until size) {
            if (get(index).message is Message.User) return index
        }
        return null
    }

    private fun Message.User.text(): String =
        content.filterIsInstance<ContentBlock.Text>().joinToString("\n") { it.text }

    private fun Message.User.images(): List<Attachment> =
        content.filterIsInstance<ContentBlock.Image>().map { Attachment(it.path, it.mimeType) }

    suspend fun insertEntries(
        conversationId: String,
        entries: List<ConversationEntry>,
    ) {
        if (entries.isEmpty()) return
        dao().insertEntries(entries.map { it.toEntity(conversationId) })
    }

    suspend fun appendEntriesAtomically(
        conversationId: String,
        entries: List<ConversationEntry>,
        leafId: String,
        lastMessagePreview: String,
        turnCount: Int,
    ) {
        if (entries.isEmpty()) return
        dao().appendEntriesTransaction(
            conversationId = conversationId,
            entries = entries.map { it.toEntity(conversationId) },
            leafId = leafId,
            lastMessagePreview = lastMessagePreview,
            turnCount = turnCount,
        )
    }

    suspend fun touchConversation(
        conversationId: String,
        now: Long = System.currentTimeMillis(),
    ): Boolean = dao().updateConversationUpdatedAt(conversationId, now) > 0

    suspend fun setHasUnread(
        conversationId: String,
        hasUnread: Boolean,
    ): Boolean = dao().updateHasUnread(conversationId, hasUnread) > 0

    suspend fun countEntries(conversationId: String): Int = dao().countEntries(conversationId)

    suspend fun updateLeafId(conversationId: String, leafId: String) {
        dao().updateLeafId(conversationId, leafId)
    }

    @Deprecated("Dead method: draft has migrated to XRepo global storage.")
    suspend fun updateDraft(conversationId: String, draftText: String) {
        dao().updateDraft(conversationId = conversationId, draftText = draftText)
    }

    suspend fun updateConfigId(conversationId: String, configId: String) {
        dao().updateConfigId(conversationId = conversationId, configId = configId)
    }

    suspend fun deleteConversation(id: String) {
        val row = dao().getConversation(id)
        val rootId = row?.rootId?.takeIf { it.isNotBlank() } ?: id
        val candidateJsons = dao().listBranchGroupImageEntries(rootId)
        val candidates = candidateJsons.flatMap { extractImageFileNames(it) }.toSet()

        dao().deleteBranchGroup(rootId)

        if (candidates.isNotEmpty()) {
            launchOrphanImageCleanup(candidates)
        }
    }

    private fun launchOrphanImageCleanup(candidates: Set<String>): Job {
        val job = cleanupScope.launch {
            runCatchingCancellable {
                cleanOrphanImages(candidates)
            }.onFailure { throwable ->
                Logger.w(LOG_TAG, "clean orphan images failed: ${throwable.message}", throwable)
            }
        }
        lastCleanupJob = job
        return job
    }

    internal suspend fun cleanOrphanImages(candidates: Set<String>): Int {
        if (candidates.isEmpty()) return 0
        val imagesDir = imageCacheDir ?: return 0
        if (!imagesDir.exists() || !imagesDir.isDirectory) return 0

        val remainingJsons = dao().listAllImageMessageJsons()
        val referencedImages = remainingJsons.flatMap { extractImageFileNames(it) }.toSet()
        val draftImages = findService<AgentManager>()?.mainFlow?.value?.draft?.value?.images
            ?.filterIsInstance<DraftImage.Ready>()
            ?.map { File(it.attachment.path).name }
            ?.toSet()
            ?: emptySet()

        val orphans = candidates.filterNot { it in referencedImages || it in draftImages }
        if (orphans.isEmpty()) return 0

        var deletedCount = 0
        orphans.forEach { fileName ->
            if (isValidImageFileName(fileName)) {
                val file = File(imagesDir, fileName)
                if (file.exists() && file.isFile) {
                    if (file.delete()) {
                        deletedCount++
                        Logger.d(LOG_TAG, "deleted orphan image: $fileName")
                    } else {
                        Logger.w(LOG_TAG, "failed to delete orphan image: $fileName")
                    }
                }
            }
        }
        Logger.i(LOG_TAG, "cleanOrphanImages completed: candidates=${candidates.size}, deleted=$deletedCount")
        return deletedCount
    }

    // WHY: skip files within the 5-minute grace period so newly picked draft images are not deleted.
    suspend fun cleanAllOrphanImages(gracePeriodMs: Long = DEFAULT_ORPHAN_GRACE_PERIOD_MS): Int {
        val imagesDir = imageCacheDir ?: return 0
        if (!imagesDir.exists() || !imagesDir.isDirectory) return 0
        val now = System.currentTimeMillis()
        val candidateFiles = imagesDir.listFiles()?.filter { file ->
            file.isFile && isValidImageFileName(file.name) && (now - file.lastModified() > gracePeriodMs)
        } ?: return 0
        if (candidateFiles.isEmpty()) return 0
        val candidates = candidateFiles.map { it.name }.toSet()
        return cleanOrphanImages(candidates)
    }

    internal fun extractImageFileNames(messageJson: String): Set<String> {
        if (!messageJson.contains(IMAGE_CACHE_DIR_NAME)) return emptySet()
        return IMAGE_CACHE_REGEX.findAll(messageJson)
            .map { it.groupValues[1] }
            .filter { isValidImageFileName(it) }
            .toSet()
    }

    internal fun isValidImageFileName(name: String): Boolean {
        if (name.isEmpty() || name.length > 80) return false
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in IMAGE_EXTENSIONS) return false
        return name.all { char -> char.isLetterOrDigit() || char == '.' || char == '_' || char == '-' }
    }

    suspend fun branchGroupIds(id: String): List<String> {
        val row = dao().getConversation(id) ?: return listOf(id)
        val rootId = row.rootId.ifBlank { id }
        return dao().listBranchGroupIds(rootId)
    }

    suspend fun renameConversation(id: String, title: String) {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) return
        val conversation = dao().getConversation(id) ?: return
        val rootId = conversation.rootId.ifBlank { id }
        dao().renameBranchGroup(rootId = rootId, title = trimmedTitle)
    }

    internal suspend fun readConsistentForBackup(): ConversationTableSnapshot {
        return dao().readConsistentForBackup()
    }

    internal suspend fun applyBackup(
        deleteIds: List<String>,
        conversations: List<ConversationEntity>,
        entries: List<ConversationEntryEntity>,
    ) {
        dao().applyBackupTransaction(deleteIds, conversations, entries)
    }

    internal suspend fun closeForTest() {
        synchronized(this) {
            database?.close()
            database = null
            imageCacheDir = null
            lastCleanupJob = null
        }
    }

    internal fun dao(): ConversationDao {
        return requireNotNull(database) {
            "ConversationRepo.init(context) must be called before use."
        }.conversationDao()
    }

    private suspend fun readSnapshot(id: String, storedLeafId: String?): SessionSnapshot {
        val entries = dao().listEntries(id).mapNotNull { entity ->
            entity.toConversationEntry()
        }
        return SessionSnapshot(
            id = id,
            leafId = storedLeafId,
            version = SNAPSHOT_VERSION,
            entries = entries,
        )
    }

    internal fun ConversationEntryEntity.toConversationEntry(): ConversationEntry? {
        val message = runCatching {
            json.decodeFromString(Message.serializer(), messageJson)
        }.getOrNull() ?: return null
        return ConversationEntry(
            id = id,
            parentId = parentId,
            timestamp = timestamp,
            message = message,
        )
    }

    private fun ConversationEntry.toEntity(conversationId: String): ConversationEntryEntity {
        return ConversationEntryEntity(
            conversationId = conversationId,
            id = id,
            parentId = parentId,
            timestamp = timestamp,
            messageJson = json.encodeToString(Message.serializer(), message),
        )
    }

    internal fun ConversationEntity.toSummary(): ConversationSummary {
        return ConversationSummary(
            id = id,
            title = title,
            titleEdited = titleEdited,
            createdAt = createdAt,
            updatedAt = updatedAt,
            lastMessagePreview = lastMessagePreview,
            turnCount = turnCount,
            hasUnread = hasUnread,
            rootId = rootId.ifBlank { id },
            parentId = parentId,
            forkTurn = forkTurn,
        )
    }
}
