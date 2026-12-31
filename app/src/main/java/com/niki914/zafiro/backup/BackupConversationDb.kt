package com.niki914.zafiro.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.conversation.CONVERSATION_DB_VERSION
import com.niki914.zafiro.conversation.ConversationRepository
import com.niki914.zafiro.conversation.DEFAULT_CONVERSATION_DB_NAME
import com.niki914.zafiro.conversation.createConversationDatabase
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

internal interface ConversationDbExporter {
    suspend fun conversationCount(): Int
    suspend fun forEachMediaPage(block: suspend (List<EntryBackup>) -> Unit)
    suspend fun exportSnapshotTo(target: File)
}

internal class LiveConversationDbExporter(
    private val context: Context,
    private val repository: ConversationRepository,
) : ConversationDbExporter {
    override suspend fun conversationCount(): Int = repository.backupConversations().size

    override suspend fun forEachMediaPage(block: suspend (List<EntryBackup>) -> Unit) {
        var afterConversationId = ""
        var afterId = ""
        while (true) {
            val page = repository.backupMediaEntryPage(afterConversationId, afterId, MEDIA_PAGE_SIZE)
            if (page.isEmpty()) return
            block(
                page.map { row ->
                    EntryBackup(
                        conversationId = row.conversationId,
                        id = row.id,
                        parentId = row.parentId,
                        timestamp = row.timestamp,
                        messageJson = row.messageJson,
                    )
                },
            )
            val last = page.last()
            afterConversationId = last.conversationId
            afterId = last.id
        }
    }

    override suspend fun exportSnapshotTo(target: File) {
        target.parentFile?.mkdirs()
        deleteSqliteFiles(target)
        val vacuumed = runCatchingCancellable {
            repository.exportDatabaseSnapshot(target.absolutePath)
        }
        if (vacuumed.isSuccess) return
        // WHY: Android 8/9 (API 26-28) ships SQLite < 3.27 without VACUUM INTO; checkpoint WAL and copy the DB file.
        deleteSqliteFiles(target)
        repository.checkpointWal()
        val liveDb = context.getDatabasePath(DEFAULT_CONVERSATION_DB_NAME)
        if (!liveDb.isFile) throw vacuumed.exceptionOrNull()!!
        liveDb.copyTo(target, overwrite = true)
    }
}

internal fun conversationStateJson(appStateJson: String): String {
    val root = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>(3)
    root["last_opened_conversation_id"] = JsonPrimitive(appStateText(appStateJson, "last_opened_conversation_id"))
    root["draft_text"] = JsonPrimitive(appStateText(appStateJson, "draft_text"))
    root["pinned_conversations"] = appStateElement(appStateJson, "pinned_conversations")
    return JsonObject(root).toString()
}

