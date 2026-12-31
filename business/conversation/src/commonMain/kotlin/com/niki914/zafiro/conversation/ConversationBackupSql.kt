package com.niki914.zafiro.conversation

import androidx.room.execSQL
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.niki914.zafiro.api.util.runCatchingCancellable
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

// WHY: VACUUM INTO runs outside a transaction in SQLite native C and produces a clean standalone snapshot.
internal suspend fun exportConversationDatabaseSnapshot(
    database: ConversationDatabase,
    targetPath: String,
) {
    val escaped = escapeSqlLiteral(targetPath)
    database.useWriterConnection { connection ->
        connection.execSQL("VACUUM INTO '$escaped'")
    }
}

internal suspend fun checkpointConversationWal(database: ConversationDatabase) {
    database.useWriterConnection { connection ->
        connection.execSQL("PRAGMA wal_checkpoint(TRUNCATE)")
    }
}

internal expect suspend fun applyConversationBackupNativeAttach(
    database: ConversationDatabase,
    sourceDbPath: String,
    deleteIds: List<String>,
    replaceSame: Boolean,
): Boolean

// WHY: tries native C ATTACH first (copies hundreds of MB without JNI row marshalling), falling back to prepared streaming if ATTACH is unavailable.
internal suspend fun applyConversationBackupHybrid(
    database: ConversationDatabase,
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
) {
    val attached = applyConversationBackupNativeAttach(
        database = database,
        sourceDbPath = sourceDbPath,
        deleteIds = deleteIds,
        replaceSame = replaceSame,
    )
    if (attached) {
        database.invalidationTracker.refreshAsync()
        return
    }
    applyConversationBackupPrepared(
        database = database,
        deleteIds = deleteIds,
        conversations = conversations,
        streamEntries = streamEntries,
    )
}

