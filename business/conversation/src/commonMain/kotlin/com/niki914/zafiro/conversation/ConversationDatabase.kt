package com.niki914.zafiro.conversation

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext

const val DEFAULT_CONVERSATION_DB_NAME = "conversation_history.db"
const val CONVERSATION_DB_VERSION = 4

@Database(
    entities = [
        ConversationEntity::class,
        ConversationEntryEntity::class,
    ],
    version = CONVERSATION_DB_VERSION,
    exportSchema = true,
)
@ConstructedBy(ConversationDatabaseConstructor::class)
abstract class ConversationDatabase : RoomDatabase() {
    abstract fun conversationDao(): ConversationDao
}

@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object ConversationDatabaseConstructor : RoomDatabaseConstructor<ConversationDatabase> {
    override fun initialize(): ConversationDatabase
}

expect val conversationIoDispatcher: CoroutineDispatcher

fun configureConversationDatabase(
    builder: RoomDatabase.Builder<ConversationDatabase>,
    queryCoroutineContext: CoroutineContext = conversationIoDispatcher,
): ConversationDatabase {
    return builder
        .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
        .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
        .setQueryCoroutineContext(queryCoroutineContext)
        .build()
}
