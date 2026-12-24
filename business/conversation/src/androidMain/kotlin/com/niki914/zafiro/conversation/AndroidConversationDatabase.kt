package com.niki914.zafiro.conversation

import android.content.Context
import androidx.room.Room
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

actual val conversationIoDispatcher: CoroutineDispatcher
    get() = Dispatchers.IO

// WHY: Android keeps the platform SQLite implementation to avoid bundling native sqlite binaries and preserve legacy DB behavior.
fun createConversationDatabase(
    context: Context,
    dbName: String = DEFAULT_CONVERSATION_DB_NAME,
): ConversationDatabase {
    val builder = Room.databaseBuilder(
        context = context.applicationContext,
        klass = ConversationDatabase::class.java,
        name = dbName,
    )
    return configureConversationDatabase(builder)
}
