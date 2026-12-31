package com.niki914.zafiro.conversation

import com.niki914.logging.Logger
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.text.FilesBlock
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.api.util.tryOrNull
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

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

@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
class ConversationRepository(
    private val database: ConversationDatabase,
    private val imageCacheDir: ImageCacheDir? = null,
    private val ioDispatcher: CoroutineDispatcher = conversationIoDispatcher,
    private val cleanupScope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val dao: ConversationDao = database.conversationDao()
    private val orphanImageCleaner = OrphanImageCleaner(
        dao = dao,
        imageCacheDir = imageCacheDir,
        ioDispatcher = ioDispatcher,
        nowMs = nowMs,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    internal var lastCleanupJob: Job? = null

    fun observeConversations(): Flow<List<ConversationSummary>> {
        return dao.observeLatestBranches().map { rows ->
            rows.map { it.toSummary() }
        }
    }

    suspend fun branchGroup(conversationId: String): List<ConversationSummary> {
        val row = dao.getConversation(conversationId) ?: return emptyList()
        val group = dao.listBranchGroup(row.rootId.ifBlank { row.id })
        return if (group.size <= 1) emptyList() else group.map { it.toSummary() }
    }

    suspend fun latestBranchId(rootId: String): String? = dao.latestBranch(rootId)?.id

    // WHY: createConversation uses ABORT conflict strategy, so callers check exists() without loading the full snapshot.
    suspend fun exists(id: String): Boolean = dao.getConversation(id) != null

    suspend fun getConversation(id: String): ConversationRecord? {
        val startedAtMs = nowMs()
        val conversation = dao.getConversation(id)
        if (conversation == null) {
            Logger.d(
                LOG_TAG,
                "get conversation id=$id notFound elapsedMs=${nowMs() - startedAtMs}",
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
                    "elapsedMs=${nowMs() - startedAtMs}",
            )
        }
    }

    suspend fun createConversation(
        id: String,
        firstUserInput: String,
        title: String? = null,
        configId: String = "",
        now: Long = nowMs(),
    ): String {
        val startedAtMs = nowMs()
        val finalTitle = title?.takeIf { it.isNotBlank() }
            ?: ConversationFormatter.titleFromFirstInput(firstUserInput)
        val titleEdited = title?.isNotBlank() == true
        dao.insertConversation(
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
            "conversation created id=$id elapsedMs=${nowMs() - startedAtMs}",
        )
        return id
    }

    suspend fun forkAtTurn(
        sourceId: String,
        turnIndex: Int,
        kind: ForkKind,
        now: Long = nowMs(),
    ): ForkResult? {
        val startedAtMs = nowMs()
        val source = dao.getConversation(sourceId) ?: return null

        val projected = ConversationFormatter.projectLeaf(
            dao.listEntries(sourceId).mapNotNull { it.toConversationEntry() },
            source.leafId,
        )
        val userEntryIndex = projected.indexOfUserTurn(turnIndex)
        if (userEntryIndex < 0) return null
        val keepEntryCount = when (kind) {
            ForkKind.Fork -> projected.indexOfNextUserTurn(userEntryIndex + 1) ?: projected.size
            ForkKind.Regenerate, ForkKind.Rewind -> userEntryIndex
        }
        val truncated = projected.take(keepEntryCount)

        val newId = Uuid.random().toString()
        val isRegenerate = kind == ForkKind.Regenerate
        // WHY: only Regenerate joins the source branch group (sharing title); Fork and Rewind start independent roots.
        val rootId = if (isRegenerate) source.rootId.ifBlank { source.id } else newId
        val parentId = if (isRegenerate) source.id else null
        val forkTurn = if (isRegenerate) turnIndex else null
        val preview = ConversationFormatter.previewFromEntries(truncated)
        val newTitle = when (kind) {
            ForkKind.Regenerate -> source.title
            ForkKind.Fork -> LegacyTitlePrefix.markFork(source.title)
            ForkKind.Rewind -> LegacyTitlePrefix.markRewind(source.title)
        }

        dao.forkConversationTransaction(
            conversation = ConversationEntity(
                id = newId,
                title = newTitle,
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
                "elapsedMs=${nowMs() - startedAtMs}",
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
        now: Long = nowMs(),
    ): String? {
        val startedAtMs = nowMs()
        val source = dao.getConversation(sourceId) ?: return null

        val entries = dao.listEntries(sourceId)
        val newId = Uuid.random().toString()
        val newTitle = LegacyTitlePrefix.markFork(source.title)

        dao.forkConversationTransaction(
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
                "elapsedMs=${nowMs() - startedAtMs}",
        )
        return newId
    }

    suspend fun searchConversations(query: String): List<ConversationSearchResult> = withContext(ioDispatcher) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val startedAtMs = nowMs()
        val branches = dao.listLatestBranches().map { it.toSummary() }
        val matchingEntries = dao.searchEntries(trimmed)
        val entriesByConversationId = matchingEntries.groupBy { it.conversationId }

        val results = branches.mapNotNull { summary ->
            val titleMatches = summary.title.contains(trimmed, ignoreCase = true)
            var matchedSnippet: String? = null
            var bodyMatches = false

            val candidateEntries = entriesByConversationId[summary.id].orEmpty()
            for (entryEntity in candidateEntries) {
                val entry = entryEntity.toConversationEntry() ?: continue
                val cleanText = ConversationFormatter.previewTextOf(entry.message)
                if (cleanText.contains(trimmed, ignoreCase = true)) {
                    matchedSnippet = SearchSnippetHelper.extractSnippet(cleanText, trimmed)
                    bodyMatches = true
                    break
                }
            }

            if (!bodyMatches && summary.lastMessagePreview.contains(trimmed, ignoreCase = true)) {
                matchedSnippet = SearchSnippetHelper.extractSnippet(summary.lastMessagePreview, trimmed)
                bodyMatches = true
            }

            if (titleMatches || bodyMatches) {
                ConversationSearchResult(
                    summary = summary,
                    matchedSnippet = matchedSnippet,
                    matchedInTitle = titleMatches,
                    matchedInBody = bodyMatches,
                )
            } else {
                null
            }
        }

        Logger.d(
            LOG_TAG,
            "searchConversations query=\"$trimmed\" totalBranches=${branches.size} " +
                "matchingEntries=${matchingEntries.size} results=${results.size} " +
                "elapsedMs=${nowMs() - startedAtMs}",
        )
        results
    }

    suspend fun insertEntries(
        conversationId: String,
        entries: List<ConversationEntry>,
    ) {
        if (entries.isEmpty()) return
        dao.insertEntries(entries.map { it.toEntity(conversationId) })
    }

    suspend fun appendEntriesAtomically(
        conversationId: String,
        entries: List<ConversationEntry>,
        leafId: String,
        lastMessagePreview: String,
        turnCount: Int,
    ) {
        if (entries.isEmpty()) return
        dao.appendEntriesTransaction(
            conversationId = conversationId,
            entries = entries.map { it.toEntity(conversationId) },
            leafId = leafId,
            lastMessagePreview = lastMessagePreview,
            turnCount = turnCount,
        )
    }

    suspend fun touchConversation(
        conversationId: String,
        now: Long = nowMs(),
    ): Boolean = dao.updateConversationUpdatedAt(conversationId, now) > 0

    suspend fun setHasUnread(
        conversationId: String,
        hasUnread: Boolean,
    ): Boolean = dao.updateHasUnread(conversationId, hasUnread) > 0

    suspend fun countEntries(conversationId: String): Int = dao.countEntries(conversationId)

    suspend fun updateLeafId(conversationId: String, leafId: String) {
        dao.updateLeafId(conversationId, leafId)
    }

    suspend fun updateConfigId(conversationId: String, configId: String) {
        dao.updateConfigId(conversationId = conversationId, configId = configId)
    }

    suspend fun deleteConversation(id: String) {
        val row = dao.getConversation(id)
        val rootId = row?.rootId?.takeIf { it.isNotBlank() } ?: id
        val candidateJsons = dao.listBranchGroupImageEntries(rootId)
        val candidates = candidateJsons.flatMap { orphanImageCleaner.extractImageFileNames(it) }.toSet()

        dao.deleteBranchGroup(rootId)

        if (candidates.isNotEmpty() && imageCacheDir != null) {
            launchOrphanImageCleanup(candidates)
        }
    }

    private fun launchOrphanImageCleanup(candidates: Set<String>): Job {
        val job = cleanupScope.launch {
            runCatchingCancellable {
                orphanImageCleaner.cleanOrphanImages(candidates)
            }.onFailure { throwable ->
                Logger.w(LOG_TAG, "clean orphan images failed: ${throwable.message}", throwable)
            }
        }
        lastCleanupJob = job
        return job
    }

    suspend fun cleanAllOrphanImages(
        gracePeriodMs: Long = OrphanImageCleaner.DEFAULT_ORPHAN_GRACE_PERIOD_MS,
    ): Int = orphanImageCleaner.cleanAllOrphanImages(gracePeriodMs)

    suspend fun branchGroupIds(id: String): List<String> {
        val row = dao.getConversation(id) ?: return listOf(id)
        val rootId = row.rootId.ifBlank { id }
        return dao.listBranchGroupIds(rootId)
    }

    suspend fun renameConversation(id: String, title: String) {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) return
        val conversation = dao.getConversation(id) ?: return
        val rootId = conversation.rootId.ifBlank { id }
        dao.renameBranchGroup(rootId = rootId, title = trimmedTitle)
    }

    suspend fun readConsistentForBackup(): ConversationTableSnapshot {
        return dao.readConsistentForBackup()
    }

    suspend fun applyBackup(
        deleteIds: List<String>,
        conversations: List<ConversationEntity>,
        entries: List<ConversationEntryEntity>,
    ) {
        dao.applyBackupTransaction(deleteIds, conversations, entries)
    }

    suspend fun backupConversations(): List<ConversationEntity> = dao.listAllConversations()

    suspend fun backupEntryPage(
        afterConversationId: String,
        afterId: String,
        limit: Int,
    ): List<ConversationEntryEntity> = dao.listEntriesPageForBackup(afterConversationId, afterId, limit)

    suspend fun backupMediaEntryPage(
        afterConversationId: String,
        afterId: String,
        limit: Int,
    ): List<ConversationEntryEntity> = dao.listMediaEntriesPageForBackup(afterConversationId, afterId, limit)

    suspend fun exportDatabaseSnapshot(targetPath: String) =
        exportConversationDatabaseSnapshot(database, targetPath)

    suspend fun checkpointWal() = checkpointConversationWal(database)

    suspend fun applyBackupFromDb(
        sourceDbPath: String,
        deleteIds: List<String>,
        replaceSame: Boolean,
        conversations: List<ConversationEntity>,
        streamEntries: (
            emit: (
                conversationId: String,
                id: String,
                parentId: String?,
                timestamp: Long,
                messageJson: String,
            ) -> Unit,
        ) -> Unit,
    ) = applyConversationBackupHybrid(
        database = database,
        sourceDbPath = sourceDbPath,
        deleteIds = deleteIds,
        replaceSame = replaceSame,
        conversations = conversations,
        streamEntries = streamEntries,
    )

    suspend fun applyBackupPrepared(
        deleteIds: List<String>,
        conversations: List<ConversationEntity>,
        streamEntries: (
            emit: (
                conversationId: String,
                id: String,
                parentId: String?,
                timestamp: Long,
                messageJson: String,
            ) -> Unit,
        ) -> Unit,
    ) = applyConversationBackupPrepared(database, deleteIds, conversations, streamEntries)

    suspend fun applyBackupStreaming(
        deleteIds: List<String>,
        conversations: List<ConversationEntity>,
        entryBatches: Flow<List<ConversationEntryEntity>>,
    ) {
        dao.applyBackupStreamingTransaction(deleteIds, conversations, entryBatches)
    }

    private suspend fun readSnapshot(id: String, storedLeafId: String?): SessionSnapshot {
        val entries = dao.listEntries(id).mapNotNull { entity ->
            entity.toConversationEntry()
        }
        return SessionSnapshot(
            id = id,
            leafId = storedLeafId,
            version = SNAPSHOT_VERSION,
            entries = entries,
        )
    }

    private fun ConversationEntryEntity.toConversationEntry(): ConversationEntry? {
        val message = tryOrNull {
            json.decodeFromString(Message.serializer(), messageJson)
        } ?: return null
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

    private fun ConversationEntity.toSummary(): ConversationSummary {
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

    companion object {
        private const val LOG_TAG = "niki914_zafiro_ConversationRepository"
        private const val SNAPSHOT_VERSION = 1
    }
}
