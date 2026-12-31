package com.niki914.zafiro.backup

import android.content.Context
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.api.util.tryOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

enum class BackupStrategy {
    Merge,

    Overwrite,
}

data class BackupApplyFailure(
    val partitionId: String,
    val message: String,
    val rolledBack: Boolean,
    val stackTrace: String = "",
)

data class BackupApplyReport(
    val counts: Map<String, PartitionChangeCounts>,
    val snapshotPath: String?,
    val failure: BackupApplyFailure?,
    val restartRequired: List<String>,
)

enum class ApplyRejectReason {
    NewerFormat,
    UnsafePath,
    NotAnArchive,
    MissingManifest,
    GroupNotInArchive,
}

sealed interface BackupApplyResult {
    data class Report(val report: BackupApplyReport) : BackupApplyResult
    data class Rejected(val reason: ApplyRejectReason) : BackupApplyResult

    data object Cancelled : BackupApplyResult
}

internal object BackupImporter {

    suspend fun apply(
        context: Context,
        source: File,
        selectedGroups: Set<BackupGroup>,
        strategy: BackupStrategy,
        isCancelled: () -> Boolean = { false },
    ): BackupApplyResult = withContext(Dispatchers.IO) {
        apply(
            source = source,
            selectedGroups = selectedGroups,
            strategy = strategy,
            store = LiveBackupStore(context),
            snapshotsDir = File(context.filesDir, SNAPSHOT_DIR),
            nowMillis = System.currentTimeMillis(),
            sync = { partitions ->
                if (BackupPartition.Preferences in partitions || BackupPartition.UiStyles in partitions) syncPreferenceRuntime()
            },
            isCancelled = isCancelled,
        )
    }

    suspend fun apply(
        context: Context,
        source: InputStream,
        selectedGroups: Set<BackupGroup>,
        strategy: BackupStrategy,
    ): BackupApplyResult = withContext(Dispatchers.IO) {
        val store = LiveBackupStore(context)
        val file = materialize(source, store.scratchDir())
        try {
            apply(
                source = file,
                selectedGroups = selectedGroups,
                strategy = strategy,
                store = store,
                snapshotsDir = File(context.filesDir, SNAPSHOT_DIR),
                nowMillis = System.currentTimeMillis(),
                sync = { partitions ->
                    if (BackupPartition.Preferences in partitions || BackupPartition.UiStyles in partitions) syncPreferenceRuntime()
                },
            )
        } finally {
            file.delete()
        }
    }

    suspend fun apply(
        source: InputStream,
        selectedGroups: Set<BackupGroup>,
        strategy: BackupStrategy,
        store: BackupStore,
        snapshotsDir: File,
        nowMillis: Long,
        sync: suspend (Set<BackupPartition>) -> Unit = {},
    ): BackupApplyResult {
        val file = materialize(source, store.scratchDir())
        return try {
            apply(file, selectedGroups, strategy, store, snapshotsDir, nowMillis, sync)
        } finally {
            file.delete()
        }
    }

