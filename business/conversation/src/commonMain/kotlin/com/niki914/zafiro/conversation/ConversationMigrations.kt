package com.niki914.zafiro.conversation

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE conversation ADD COLUMN config_id TEXT NOT NULL DEFAULT ''")
        connection.execSQL("ALTER TABLE conversation ADD COLUMN has_unread INTEGER NOT NULL DEFAULT 0")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE conversation ADD COLUMN root_id TEXT NOT NULL DEFAULT ''")
        connection.execSQL("ALTER TABLE conversation ADD COLUMN parent_id TEXT")
        connection.execSQL("ALTER TABLE conversation ADD COLUMN fork_turn INTEGER")
        connection.execSQL("UPDATE conversation SET root_id = id")
        connection.execSQL("CREATE INDEX IF NOT EXISTS index_conversation_root_id ON conversation (root_id)")
    }
}