internal fun rewriteExportedDbImages(dbFile: File, pathToRef: Map<String, String>) {
    if (pathToRef.isEmpty()) return
    val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE)
    try {
        db.rawQuery("PRAGMA journal_mode = DELETE", null).use { it.moveToFirst() }
        val updates = ArrayList<Triple<String, String, String>>()
        db.rawQuery(
            "SELECT conversation_id, id, message_json FROM conversation_entry WHERE message_json LIKE '%\"mimeType\"%'",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val convId = cursor.getString(0)
                val id = cursor.getString(1)
                val raw = cursor.getString(2)
                val rewritten = rewriteEntryMessageJson(raw, pathToRef)
                if (rewritten != raw) updates += Triple(convId, id, rewritten)
            }
        }
        if (updates.isNotEmpty()) {
            db.beginTransaction()
            try {
                val stmt = db.compileStatement(
                    "UPDATE conversation_entry SET message_json = ? WHERE conversation_id = ? AND id = ?",
                )
                stmt.use {
                    updates.forEach { (convId, id, rewritten) ->
                        it.bindString(1, rewritten)
                        it.bindString(2, convId)
                        it.bindString(3, id)
                        it.executeUpdateDelete()
                        it.clearBindings()
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    } finally {
        db.close()
        deleteSqliteSidecars(dbFile)
    }
}

internal suspend fun applyConversationsFromDb(
    context: Context,
    store: BackupStore,
    zip: StreamingZipReader,
    local: BackupSnapshot,
    strategy: BackupStrategy,
    restore: Boolean,
): Pair<PartitionChangeCounts, BackupSnapshot> {
    val tempDb = File(store.scratchDir(), "import-${System.nanoTime()}.db")
    try {
        if (!zip.copyToFile(CONVERSATIONS_DB_ENTRY, tempDb)) error("missing conversations db")
        val version = validateImportedDb(tempDb)
        if (version < CONVERSATION_DB_VERSION) {
            migrateImportedDb(context, tempDb)
        }
        val importRows = readConversationHeaders(tempDb)
        val replaceSame = restore || strategy == BackupStrategy.Overwrite
        val plan = conversationUpsertPlan(importRows, local, replaceSame, restore)
        if (plan.upsertIds.isNotEmpty()) {
            rewriteImportedDbBlobs(tempDb, zip, store.imageDir(), plan.upsertIds)
        }
        val appStateJson = overlayConversationStateJson(
            local.appStateJson,
            zip.bytes(CONVERSATIONS_STATE_ENTRY)?.toString(Charsets.UTF_8),
        )
        store.writeConversationsFromDb(
            conversations = plan.upserts,
            deleteIds = plan.deleteIds,
            appStateJson = appStateJson,
        ) { emit ->
            streamDbEntries(tempDb, plan.upsertIds, emit)
        }
        return plan.counts to local.copy(
            conversations = plan.upserts,
            entries = emptyList(),
            appStateJson = appStateJson,
        )
    } finally {
        deleteSqliteFiles(tempDb)
    }
}

private fun validateImportedDb(dbFile: File): Int {
    val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
    try {
        val check = db.rawQuery("PRAGMA quick_check", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
        if (check != "ok") error("corrupt conversations db: $check")
        val version = db.rawQuery("PRAGMA user_version", null).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
        if (version <= 0 || version > CONVERSATION_DB_VERSION) {
            error("unsupported conversations db version: $version")
        }
        return version
    } finally {
        db.close()
    }
}

private suspend fun migrateImportedDb(context: Context, dbFile: File) {
    val migrated = createConversationDatabase(context, dbFile.absolutePath)
    try {
        migrated.conversationDao().listAllConversations()
    } finally {
        migrated.close()
    }
    deleteSqliteSidecars(dbFile)
}

private fun readConversationHeaders(dbFile: File): List<ConversationWire> {
    val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
    try {
        val rows = ArrayList<ConversationWire>()
        db.rawQuery(
            "SELECT id, title, title_edited, created_at, updated_at, last_message_preview, " +
                "turn_count, leaf_id, config_id, has_unread, root_id, parent_id, fork_turn " +
                "FROM conversation",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += ConversationWire(
                    id = cursor.getString(0),
                    title = cursor.getString(1),
                    titleEdited = cursor.getInt(2) != 0,
                    createdAt = cursor.getLong(3),
                    updatedAt = cursor.getLong(4),
                    lastMessagePreview = cursor.getString(5),
                    turnCount = cursor.getInt(6),
                    leafId = if (cursor.isNull(7)) null else cursor.getString(7),
                    configId = cursor.getString(8),
                    hasUnread = cursor.getInt(9) != 0,
                    rootId = cursor.getString(10),
                    parentId = if (cursor.isNull(11)) null else cursor.getString(11),
                    forkTurn = if (cursor.isNull(12)) null else cursor.getInt(12),
                )
            }
        }
        return rows
    } finally {
        db.close()
    }
}

private fun streamDbEntries(
    dbFile: File,
    upsertIds: Set<String>,
    emit: (
        conversationId: String,
        id: String,
        parentId: String?,
        timestamp: Long,
        messageJson: String,
    ) -> Unit,
) {
    if (upsertIds.isEmpty()) return
    val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
    try {
        db.rawQuery(
            "SELECT conversation_id, id, parent_id, timestamp, message_json FROM conversation_entry",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val convId = cursor.getString(0)
                if (convId !in upsertIds) continue
                emit(
                    convId,
                    cursor.getString(1),
                    if (cursor.isNull(2)) null else cursor.getString(2),
                    cursor.getLong(3),
                    cursor.getString(4),
                )
            }
        }
    } finally {
        db.close()
    }
}

private fun rewriteImportedDbBlobs(
    dbFile: File,
    zip: StreamingZipReader,
    imageDir: File,
    upsertIds: Set<String>,
) {
    val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE)
    try {
        db.rawQuery("PRAGMA journal_mode = DELETE", null).use { it.moveToFirst() }
        val blobPaths = HashMap<String, String>()
        val updates = ArrayList<Triple<String, String, String>>()
        db.rawQuery(
            "SELECT conversation_id, id, message_json FROM conversation_entry WHERE message_json LIKE '%blobs/%'",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val convId = cursor.getString(0)
                if (convId !in upsertIds) continue
                val id = cursor.getString(1)
                val raw = cursor.getString(2)
                var text = raw
                blobRef.findAll(raw)
                    .map { it.value to it.groupValues[1] }
                    .distinctBy { it.first }
                    .forEach { (ref, hash) ->
                        val localPath = blobPaths[ref] ?: run {
                            val bytes = zip.bytes(ref) ?: return@forEach
                            val path = File(imageDir, "${hash.take(8)}.jpg").absolutePath
                            writeImageIfAbsent(imageDir, path, bytes)
                            path.also { blobPaths[ref] = it }
                        }
                        text = text.replace(ref, localPath)
                    }
                if (text != raw) updates += Triple(convId, id, text)
            }
        }
        if (updates.isNotEmpty()) {
            db.beginTransaction()
            try {
                val stmt = db.compileStatement(
                    "UPDATE conversation_entry SET message_json = ? WHERE conversation_id = ? AND id = ?",
                )
                stmt.use {
                    updates.forEach { (convId, id, rewritten) ->
                        it.bindString(1, rewritten)
                        it.bindString(2, convId)
                        it.bindString(3, id)
                        it.executeUpdateDelete()
                        it.clearBindings()
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    } finally {
        db.close()
        deleteSqliteSidecars(dbFile)
    }
}

private fun overlayConversationStateJson(localJson: String, stateJson: String?): String {
    if (stateJson == null) return localJson
    val parsed = parseObjectOrNull(stateJson) ?: return localJson
    val doc = ConversationDocument(
        conversations = emptyList(),
        entries = emptyList(),
        lastOpenedConversationId = (parsed["last_opened_conversation_id"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        draftText = (parsed["draft_text"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        pinnedConversations = parsed["pinned_conversations"] ?: JsonArray(emptyList()),
    )
    return overlayConversationState(localJson, doc)
}

internal fun deleteSqliteSidecars(dbFile: File) {
    File("${dbFile.path}-wal").delete()
    File("${dbFile.path}-shm").delete()
    File("${dbFile.path}-journal").delete()
}

internal fun deleteSqliteFiles(dbFile: File) {
    dbFile.delete()
    deleteSqliteSidecars(dbFile)
}

private const val MEDIA_PAGE_SIZE = 1000
