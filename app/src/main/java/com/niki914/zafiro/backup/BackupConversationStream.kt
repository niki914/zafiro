package com.niki914.zafiro.backup

import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.BufferedReader
import java.io.File
import java.io.Reader

// WHY: slices one JSON value at a time from a Reader, so a huge conversations.json is never materialized whole.
internal class ConversationDocumentParser(reader: Reader) {
    private val reader = BufferedReader(reader)
    private var lookahead = UNSET

    var lastOpenedConversationId: String = ""
        private set
    var draftText: String = ""
        private set
    var pinnedConversations: JsonElement = JsonArray(emptyList())
        private set

    fun readUntilEntries(): List<ConversationWire> {
        expect('{')
        var conversations: List<ConversationWire> = emptyList()
        var first = true
        while (true) {
            skipWhitespace()
            if (peek() == '}'.code) {
                next()
                break
            }
            if (!first) expect(',')
            first = false
            val key = readString()
            expect(':')
            when (key) {
                "conversations" -> conversations = readConversationArray()
                "entries" -> {
                    expect('[')
                    return conversations
                }
                else -> readRawValue()
            }
        }
        error("conversations document has no entries")
    }

    suspend fun readEntriesRaw(onEntry: suspend (String) -> Unit) {
        skipWhitespace()
        if (peek() == ']'.code) {
            next()
            return
        }
        while (true) {
            onEntry(readRawValue())
            skipWhitespace()
            when (next()) {
                ','.code -> Unit
                ']'.code -> return
                else -> error("malformed entries array")
            }
        }
    }

    fun readTail() {
        skipWhitespace()
        if (peek() == '}'.code) {
            next()
            return
        }
        expect(',')
        while (true) {
            skipWhitespace()
            if (peek() == '}'.code) {
                next()
                return
            }
            val key = readString()
            expect(':')
            when (key) {
                "last_opened_conversation_id" -> lastOpenedConversationId = readStringField()
                "draft_text" -> draftText = readStringField()
                "pinned_conversations" -> pinnedConversations = backupJson.parseToJsonElement(readRawValue())
                else -> readRawValue()
            }
            skipWhitespace()
            when (peek()) {
                ','.code -> next()
                '}'.code -> {
                    next()
                    return
                }
                else -> error("malformed document tail")
            }
        }
    }

    private fun readConversationArray(): List<ConversationWire> {
        expect('[')
        val rows = mutableListOf<ConversationWire>()
        skipWhitespace()
        if (peek() == ']'.code) {
            next()
            return rows
        }
        while (true) {
            rows += backupJson.decodeFromString(ConversationWire.serializer(), readRawValue())
            skipWhitespace()
            when (next()) {
                ','.code -> Unit
                ']'.code -> return rows
                else -> error("malformed conversations array")
            }
        }
    }

