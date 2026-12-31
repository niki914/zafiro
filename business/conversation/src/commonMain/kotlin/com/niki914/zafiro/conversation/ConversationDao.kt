package com.niki914.zafiro.conversation

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.niki914.logging.Logger
import kotlinx.coroutines.flow.Flow
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
@Dao
interface ConversationDao {
    companion object {
        private const val LOG_TAG = "niki914_zafiro_ConversationDao"

        private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()
    }

    @Query("SELECT * FROM conversation ORDER BY updated_at DESC")
    fun observeConversations(): Flow<List<ConversationEntity>>

    // WHY: group by root_id using max updated_at so continuing an older branch updates preview, click target, and sort key together.
    @Query(
        """
        SELECT * FROM conversation
        WHERE updated_at = (
            SELECT MAX(updated_at) FROM conversation AS sibling
            WHERE sibling.root_id = conversation.root_id
        )
        ORDER BY updated_at DESC
        """,
    )
    fun observeLatestBranches(): Flow<List<ConversationEntity>>

    @Query(
        """
        SELECT * FROM conversation
        WHERE updated_at = (
            SELECT MAX(updated_at) FROM conversation AS sibling
            WHERE sibling.root_id = conversation.root_id
        )
        ORDER BY updated_at DESC
        """,
    )
    suspend fun listLatestBranches(): List<ConversationEntity>

    @Query("SELECT * FROM conversation WHERE id = :id LIMIT 1")
    suspend fun getConversationQuery(id: String): ConversationEntity?

    @Query("SELECT * FROM conversation WHERE root_id = :rootId ORDER BY created_at ASC")
    suspend fun listBranchGroup(rootId: String): List<ConversationEntity>

    @Query("SELECT * FROM conversation WHERE root_id = :rootId ORDER BY updated_at DESC LIMIT 1")
    suspend fun latestBranch(rootId: String): ConversationEntity?