internal suspend fun applyConversationBackupAttachBundled(
    database: ConversationDatabase,
    sourceDbPath: String,
    deleteIds: List<String>,
    replaceSame: Boolean,
): Boolean {
    val escapedPath = escapeSqlLiteral(sourceDbPath)
    return runCatchingCancellable {
        database.useWriterConnection { connection ->
            connection.execSQL("ATTACH DATABASE '$escapedPath' AS backup_src")
            try {
                connection.immediateTransaction {
                    deleteIds.forEach { id ->
                        execSQL("DELETE FROM main.conversation WHERE id = '${escapeSqlLiteral(id)}'")
                    }
                    if (replaceSame) {
                        execSQL(
                            "DELETE FROM main.conversation_entry " +
                                "WHERE conversation_id IN (SELECT id FROM backup_src.conversation)",
                        )
                        execSQL(
                            "INSERT OR REPLACE INTO main.conversation ($CONVERSATION_COLUMNS) " +
                                "SELECT $CONVERSATION_COLUMNS FROM backup_src.conversation",
                        )
                        execSQL(
                            "INSERT OR IGNORE INTO main.conversation_entry ($ENTRY_COLUMNS) " +
                                "SELECT $ENTRY_COLUMNS FROM backup_src.conversation_entry",
                        )
                    } else {
                        execSQL("CREATE TEMP TABLE IF NOT EXISTS _zafiro_merge_ids (id TEXT PRIMARY KEY)")
                        execSQL("DELETE FROM _zafiro_merge_ids")
                        execSQL(
                            "INSERT INTO _zafiro_merge_ids (id) " +
                                "SELECT id FROM backup_src.conversation " +
                                "WHERE id NOT IN (SELECT id FROM main.conversation)",
                        )
                        execSQL(
                            "INSERT INTO main.conversation ($CONVERSATION_COLUMNS) " +
                                "SELECT $CONVERSATION_COLUMNS_ALIASED FROM backup_src.conversation AS c " +
                                "JOIN _zafiro_merge_ids AS m ON c.id = m.id",
                        )
                        execSQL(
                            "INSERT OR IGNORE INTO main.conversation_entry ($ENTRY_COLUMNS) " +
                                "SELECT $ENTRY_COLUMNS_ALIASED FROM backup_src.conversation_entry AS e " +
                                "JOIN _zafiro_merge_ids AS m ON e.conversation_id = m.id",
                        )
                        execSQL("DROP TABLE IF EXISTS _zafiro_merge_ids")
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    runCatchingCancellable { connection.execSQL("DETACH DATABASE backup_src") }
                }
            }
        }
        true
    }.getOrDefault(false)
}

internal suspend fun applyConversationBackupPrepared(
    database: ConversationDatabase,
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
) {
    database.useWriterConnection { connection ->
        connection.immediateTransaction {
            if (deleteIds.isNotEmpty()) {
                usePrepared("DELETE FROM conversation WHERE id = ?") { stmt ->
                    deleteIds.forEach { id ->
                        stmt.bindText(1, id)
                        stmt.step()
                        stmt.reset()
                        stmt.clearBindings()
                    }
                }
            }
            if (conversations.isNotEmpty()) {
                usePrepared("DELETE FROM conversation_entry WHERE conversation_id = ?") { stmt ->
                    conversations.forEach { conv ->
                        stmt.bindText(1, conv.id)
                        stmt.step()
                        stmt.reset()
                        stmt.clearBindings()
                    }
                }
                usePrepared(
                    "INSERT OR REPLACE INTO conversation ($CONVERSATION_COLUMNS) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                ) { stmt ->
                    conversations.forEach { conv ->
                        stmt.bindText(1, conv.id)
                        stmt.bindText(2, conv.title)
                        stmt.bindLong(3, if (conv.titleEdited) 1L else 0L)
                        stmt.bindLong(4, conv.createdAt)
                        stmt.bindLong(5, conv.updatedAt)
                        stmt.bindText(6, conv.lastMessagePreview)
                        stmt.bindLong(7, conv.turnCount.toLong())
                        stmt.bindText(8, conv.draftText)
                        if (conv.leafId == null) stmt.bindNull(9) else stmt.bindText(9, conv.leafId)
                        stmt.bindText(10, conv.configId)
                        stmt.bindLong(11, if (conv.hasUnread) 1L else 0L)
                        stmt.bindText(12, conv.rootId)
                        if (conv.parentId == null) stmt.bindNull(13) else stmt.bindText(13, conv.parentId)
                        if (conv.forkTurn == null) stmt.bindNull(14) else stmt.bindLong(14, conv.forkTurn.toLong())
                        stmt.step()
                        stmt.reset()
                        stmt.clearBindings()
                    }
                }
                usePrepared(
                    "INSERT OR IGNORE INTO conversation_entry ($ENTRY_COLUMNS) VALUES (?, ?, ?, ?, ?)",
                ) { stmt ->
                    streamEntries { conversationId, id, parentId, timestamp, messageJson ->
                        stmt.bindText(1, conversationId)
                        stmt.bindText(2, id)
                        if (parentId == null) stmt.bindNull(3) else stmt.bindText(3, parentId)
                        stmt.bindLong(4, timestamp)
                        stmt.bindText(5, messageJson)
                        stmt.step()
                        stmt.reset()
                        stmt.clearBindings()
                    }
                }
            }
        }
    }
    database.invalidationTracker.refreshAsync()
}

internal const val CONVERSATION_COLUMNS =
    "id, title, title_edited, created_at, updated_at, last_message_preview, " +
        "turn_count, draft_text, leaf_id, config_id, has_unread, root_id, parent_id, fork_turn"

internal const val CONVERSATION_COLUMNS_ALIASED =
    "c.id, c.title, c.title_edited, c.created_at, c.updated_at, c.last_message_preview, " +
        "c.turn_count, c.draft_text, c.leaf_id, c.config_id, c.has_unread, c.root_id, c.parent_id, c.fork_turn"

internal const val ENTRY_COLUMNS =
    "conversation_id, id, parent_id, timestamp, message_json"

internal const val ENTRY_COLUMNS_ALIASED =
    "e.conversation_id, e.id, e.parent_id, e.timestamp, e.message_json"

internal fun escapeSqlLiteral(value: String): String = value.replace("'", "''")