    suspend fun apply(
        source: File,
        selectedGroups: Set<BackupGroup>,
        strategy: BackupStrategy,
        store: BackupStore,
        snapshotsDir: File,
        nowMillis: Long,
        sync: suspend (Set<BackupPartition>) -> Unit = {},
        isCancelled: () -> Boolean = { false },
    ): BackupApplyResult {
        if (isCancelled()) return BackupApplyResult.Cancelled
        if (selectedGroups.isEmpty()) return BackupApplyResult.Report(emptyReport())
        val reader = tryOrNull { StreamingZipReader(source) }
            ?: return BackupApplyResult.Rejected(ApplyRejectReason.NotAnArchive)
        try {
            if (reader.unsafe) return BackupApplyResult.Rejected(ApplyRejectReason.UnsafePath)
            val inspected = inspectArchive(reader.names) { name -> reader.bytes(name) }
            if (inspected is InspectResult.Rejected) {
                return BackupApplyResult.Rejected(inspected.reason.toApply())
            }
            val summary = (inspected as InspectResult.Ok).summary
            val present = summary.partitions.values.mapNotNull { BackupGroup.fromId(it.groupId) }.toSet()
            if (!present.containsAll(selectedGroups)) {
                return BackupApplyResult.Rejected(ApplyRejectReason.GroupNotInArchive)
            }
            val partitions = BackupPartition.entries.filter { partition ->
                partition.group in selectedGroups && partition.id in summary.partitions
            }
            if (isCancelled()) return BackupApplyResult.Cancelled
            val initialSnapshot = runCatchingCancellable {
                store.readLight(selectedGroups)
            }.getOrElse { throwable ->
                return BackupApplyResult.Report(
                    emptyReport(failure = failureOf(SNAPSHOT_PARTITION, throwable, rolledBack = false)),
                )
            }
            if (isCancelled()) return BackupApplyResult.Cancelled
            val snapshot = runCatchingCancellable {
                writeSnapshot(store, initialSnapshot, selectedGroups, snapshotsDir, nowMillis)
            }.getOrElse { throwable ->
                return BackupApplyResult.Report(
                    emptyReport(failure = failureOf(SNAPSHOT_PARTITION, throwable, rolledBack = false)),
                )
            }
            if (isCancelled()) return BackupApplyResult.Cancelled
            return applyPartitions(
                reader = reader,
                partitions = partitions,
                strategy = strategy,
                store = store,
                snapshot = snapshot,
                initialSnapshot = initialSnapshot,
                sync = sync,
                isCancelled = isCancelled,
            )
        } finally {
            reader.close()
        }
    }

    private suspend fun applyPartitions(
        reader: StreamingZipReader,
        partitions: List<BackupPartition>,
        strategy: BackupStrategy,
        store: BackupStore,
        snapshot: File,
        initialSnapshot: BackupSnapshot,
        sync: suspend (Set<BackupPartition>) -> Unit,
        isCancelled: () -> Boolean,
    ): BackupApplyResult {
        val applied = mutableListOf<BackupPartition>()
        val counts = linkedMapOf<String, PartitionChangeCounts>()
        var current = partitions.firstOrNull()?.id ?: SNAPSHOT_PARTITION
        var currentLocal = initialSnapshot
        val outcome = runCatchingCancellable {
            for (partition in partitions) {
                if (isCancelled()) return@applyPartitions onCancel(applied, counts, snapshot, store, current)
                current = partition.id
                val (writeCounts, updated) = applyOnePartition(
                    store = store,
                    zip = reader,
                    partition = partition,
                    local = currentLocal,
                    strategy = strategy,
                    restore = false,
                )
                counts[partition.id] = writeCounts
                applied += partition
                currentLocal = updated
            }
            if (isCancelled()) return@applyPartitions onCancel(applied, counts, snapshot, store, current)
        }
        val thrown = outcome.exceptionOrNull()
        if (thrown != null) {
            val rollbackError = rollback(applied, snapshot, store)
            val rolledBack = rollbackError == null
            val committed = if (rolledBack) emptySet() else applied.toSet()
            return BackupApplyResult.Report(
                BackupApplyReport(
                    counts = counts,
                    snapshotPath = snapshot.absolutePath,
                    failure = failureOf(current, thrown, rolledBack),
                    restartRequired = restartRequired(committed),
                ),
            )
        }
        val restart = restartRequired(applied).toMutableList()
        val synced = runCatchingCancellable { sync(applied.toSet()) }
        if (synced.isFailure &&
            BackupPartition.Preferences in applied &&
            BackupPartition.Preferences.id !in restart
        ) {
            restart += BackupPartition.Preferences.id
        }
        return BackupApplyResult.Report(
            BackupApplyReport(
                counts = counts,
                snapshotPath = snapshot.absolutePath,
                failure = null,
                restartRequired = restart,
            ),
        )
    }

    private suspend fun onCancel(
        applied: List<BackupPartition>,
        counts: Map<String, PartitionChangeCounts>,
        snapshot: File,
        store: BackupStore,
        current: String,
    ): BackupApplyResult {
        val error = rollback(applied, snapshot, store)
        if (error == null) return BackupApplyResult.Cancelled
        return BackupApplyResult.Report(
            BackupApplyReport(
                counts = counts,
                snapshotPath = snapshot.absolutePath,
                failure = failureOf(current, error, rolledBack = false),
                restartRequired = restartRequired(applied),
            ),
        )
    }

