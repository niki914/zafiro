package com.niki914.zafiro.conversation

import android.content.Context
import androidx.room.Room
import com.niki914.zafiro.api.util.runCatchingCancellable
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

// WHY: FrameworkSQLiteDatabase.execSQL routes ATTACH through SQLiteDatabase.executeSql so 130k+ rows copy in native C; AOSP sticky-disables WAL on ATTACH until process restart.
internal actual suspend fun applyConversationBackupNativeAttach(
    database: ConversationDatabase,
    sourceDbPath: String,
    deleteIds: List<String>,
    replaceSame: Boolean,
): Boolean {
    val db = database.openHelper.writableDatabase
    val escapedPath = escapeSqlLiteral(sourceDbPath)
    var attached = false
    return try {
        runCatchingCancellable {
            db.execSQL("ATTACH DATABASE '$escapedPath' AS backup_src")
            attached = true
            db.beginTransaction()
            try {
                deleteIds.forEach { id ->
                    db.execSQL("DELETE FROM main.conversation WHERE id = ?", arrayOf(id))
                }
                if (replaceSame) {
                    db.execSQL(
                        "DELETE FROM main.conversation_entry " +
                            "WHERE conversation_id IN (SELECT id FROM backup_src.conversation)",
                    )
                    db.execSQL(
                        "INSERT OR REPLACE INTO main.conversation ($CONVERSATION_COLUMNS) " +
                            "SELECT $CONVERSATION_COLUMNS FROM backup_src.conversation",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO main.conversation_entry ($ENTRY_COLUMNS) " +
                            "SELECT $ENTRY_COLUMNS FROM backup_src.conversation_entry",
                    )
                } else {
                    db.execSQL("CREATE TEMP TABLE IF NOT EXISTS _zafiro_merge_ids (id TEXT PRIMARY KEY)")
                    db.execSQL("DELETE FROM _zafiro_merge_ids")
                    db.execSQL(
                        "INSERT INTO _zafiro_merge_ids (id) " +
                            "SELECT id FROM backup_src.conversation " +
                            "WHERE id NOT IN (SELECT id FROM main.conversation)",
                    )
                    db.execSQL(
                        "INSERT INTO main.conversation ($CONVERSATION_COLUMNS) " +
                            "SELECT $CONVERSATION_COLUMNS_ALIASED FROM backup_src.conversation AS c " +
                            "JOIN _zafiro_merge_ids AS m ON c.id = m.id",
                    )
                    db.execSQL(
                        "INSERT OR IGNORE INTO main.conversation_entry ($ENTRY_COLUMNS) " +
                            "SELECT $ENTRY_COLUMNS_ALIASED FROM backup_src.conversation_entry AS e " +
                            "JOIN _zafiro_merge_ids AS m ON e.conversation_id = m.id",
                    )
                    db.execSQL("DROP TABLE IF EXISTS _zafiro_merge_ids")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            true
        }.getOrDefault(false)
    } finally {
        if (attached) {
            runCatchingCancellable { db.execSQL("DETACH DATABASE backup_src") }
        }
    }
}
