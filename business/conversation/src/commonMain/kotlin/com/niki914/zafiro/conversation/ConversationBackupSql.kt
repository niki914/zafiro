package com.niki914.zafiro.conversation

import androidx.room.execSQL
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection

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

// WHY: Android WAL mode drops ATTACH across pooled Room transactions; streaming raw columns into reused prepared statements inside one immediate transaction is WAL-safe and skips JSON/entity overhead.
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

private const val CONVERSATION_COLUMNS =
    "id, title, title_edited, created_at, updated_at, last_message_preview, " +
        "turn_count, draft_text, leaf_id, config_id, has_unread, root_id, parent_id, fork_turn"

private const val ENTRY_COLUMNS =
    "conversation_id, id, parent_id, timestamp, message_json"

private fun escapeSqlLiteral(value: String): String = value.replace("'", "''")