    private suspend fun rollback(
        applied: List<BackupPartition>,
        snapshot: File,
        store: BackupStore,
    ): Throwable? {
        val rollbackGroups = applied.map { it.group }.toSet()
        val reader = tryOrNull { StreamingZipReader(snapshot) } ?: return IllegalStateException("snapshot unreadable")
        if (reader.unsafe) {
            reader.close()
            return IllegalStateException("snapshot unreadable")
        }
        return reader.use {
            runCatchingCancellable {
                var currentLocal = store.readLight(rollbackGroups)
                for (partition in applied.asReversed()) {
                    val (_, updated) = applyOnePartition(
                        store = store,
                        zip = it,
                        partition = partition,
                        local = currentLocal,
                        strategy = BackupStrategy.Overwrite,
                        restore = true,
                    )
                    currentLocal = updated
                }
            }.exceptionOrNull()
        }
    }
}

private fun updateLocalSnapshot(local: BackupSnapshot, write: PartitionWrite): BackupSnapshot {
    return when (write) {
        is PartitionWrite.Document -> when (write.partition) {
            BackupPartition.Preferences -> local.copy(appStateJson = write.json)
            BackupPartition.UiStyles -> local.copy(uiStylesJson = write.json)
            BackupPartition.Memory -> local.copy(memoryJson = write.json)
            BackupPartition.Models -> local.copy(modelsJson = write.json)
            BackupPartition.McpServers -> local.copy(mcpServersJson = write.json)
            BackupPartition.McpService -> local.copy(mcpServiceJson = write.json)
            BackupPartition.BuiltinTools -> local.copy(builtinToolsJson = write.json)
            BackupPartition.PyTools -> local.copy(pyToolsJson = write.json)
            BackupPartition.TextActions -> local.copy(textActionsJson = write.json)
            BackupPartition.QuickPrompts -> local.copy(quickPromptsJson = write.json)
            BackupPartition.ExecutionRules -> local.copy(executionRulesJson = write.json)
            BackupPartition.TakeoverRules -> local.copy(takeoverRulesJson = write.json)
            BackupPartition.MaskingRules -> local.copy(maskingRulesJson = write.json)
            BackupPartition.Conversations, BackupPartition.Skills, BackupPartition.Hooks -> local
        }
        is PartitionWrite.Conversations -> local.copy(
            conversations = write.conversations,
            entries = write.entries,
            appStateJson = write.appStateJson,
        )
        is PartitionWrite.Skills -> local.copy(
            skillsStatusJson = write.statusJson,
            skills = write.skills,
        )
        is PartitionWrite.Hooks -> local.copy(
            hooks = local.hooks.filter { suite ->
                suite.name !in write.deleteIds && write.suites.none { it.name == suite.name }
            } + write.suites,
        )
    }
}

// WHY: external MCP service caches config in memory and does not reload on disk writes.
internal fun restartRequired(partitions: Collection<BackupPartition>): List<String> {
    return partitions.mapNotNull { partition ->
        if (partition == BackupPartition.McpService) partition.id else null
    }
}

internal fun pruneSnapshots(dir: File, keep: Int = SNAPSHOTS_KEPT) {
    val files = dir.listFiles()
        ?.filter { it.isFile && it.name.startsWith(SNAPSHOT_PREFIX) && it.name.endsWith(SNAPSHOT_SUFFIX) }
        ?.sortedBy { it.name }
        ?: return
    val extra = files.size - keep
    if (extra <= 0) return
    files.take(extra).forEach { it.delete() }
}

private suspend fun applyWrite(store: BackupStore, write: PartitionWrite) {
    when (write) {
        is PartitionWrite.Document -> store.writeDocument(write.partition, write.json)
        is PartitionWrite.Conversations -> store.writeConversations(
            conversations = write.conversations,
            entries = write.entries,
            deleteIds = write.deleteIds,
            appStateJson = write.appStateJson,
            imageFiles = write.imageFiles,
        )
        is PartitionWrite.Skills -> store.writeSkills(
            statusJson = write.statusJson,
            skills = write.skills,
            deleteIds = write.deleteIds,
        )
        is PartitionWrite.Hooks -> store.writeHooks(
            suites = write.suites,
            deleteIds = write.deleteIds,
        )
    }
}

