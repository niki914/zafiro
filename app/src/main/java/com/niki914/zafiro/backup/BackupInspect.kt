package com.niki914.zafiro.backup

import com.niki914.zafiro.api.util.tryOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

private const val SKILLS_PREFIX = "partitions/skills"
private const val HOOKS_PREFIX = "partitions/hooks"

// WHY: inspect never reads conversations.json; counts/external come from the manifest, so picking a huge file stays cheap.
internal fun inspectArchive(
    names: List<String>,
    readEntry: (String) -> ByteArray?,
): InspectResult {
    val manifestBytes = readEntry("manifest.json") ?: return InspectResult.Rejected(RejectReason.MissingManifest)
    val manifestText = manifestBytes.toString(Charsets.UTF_8)
    val root = parseObjectOrNull(manifestText) ?: return InspectResult.Rejected(RejectReason.MissingManifest)
    val version = (root["format_version"] as? JsonPrimitive)?.intOrNull
        ?: return InspectResult.Rejected(RejectReason.MissingManifest)
    if (version > FORMAT_VERSION) {
        return InspectResult.Rejected(RejectReason.NewerFormat)
    }
    val manifest = tryOrNull {
        backupJson.decodeFromJsonElement(ManifestDocument.serializer(), root)
    } ?: return InspectResult.Rejected(RejectReason.MissingManifest)
    val secrets = SecretsMode.fromWire(manifest.secrets)
        ?: return InspectResult.Rejected(RejectReason.MissingManifest)

    val texts = linkedMapOf<String, String>()
    val partitions = linkedMapOf<String, PartitionSummary>()
    BackupPartition.entries.forEach { partition ->
        val summary = summaryOf(partition, names, readEntry, manifest, texts) ?: return@forEach
        partitions[partition.id] = summary
    }
    val blobs = names.filter { it.startsWith("blobs/") && !it.endsWith("/") }.sorted()
    return InspectResult.Ok(
        summary = BackupSummary(
            formatVersion = version,
            appVersion = manifest.appVersion,
            createdAtMillis = manifest.createdAt,
            secrets = secrets,
            partitions = partitions,
            externalAttachmentPaths = manifest.externalAttachmentPaths,
            ignoredPartitions = ignoredPartitions(names),
        ),
        texts = texts,
        blobNames = blobs,
    )
}

internal fun inspectEntries(entries: Map<String, ByteArray>): InspectResult =
    inspectArchive(entries.keys.toList()) { entries[it] }

private fun summaryOf(
    partition: BackupPartition,
    names: List<String>,
    readEntry: (String) -> ByteArray?,
    manifest: ManifestDocument,
    texts: MutableMap<String, String>,
): PartitionSummary? {
    val shape = if (partition == BackupPartition.Hooks) {
        if (names.none { it.startsWith("$HOOKS_PREFIX/") }) return null
        val count = names.count { it.startsWith("$HOOKS_PREFIX/") && it.endsWith("/hook.json") }
        val state = if (count == 0) PartitionState.Empty else PartitionState.Items
        ListShape(state, count)
    } else if (partition == BackupPartition.Skills) {
        if (names.none { it.startsWith("$SKILLS_PREFIX/") }) return null
        val count = names.count { it.startsWith("$SKILLS_PREFIX/") && it.endsWith("/SKILL.md") }
        val state = if (count == 0) PartitionState.Empty else PartitionState.Items
        ListShape(state, count)
    } else if (partition == BackupPartition.Conversations) {
        if (partition.jsonName !in names && CONVERSATIONS_DB_ENTRY !in names) return null
        val wire = manifest.partitions[partition.id]
        val state = wire?.let { w -> PartitionState.entries.firstOrNull { it.wire == w.state } }
            ?: PartitionState.Document
        ListShape(state, wire?.count ?: 0)
    } else {
        val bytes = readEntry(partition.jsonName) ?: return null
        val text = bytes.toString(Charsets.UTF_8)
        texts[partition.id] = text
        listShape(text, partition)
    }
    return PartitionSummary(
        id = partition.id,
        groupId = partition.group.id,
        state = shape.state,
        count = shape.count,
        apply = partition.apply,
        singletonApply = partition.singletonApply,
    )
}

private fun ignoredPartitions(names: Collection<String>): List<String> {
    val known = BackupPartition.entries.map { it.id }.toSet()
    val ignored = linkedSetOf<String>()
    names.forEach { name ->
        if (name == "manifest.json" || name.startsWith("blobs/")) return@forEach
        if (name == CONVERSATIONS_DB_ENTRY || name == CONVERSATIONS_STATE_ENTRY) return@forEach
        if (!name.startsWith("partitions/")) {
            val top = name.substringBefore("/").ifBlank { name }
            if (top.isNotEmpty()) ignored += top
            return@forEach
        }
        val rest = name.removePrefix("partitions/")
        if (rest == "skills" || rest.startsWith("skills/")) return@forEach
        val id = rest.substringBefore("/").removeSuffix(".json")
        if (id.isNotEmpty() && id !in known) ignored += id
    }
    return ignored.sorted()
}
