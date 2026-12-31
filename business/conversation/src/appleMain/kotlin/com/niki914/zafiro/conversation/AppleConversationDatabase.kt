package com.niki914.zafiro.conversation

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

actual val conversationIoDispatcher: CoroutineDispatcher
    get() = Dispatchers.IO

fun createConversationDatabase(dbPath: String): ConversationDatabase {
    val builder = Room.databaseBuilder<ConversationDatabase>(name = dbPath)
        .setDriver(BundledSQLiteDriver())
    return configureConversationDatabase(builder)
}

fun createInMemoryConversationDatabase(): ConversationDatabase {
    val builder = Room.inMemoryDatabaseBuilder<ConversationDatabase>()
        .setDriver(BundledSQLiteDriver())
    return configureConversationDatabase(builder)
}

internal actual suspend fun applyConversationBackupNativeAttach(
    database: ConversationDatabase,
    sourceDbPath: String,
    deleteIds: List<String>,
    replaceSame: Boolean,
): Boolean = applyConversationBackupAttachBundled(database, sourceDbPath, deleteIds, replaceSame)
