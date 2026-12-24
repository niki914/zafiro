package com.niki914.zafiro.conversation

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

private const val V2_CREATE_CONVERSATION_SQL = """
CREATE TABLE IF NOT EXISTS `conversation` (
    `id` TEXT NOT NULL,
    `title` TEXT NOT NULL,
    `title_edited` INTEGER NOT NULL,
    `created_at` INTEGER NOT NULL,
    `updated_at` INTEGER NOT NULL,
    `last_message_preview` TEXT NOT NULL,
    `turn_count` INTEGER NOT NULL,
    `draft_text` TEXT NOT NULL,
    `leaf_id` TEXT,
    PRIMARY KEY(`id`)
)
"""

private const val V2_CREATE_CONVERSATION_ENTRY_SQL = """
CREATE TABLE IF NOT EXISTS `conversation_entry` (
    `conversation_id` TEXT NOT NULL,
    `id` TEXT NOT NULL,
    `parent_id` TEXT,
    `timestamp` INTEGER NOT NULL,
    `message_json` TEXT NOT NULL,
    PRIMARY KEY(`conversation_id`, `id`),
    FOREIGN KEY(`conversation_id`) REFERENCES `conversation`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
)
"""

private const val V2_CREATE_INDEX_SQL = """
CREATE INDEX IF NOT EXISTS `index_conversation_entry_conversation_id` ON `conversation_entry` (`conversation_id`)
"""

internal fun initializeV2Schema(connection: SQLiteConnection) {
    connection.execSQL(V2_CREATE_CONVERSATION_SQL)
    connection.execSQL(V2_CREATE_CONVERSATION_ENTRY_SQL)
    connection.execSQL(V2_CREATE_INDEX_SQL)
    connection.execSQL("PRAGMA user_version = 2")
}

expect fun createTestDatabase(): ConversationDatabase

expect suspend fun withMigratedV2TestDatabase(
    seedV2: (SQLiteConnection) -> Unit,
    block: suspend (ConversationDatabase) -> Unit,
)

internal interface TempImageCacheFixture {
    val cacheDir: ImageCacheDir
    fun createFile(relativePath: String)
    fun createSubdir(name: String)
    fun exists(relativePath: String): Boolean
}

internal expect fun withTempImageCacheDir(block: TempImageCacheFixture.() -> Unit)
