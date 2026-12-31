package com.niki914.zafiro.backup

import com.niki914.okia.message.Message
import com.niki914.zafiro.api.util.tryOrNull
import com.niki914.zafiro.mod.dynamic.HookStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import java.io.BufferedWriter
import java.io.File
import java.io.OutputStreamWriter

internal object BackupExporter {

    fun export(request: BackupRequest, snapshot: BackupSnapshot, output: File) {
        runBlocking { exportStreaming(request, snapshot, pager = null, output) }
    }

    // WHY: streams conversations.db (live DB) or paged JSON (in-memory tests) straight to the zip without holding the table in RAM.
    suspend fun exportStreaming(
        request: BackupRequest,
        snapshot: BackupSnapshot,
        pager: ConversationPager?,
        output: File,
        dbExporter: ConversationDbExporter? = null,
        scratchDir: File? = null,
    ) {
        val source = pager ?: SnapshotPager(snapshot)
        val secrets = if (request.includeSecrets) SecretsMode.Included else SecretsMode.Stripped
        val shapes = linkedMapOf<BackupPartition, ListShape>()
        var externalPaths = 0

        StreamingZipWriter(output).use { zip ->
            if (BackupGroup.Conversations in request.groups) {
                if (dbExporter != null) {
                    val imageEntries = ArrayList<Triple<String, String, String>>()
                    val blobs = BlobCollector { ref, bytes -> zip.bytesEntry(ref, bytes) }
                    dbExporter.forEachMediaPage { page ->
                        page.forEach { entry ->
                            if (!mightHaveMediaOrAttachments(entry.messageJson)) return@forEach
                            if (mightHaveImage(entry.messageJson)) {
                                imageEntries += Triple(entry.conversationId, entry.id, entry.messageJson)
                            }
                            val message = tryOrNull {
                                backupJson.decodeFromString(Message.serializer(), entry.messageJson)
                            }
                            if (message != null) {
                                externalPaths += externalAttachmentCount(message)
                                imagePaths(message).forEach { blobs.remember(it, snapshot.readImage) }
                            }
                        }
                    }
                    val tempRoot = scratchDir ?: output.parentFile ?: File(".")
                    val tempDb = File(tempRoot, "export-${System.nanoTime()}.db")
                    val blobEntries: List<Pair<String, String>>
                    try {
                        dbExporter.exportSnapshotTo(tempDb)
                        blobEntries = rewriteExportedDbImages(tempDb, imageEntries, blobs.pathToRef)
                        zip.fileEntry(CONVERSATIONS_DB_ENTRY, tempDb)
                    } finally {
                        deleteSqliteFiles(tempDb)
                    }
                    zip.bytesEntry(
                        CONVERSATIONS_STATE_ENTRY,
                        conversationStateJson(snapshot.appStateJson, blobEntries).toByteArray(),
                    )
                    val count = dbExporter.conversationCount()
                    shapes[BackupPartition.Conversations] = ListShape(
                        if (count == 0) PartitionState.Empty else PartitionState.Items,
                        count,
                    )
                } else {
                    val conversations = source.conversations()
                    // WHY: ZipOutputStream allows only one open entry at a time, so blobs must be written before conversations.json.
                    val blobs = BlobCollector { ref, bytes -> zip.bytesEntry(ref, bytes) }
                    source.forEachPage { page ->
                        page.forEach { entry ->
                            if (!mightHaveMediaOrAttachments(entry.messageJson)) return@forEach
                            val message = tryOrNull {
                                backupJson.decodeFromString(Message.serializer(), entry.messageJson)
                            }
                            if (message != null) {
                                externalPaths += externalAttachmentCount(message)
                                imagePaths(message).forEach { blobs.remember(it, snapshot.readImage) }
                            }
                        }
                    }
                    zip.entry(BackupPartition.Conversations.jsonName) { out ->
                        val writer = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8))
                        writer.write("""{"conversations":[""")
                        conversations.forEachIndexed { index, row ->
                            if (index > 0) writer.write(",")
                            writer.write(backupJson.encodeToString(ConversationWire.serializer(), row.toWire()))
                        }
                        writer.write("""],"entries":[""")
                        var first = true
                        source.forEachPage { page ->
                            page.forEach { entry ->
                                val messageJson = rewriteEntryMessageJson(entry.messageJson, blobs.pathToRef)
                                if (!first) writer.write(",")
                                first = false
                                writer.write(entryHeader(entry))
                                writer.write(messageJson)
                                writer.write("}")
                            }
                        }
                        writer.write("]")
                        writer.write(",\"last_opened_conversation_id\":")
                        writer.write(JsonPrimitive(appStateText(snapshot.appStateJson, "last_opened_conversation_id")).toString())
                        writer.write(",\"draft_text\":")
                        writer.write(JsonPrimitive(appStateText(snapshot.appStateJson, "draft_text")).toString())
                        writer.write(",\"pinned_conversations\":")
                        writer.write(appStateElement(snapshot.appStateJson, "pinned_conversations").toString())
                        writer.write("}")
                        writer.flush()
                    }
                    shapes[BackupPartition.Conversations] = ListShape(
                        if (conversations.isEmpty()) PartitionState.Empty else PartitionState.Items,
                        conversations.size,
                    )
                }
                zip.bytesEntry(BackupPartition.Memory.jsonName, snapshot.memoryJson.toByteArray())
                shapes[BackupPartition.Memory] = listShape(snapshot.memoryJson, BackupPartition.Memory)
            }
            if (BackupGroup.Config in request.groups) {
                val models = if (request.includeSecrets) snapshot.modelsJson else stripModelSecrets(snapshot.modelsJson)
                zip.bytesEntry(BackupPartition.Models.jsonName, models.toByteArray())
                shapes[BackupPartition.Models] = listShape(models, BackupPartition.Models)
                val preferences = preferencesDocument(snapshot.appStateJson)
                zip.bytesEntry(BackupPartition.Preferences.jsonName, preferences.toByteArray())
                shapes[BackupPartition.Preferences] = listShape(preferences, BackupPartition.Preferences)
                zip.bytesEntry(BackupPartition.UiStyles.jsonName, snapshot.uiStylesJson.toByteArray())
                shapes[BackupPartition.UiStyles] = listShape(snapshot.uiStylesJson, BackupPartition.UiStyles)
            }
            if (BackupGroup.Tools in request.groups) {
                suspend fun writeText(partition: BackupPartition, text: String) {
                    zip.bytesEntry(partition.jsonName, text.toByteArray())
                    shapes[partition] = listShape(text, partition)
                }
                val servers = if (request.includeSecrets) snapshot.mcpServersJson else stripMcpHeaderSecrets(snapshot.mcpServersJson)
                writeText(BackupPartition.McpServers, servers)
                val service = if (request.includeSecrets) snapshot.mcpServiceJson else stripBearer(snapshot.mcpServiceJson)
                writeText(BackupPartition.McpService, service)
                writeText(BackupPartition.BuiltinTools, snapshot.builtinToolsJson)
                writeText(
                    BackupPartition.PyTools,
                    replaceDownloadDirs(snapshot.pyToolsJson, snapshot.pyInstallApkDir, snapshot.pyDownloadFileDir),
                )
                writeText(BackupPartition.TextActions, snapshot.textActionsJson)
                writeText(BackupPartition.QuickPrompts, snapshot.quickPromptsJson)
            }
            if (BackupGroup.Skills in request.groups) {
                zip.bytesEntry("$SKILLS_PREFIX/status.json", snapshot.skillsStatusJson.toByteArray())
                var count = 0
                snapshot.skills.forEach { skill ->
                    if (!safeSkillId(skill.id)) return@forEach
                    packSkillFiles(skill).forEach { (relative, bytes) ->
                        if (relative == "SKILL.md") count++
                        zip.bytesEntry("$SKILLS_PREFIX/${skill.id}/$relative", bytes)
                    }
                }
                shapes[BackupPartition.Skills] = ListShape(
                    if (count == 0) PartitionState.Empty else PartitionState.Items,
                    count,
                )
            }
            if (BackupGroup.Hooks in request.groups) {
                // WHY: presence is the explicit-empty marker so an empty Hooks backup still clears suites on Overwrite; content is never read.
                zip.bytesEntry("$HOOKS_PREFIX/status.json", "{}".toByteArray())
                var count = 0
                snapshot.hooks.forEach { suite ->
                    if (!HookStore.isValidSuiteName(suite.name)) return@forEach
                    suite.files.forEach { (relative, bytes) ->
                        if (!safeHookFile(relative)) return@forEach
                        if (relative == HookStore.MANIFEST_FILE_NAME) count++
                        zip.bytesEntry("$HOOKS_PREFIX/${suite.name}/$relative", bytes)
                    }
                }
                shapes[BackupPartition.Hooks] = ListShape(
                    if (count == 0) PartitionState.Empty else PartitionState.Items,
                    count,
                )
            }
            if (BackupGroup.ExecutionRules in request.groups) {
                zip.bytesEntry(BackupPartition.ExecutionRules.jsonName, snapshot.executionRulesJson.toByteArray())
                shapes[BackupPartition.ExecutionRules] = listShape(snapshot.executionRulesJson, BackupPartition.ExecutionRules)
            }
            if (BackupGroup.TakeoverRules in request.groups) {
                zip.bytesEntry(BackupPartition.TakeoverRules.jsonName, snapshot.takeoverRulesJson.toByteArray())
                shapes[BackupPartition.TakeoverRules] = listShape(snapshot.takeoverRulesJson, BackupPartition.TakeoverRules)
            }
            if (BackupGroup.MaskingRules in request.groups) {
                zip.bytesEntry(BackupPartition.MaskingRules.jsonName, snapshot.maskingRulesJson.toByteArray())
                shapes[BackupPartition.MaskingRules] = listShape(snapshot.maskingRulesJson, BackupPartition.MaskingRules)
            }
            zip.bytesEntry("manifest.json", manifestBytes(request, secrets, shapes, externalPaths))
        }
    }

    fun inspect(file: File): InspectResult {
        val reader = tryOrNull { StreamingZipReader(file) } ?: return InspectResult.Rejected(RejectReason.NotAnArchive)
        return reader.use {
            if (it.unsafe) {
                InspectResult.Rejected(RejectReason.UnsafePath)
            } else {
                inspectArchive(it.names) { name -> it.bytes(name) }
            }
        }
    }

    private class SnapshotPager(private val snapshot: BackupSnapshot) : ConversationPager {
        override suspend fun conversations(): List<ConversationBackup> = snapshot.conversations

        override suspend fun forEachPage(block: suspend (List<EntryBackup>) -> Unit) {
            snapshot.entries.chunked(PAGE_SIZE).forEach { block(it) }
        }
    }

    private fun manifestBytes(
        request: BackupRequest,
        secrets: SecretsMode,
        shapes: Map<BackupPartition, ListShape>,
        externalPaths: Int,
    ): ByteArray {
        val present = BackupPartition.entries.filter { partition -> partition.group in request.groups }
        val groups = present.groupBy { it.group }.mapKeys { it.key.id }
            .mapValues { (_, partitions) -> partitions.map { it.id } }
        val wires = present.associate { partition ->
            val shape = shapes[partition] ?: ListShape(PartitionState.Empty, 0)
            partition.id to PartitionWire(
                group = partition.group.id,
                count = shape.count,
                state = shape.state.wire,
                apply = partition.apply.wire,
                singletonApply = partition.singletonApply?.wire,
            )
        }
        val document = ManifestDocument(
            formatVersion = FORMAT_VERSION,
            appVersion = request.appVersion,
            createdAt = request.createdAtMillis,
            secrets = secrets.wire,
            groups = groups,
            partitions = wires,
            externalAttachmentPaths = externalPaths,
        )
        return backupJson.encodeToString(ManifestDocument.serializer(), document).toByteArray()
    }
}

private const val PAGE_SIZE = 256
private const val SKILLS_PREFIX = "partitions/skills"
private const val HOOKS_PREFIX = "partitions/hooks"

internal fun safeHookFile(relative: String): Boolean {
    if (!safeRelative(relative)) return false
    return relative == HookStore.MANIFEST_FILE_NAME || relative.startsWith("${HookStore.SRC_DIR_NAME}/")
}

private fun ConversationBackup.toWire(): ConversationWire = ConversationWire(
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

private fun entryHeader(entry: EntryBackup): String = buildString {
    append("{\"conversation_id\":")
    append(JsonPrimitive(entry.conversationId).toString())
    append(",\"id\":")
    append(JsonPrimitive(entry.id).toString())
    append(",\"parent_id\":")
    append(JsonPrimitive(entry.parentId).toString())
    append(",\"timestamp\":")
    append(entry.timestamp)
    append(",\"message\":")
}

private fun String.toByteArray(): ByteArray = toByteArray(Charsets.UTF_8)
