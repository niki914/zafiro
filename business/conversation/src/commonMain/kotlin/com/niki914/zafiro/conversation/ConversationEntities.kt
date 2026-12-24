package com.niki914.zafiro.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.niki914.okia.conversation.SessionSnapshot

@Entity(
    tableName = "conversation",
    indices = [Index(value = ["root_id"])],
)
data class ConversationEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "title_edited")
    val titleEdited: Boolean,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "last_message_preview")
    val lastMessagePreview: String,
    @ColumnInfo(name = "turn_count")
    val turnCount: Int,
    // WHY: kept in SQLite table and entity solely for Room schema compatibility; business layer must not read or write it.
    @ColumnInfo(name = "draft_text")
    val draftText: String = "",
    @ColumnInfo(name = "leaf_id")
    val leafId: String?,
    @ColumnInfo(name = "config_id", defaultValue = "''")
    val configId: String = "",
    @ColumnInfo(name = "has_unread", defaultValue = "0")
    val hasUnread: Boolean = false,
    @ColumnInfo(name = "root_id", defaultValue = "''")
    val rootId: String = "",
    @ColumnInfo(name = "parent_id")
    val parentId: String? = null,
    @ColumnInfo(name = "fork_turn")
    val forkTurn: Int? = null,
)

// WHY: composite PK (conversation_id, id) lets forked conversations share entry ids; restoration projects along parent_id.
@Entity(
    tableName = "conversation_entry",
    primaryKeys = ["conversation_id", "id"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["conversation_id"]),
    ],
)
data class ConversationEntryEntity(
    @ColumnInfo(name = "conversation_id")
    val conversationId: String,
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "parent_id")
    val parentId: String?,
    @ColumnInfo(name = "timestamp")
    val timestamp: Long,
    @ColumnInfo(name = "message_json")
    val messageJson: String,
)

data class ConversationSummary(
    val id: String,
    val title: String,
    val titleEdited: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val lastMessagePreview: String,
    val turnCount: Int,
    val hasUnread: Boolean = false,
    val rootId: String = id,
    val parentId: String? = null,
    val forkTurn: Int? = null,
)

data class ConversationRecord(
    val summary: ConversationSummary,
    // WHY: kept with empty default solely for source compatibility; always empty.
    val draftText: String = "",
    val snapshot: SessionSnapshot,
    val configId: String = "",
)

data class ConversationSearchResult(
    val summary: ConversationSummary,
    val matchedSnippet: String? = null,
    val matchedInTitle: Boolean = false,
    val matchedInBody: Boolean = false,
)

data class ConversationTableSnapshot(
    val conversations: List<ConversationEntity>,
    val entries: List<ConversationEntryEntity>,
)