    private fun readStringField(): String {
        val element = backupJson.parseToJsonElement(readRawValue())
        return (element as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    internal fun readString(): String {
        val element = backupJson.parseToJsonElement(readRawValue())
        return (element as? JsonPrimitive)?.contentOrNull ?: error("expected JSON string")
    }

    internal fun readRawValue(): String {
        skipWhitespace()
        val out = StringBuilder()
        when (val first = next()) {
            '"'.code -> {
                out.append('"')
                appendStringBody(out)
            }
            '{'.code, '['.code -> {
                out.append(first.toChar())
                appendCompositeBody(out)
            }
            -1 -> error("unexpected end of JSON")
            else -> {
                out.append(first.toChar())
                while (true) {
                    val peeked = peek()
                    if (peeked == -1 || peeked.toChar() in ",}] \t\n\r") break
                    out.append(next().toChar())
                }
            }
        }
        return out.toString()
    }

    private fun appendCompositeBody(out: StringBuilder) {
        var depth = 1
        while (depth > 0) {
            val c = next()
            if (c == -1) error("unterminated JSON value")
            out.append(c.toChar())
            when (c) {
                '"'.code -> appendStringBody(out)
                '{'.code, '['.code -> depth++
                '}'.code, ']'.code -> depth--
            }
        }
    }

    private fun appendStringBody(out: StringBuilder) {
        while (true) {
            val c = next()
            if (c == -1) error("unterminated JSON string")
            out.append(c.toChar())
            when (c) {
                '\\'.code -> {
                    val escaped = next()
                    if (escaped == -1) error("unterminated JSON escape")
                    out.append(escaped.toChar())
                }
                '"'.code -> return
            }
        }
    }

    private fun expect(expected: Char) {
        skipWhitespace()
        val actual = next()
        if (actual != expected.code) error("expected '$expected' in JSON")
    }

    private fun skipWhitespace() {
        while (peek().toChar() in " \t\n\r" && peek() != -1) next()
    }

    private fun peek(): Int {
        if (lookahead == UNSET) lookahead = reader.read()
        return lookahead
    }

    private fun next(): Int {
        if (lookahead != UNSET) {
            val value = lookahead
            lookahead = UNSET
            return value
        }
        return reader.read()
    }

    private companion object {
        const val UNSET = -2
    }
}

// WHY: parse one entry at a time from the zip stream and hand batches to the store; nothing accumulates whole.
internal suspend fun applyConversationsStreaming(
    store: BackupStore,
    zip: StreamingZipReader,
    local: BackupSnapshot,
    strategy: BackupStrategy,
    restore: Boolean,
): Pair<PartitionChangeCounts, BackupSnapshot> {
    val stream = zip.stream(BackupPartition.Conversations.jsonName) ?: error("missing conversations")
    return stream.bufferedReader(Charsets.UTF_8).use { reader ->
        val parser = ConversationDocumentParser(reader)
        val replaceSame = restore || strategy == BackupStrategy.Overwrite
        val plan = conversationUpsertPlan(parser.readUntilEntries(), local, replaceSame, restore)
        val seenImagePaths = mutableSetOf<String>()
        val batches = flow {
            val batch = mutableListOf<EntryBackup>()
            val images = linkedMapOf<String, ByteArray>()
            parser.readEntriesRaw { raw ->
                val entry = backupJson.decodeFromString(EntryWire.serializer(), raw)
                if (entry.conversationId in plan.upsertIds) {
                    batch += EntryBackup(
                        conversationId = entry.conversationId,
                        id = entry.id,
                        parentId = entry.parentId,
                        timestamp = entry.timestamp,
                        messageJson = rewriteBlobRefsStreaming(
                            entry.message.toString(), zip, store.imageDir(), seenImagePaths, images,
                        ),
                    )
                    if (batch.size >= ENTRY_BATCH_SIZE) {
                        emit(ConversationEntryBatch(batch.toList(), LinkedHashMap(images)))
                        batch.clear()
                        images.clear()
                    }
                }
            }
            if (batch.isNotEmpty()) emit(ConversationEntryBatch(batch.toList(), LinkedHashMap(images)))
            parser.readTail()
        }
        fun tailDocument() = ConversationDocument(
            conversations = emptyList(),
            entries = emptyList(),
            lastOpenedConversationId = parser.lastOpenedConversationId,
            draftText = parser.draftText,
            pinnedConversations = parser.pinnedConversations,
        )
        store.writeConversationsStreaming(
            conversations = plan.upserts,
            deleteIds = plan.deleteIds,
            appStateJson = { overlayConversationState(local.appStateJson, tailDocument()) },
            entries = batches,
        )
        val appStateJson = overlayConversationState(local.appStateJson, tailDocument())
        plan.counts to local.copy(
            conversations = plan.upserts,
            entries = emptyList(),
            appStateJson = appStateJson,
        )
    }
}

private const val ENTRY_BATCH_SIZE = 500

internal data class ConversationUpsertPlan(
    val upserts: List<ConversationBackup>,
    val deleteIds: List<String>,
    val upsertIds: Set<String>,
    val counts: PartitionChangeCounts,
)

internal fun conversationUpsertPlan(
    importConversations: List<ConversationWire>,
    local: BackupSnapshot,
    replaceSame: Boolean,
    restore: Boolean = false,
): ConversationUpsertPlan {
    val localById = local.conversations.associateBy { it.id }
    val importRows = importConversations.distinctBy { it.id }
    val importIds = importRows.map { it.id }.toSet()
    val upserts = mutableListOf<ConversationBackup>()
    var added = 0
    var replaced = 0
    var skipped = 0
    importRows.forEach { row ->
        when {
            row.id !in localById -> {
                added++
                upserts += row.toBackup()
            }
            replaceSame -> {
                replaced++
                upserts += row.toBackup()
            }
            else -> skipped++
        }
    }
    val deleteIds = mutableListOf<String>()
    var untouched = 0
    local.conversations.forEach { row ->
        if (row.id in importIds) return@forEach
        if (restore) deleteIds += row.id else untouched++
    }
    return ConversationUpsertPlan(
        upserts = upserts,
        deleteIds = deleteIds,
        upsertIds = upserts.map { it.id }.toSet(),
        counts = PartitionChangeCounts(added, replaced, skipped, untouched),
    )
}

private fun ConversationWire.toBackup(): ConversationBackup {
    return ConversationBackup(
        id = id,
        title = title,
        titleEdited = titleEdited,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastMessagePreview = lastMessagePreview,
        turnCount = turnCount,
        leafId = leafId,
        configId = configId,
        hasUnread = hasUnread,
        rootId = rootId.ifBlank { id },
        parentId = parentId,
        forkTurn = forkTurn,
    )
}

internal fun overlayConversationState(localJson: String, document: ConversationDocument): String {
    val local = parseObjectOrNull(localJson) ?: JsonObject(emptyMap())
    return local
        .withKey("last_opened_conversation_id", JsonPrimitive(document.lastOpenedConversationId))
        .withKey("draft_text", JsonPrimitive(document.draftText))
        .withKey("pinned_conversations", document.pinnedConversations)
        .toString()
}

private fun rewriteBlobRefsStreaming(
    json: String,
    zip: StreamingZipReader,
    imageDir: File,
    seenImagePaths: MutableSet<String>,
    batchImages: MutableMap<String, ByteArray>,
): String {
    var text = json
    blobRef.findAll(json)
        .map { it.value to it.groupValues[1] }
        .distinctBy { it.first }
        .forEach { (ref, hash) ->
            val bytes = zip.bytes(ref) ?: return@forEach
            val path = File(imageDir, "${hash.take(8)}.jpg").absolutePath
            if (seenImagePaths.add(path)) batchImages[path] = bytes
            text = text.replace(ref, path)
        }
    return text
}