    suspend fun getConversation(id: String): ConversationEntity? {
        val startedAtMs = nowMs()
        return getConversationQuery(id).also { row ->
            Logger.d(
                LOG_TAG,
                "query getConversation id=$id found=${row != null} " +
                    "elapsedMs=${nowMs() - startedAtMs}",
            )
        }
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertConversation(entity: ConversationEntity): Long

    @Query(
        """
        SELECT * FROM conversation_entry
        WHERE conversation_id = :conversationId
        """,
    )
    suspend fun listEntriesQuery(conversationId: String): List<ConversationEntryEntity>

    suspend fun listEntries(conversationId: String): List<ConversationEntryEntity> {
        val startedAtMs = nowMs()
        return listEntriesQuery(conversationId).also { rows ->
            Logger.d(
                LOG_TAG,
                "query listEntries conversationId=$conversationId rows=${rows.size} " +
                    "elapsedMs=${nowMs() - startedAtMs}",
            )
        }
    }

    @Query(
        """
        SELECT * FROM conversation_entry
        WHERE message_json LIKE '%' || :query || '%'
        ORDER BY timestamp DESC
        """,
    )
    suspend fun searchEntriesQuery(query: String): List<ConversationEntryEntity>

    suspend fun searchEntries(query: String): List<ConversationEntryEntity> {
        val startedAtMs = nowMs()
        return searchEntriesQuery(query).also { rows ->
            Logger.d(
                LOG_TAG,
                "query searchEntries query=$query rows=${rows.size} " +
                    "elapsedMs=${nowMs() - startedAtMs}",
            )
        }
    }

    @Query("SELECT COUNT(*) FROM conversation_entry WHERE conversation_id = :conversationId")
    suspend fun countEntries(conversationId: String): Int

    // WHY: IGNORE makes incremental entry inserts idempotent on (conversation_id, id) across coroutine restarts.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertEntries(entries: List<ConversationEntryEntity>)

    @Query(
        """
        UPDATE conversation
        SET last_message_preview = :lastMessagePreview,
            turn_count = :turnCount
        WHERE id = :conversationId
        """,
    )
    suspend fun updateConversationProgress(
        conversationId: String,
        lastMessagePreview: String,
        turnCount: Int,
    ): Int

    @Query("UPDATE conversation SET updated_at = :updatedAt WHERE id = :conversationId")
    suspend fun updateConversationUpdatedAt(
        conversationId: String,
        updatedAt: Long,
    ): Int

    @Query("UPDATE conversation SET leaf_id = :leafId WHERE id = :conversationId")
    suspend fun updateLeafId(conversationId: String, leafId: String): Int

    @Query("UPDATE conversation SET config_id = :configId WHERE id = :conversationId")
    suspend fun updateConfigId(conversationId: String, configId: String): Int

    @Query("UPDATE conversation SET has_unread = :hasUnread WHERE id = :conversationId")
    suspend fun updateHasUnread(conversationId: String, hasUnread: Boolean): Int

    @Deprecated("Dead method: draft has migrated to XRepo global storage.")
    @Query("UPDATE conversation SET draft_text = :draftText WHERE id = :conversationId")
    suspend fun updateDraft(conversationId: String, draftText: String): Int

    @Query("DELETE FROM conversation WHERE id = :id")
    suspend fun deleteConversation(id: String): Int

    @Query("DELETE FROM conversation WHERE root_id = :rootId")
    suspend fun deleteBranchGroup(rootId: String): Int

    @Query("SELECT id FROM conversation WHERE root_id = :rootId ORDER BY created_at ASC")
    suspend fun listBranchGroupIds(rootId: String): List<String>

    @Query(
        """
        SELECT message_json FROM conversation_entry
        WHERE conversation_id IN (SELECT id FROM conversation WHERE root_id = :rootId OR id = :rootId)
          AND message_json LIKE '%image_cache%'
        """,
    )
    suspend fun listBranchGroupImageEntries(rootId: String): List<String>

    @Query(
        """
        SELECT message_json FROM conversation_entry
        WHERE message_json LIKE '%image_cache%'
        """,
    )
    suspend fun listAllImageMessageJsons(): List<String>

    @Query("UPDATE conversation SET title = :title, title_edited = 1 WHERE root_id = :rootId")
    suspend fun renameBranchGroup(rootId: String, title: String): Int

    // WHY: commit entries, leaf_id, and progress atomically; omit updated_at so background turns do not reorder the list.
    @Transaction
    suspend fun appendEntriesTransaction(
        conversationId: String,
        entries: List<ConversationEntryEntity>,
        leafId: String,
        lastMessagePreview: String,
        turnCount: Int,
    ) {
        insertEntries(entries)
        updateLeafId(conversationId, leafId)
        updateConversationProgress(conversationId, lastMessagePreview, turnCount)
    }

    @Transaction
    suspend fun forkConversationTransaction(
        conversation: ConversationEntity,
        entries: List<ConversationEntryEntity>,
    ) {
        insertConversation(conversation)
        insertEntries(entries)
    }

    // WHY: keyset pagination stays stable (no dup/miss) when entries are appended while a backup streams.
    @Query(
        """
        SELECT * FROM conversation_entry
        WHERE conversation_id > :afterConversationId
           OR (conversation_id = :afterConversationId AND id > :afterId)
        ORDER BY conversation_id ASC, id ASC
        LIMIT :limit
        """,
    )
    suspend fun listEntriesPageForBackup(
        afterConversationId: String,
        afterId: String,
        limit: Int,
    ): List<ConversationEntryEntity>

    // WHY: instr() performs case-sensitive C byte matching without LIKE's per-byte ASCII case folding.
    @Query(
        """
        SELECT * FROM conversation_entry
        WHERE (instr(message_json, '"mimeType"') > 0 OR instr(message_json, '<zfr-files') > 0)
          AND (conversation_id > :afterConversationId
               OR (conversation_id = :afterConversationId AND id > :afterId))
        ORDER BY conversation_id ASC, id ASC
        LIMIT :limit
        """,
    )
    suspend fun listMediaEntriesPageForBackup(
        afterConversationId: String,
        afterId: String,
        limit: Int,
    ): List<ConversationEntryEntity>

    @Query("SELECT * FROM conversation")
    suspend fun listAllConversations(): List<ConversationEntity>

    @Query("SELECT * FROM conversation_entry")
    suspend fun listAllEntries(): List<ConversationEntryEntity>

    @Transaction
    suspend fun readConsistentForBackup(): ConversationTableSnapshot {
        return ConversationTableSnapshot(
            conversations = listAllConversations(),
            entries = listAllEntries(),
        )
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertConversations(entities: List<ConversationEntity>)

    @Query("DELETE FROM conversation_entry WHERE conversation_id = :conversationId")
    suspend fun deleteEntriesOf(conversationId: String)

    // WHY: delete entries before upserting conversations so REPLACE does not cascade-delete newly inserted entries.
    @Transaction
    suspend fun applyBackupTransaction(
        deleteIds: List<String>,
        conversations: List<ConversationEntity>,
        entries: List<ConversationEntryEntity>,
    ) {
        deleteIds.forEach { id -> deleteConversation(id) }
        conversations.forEach { row -> deleteEntriesOf(row.id) }
        if (conversations.isNotEmpty()) upsertConversations(conversations)
        if (entries.isNotEmpty()) insertEntries(entries)
    }

    // WHY: same semantics as applyBackupTransaction, but batches stream in so a huge restore never holds every row in memory.
    @Transaction
    suspend fun applyBackupStreamingTransaction(
        deleteIds: List<String>,
        conversations: List<ConversationEntity>,
        entryBatches: Flow<List<ConversationEntryEntity>>,
    ) {
        deleteIds.forEach { id -> deleteConversation(id) }
        conversations.forEach { row -> deleteEntriesOf(row.id) }
        if (conversations.isNotEmpty()) upsertConversations(conversations)
        entryBatches.collect { batch ->
            if (batch.isNotEmpty()) insertEntries(batch)
        }
    }
}