private suspend fun applyOnePartition(
    store: BackupStore,
    zip: StreamingZipReader,
    partition: BackupPartition,
    local: BackupSnapshot,
    strategy: BackupStrategy,
    restore: Boolean,
): Pair<PartitionChangeCounts, BackupSnapshot> {
    if (partition == BackupPartition.Conversations) {
        val dbContext = store.contextForDb()
        if (dbContext != null && zip.hasEntry(CONVERSATIONS_DB_ENTRY)) {
            return applyConversationsFromDb(dbContext, store, zip, local, strategy, restore)
        }
        return applyConversationsStreaming(store, zip, local, strategy, restore)
    }
    val entries = partitionEntries(zip, partition)
    val write = planPartition(
        partition = partition,
        entries = entries,
        local = local,
        strategy = strategy,
        restore = restore,
        imageDir = store.imageDir(),
    )
    applyWrite(store, write)
    return write.counts to updateLocalSnapshot(local, write)
}

private fun partitionEntries(zip: StreamingZipReader, partition: BackupPartition): Map<String, ByteArray> {
    return when (partition) {
        BackupPartition.Skills -> zip.bytesByPrefix("partitions/skills/")
        BackupPartition.Hooks -> zip.bytesByPrefix("partitions/hooks/")
        else -> mapOf(partition.jsonName to (zip.bytes(partition.jsonName) ?: error("missing ${partition.id}")))
    }
}

private suspend fun writeSnapshot(
    store: BackupStore,
    snapshot: BackupSnapshot,
    groups: Set<BackupGroup>,
    dir: File,
    nowMillis: Long,
): File {
    val stamp = nowMillis.toString().padStart(15, '0')
    val unique = System.nanoTime().toString().padStart(18, '0')
    val file = File(dir, "$SNAPSHOT_PREFIX$stamp-$unique$SNAPSHOT_SUFFIX")
    val written = try {
        runCatchingCancellable {
            store.writeSnapshotFile(groups, nowMillis, snapshot, file)
            pruneSnapshots(dir)
        }
    } catch (cancelled: CancellationException) {
        file.delete()
        throw cancelled
    } catch (interrupted: InterruptedException) {
        file.delete()
        Thread.currentThread().interrupt()
        throw interrupted
    }
    if (written.isFailure) file.delete()
    written.getOrThrow()
    return file
}

private fun RejectReason.toApply(): ApplyRejectReason {
    return when (this) {
        RejectReason.NewerFormat -> ApplyRejectReason.NewerFormat
        RejectReason.UnsafePath -> ApplyRejectReason.UnsafePath
        RejectReason.NotAnArchive -> ApplyRejectReason.NotAnArchive
        RejectReason.MissingManifest -> ApplyRejectReason.MissingManifest
    }
}

private fun materialize(source: InputStream, scratch: File): File {
    scratch.mkdirs()
    val file = File(scratch, "incoming-${System.nanoTime()}.zafiro")
    file.outputStream().use { output -> source.copyTo(output) }
    return file
}

private fun emptyReport(failure: BackupApplyFailure? = null): BackupApplyReport {
    return BackupApplyReport(
        counts = emptyMap(),
        snapshotPath = null,
        failure = failure,
        restartRequired = emptyList(),
    )
}

private fun failureOf(
    partitionId: String,
    throwable: Throwable,
    rolledBack: Boolean,
): BackupApplyFailure {
    val message = throwable.message?.takeIf { it.isNotBlank() } ?: throwable.javaClass.simpleName
    return BackupApplyFailure(partitionId, message, rolledBack, throwable.stackTraceToString())
}

private const val SNAPSHOT_DIR = "backup/snapshots"
private const val SNAPSHOT_PREFIX = "snapshot-"
private const val SNAPSHOT_SUFFIX = ".zafiro"
private const val SNAPSHOTS_KEPT = 3
private const val SNAPSHOT_PARTITION = "snapshot"
