package com.niki914.zafiro.backup

import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.zafiro.api.text.FilesBlock
import com.niki914.zafiro.api.util.tryOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest

// WHY: blobs stream straight to their sink (zip entry / temp) instead of accumulating in a map.
internal class BlobCollector(private val writeBlob: suspend (String, ByteArray) -> Unit) {
    val pathToRef = linkedMapOf<String, String>()
    private val seenRefs = mutableSetOf<String>()

    suspend fun remember(path: String, readImage: (String) -> ByteArray?) {
        if (path in pathToRef || !path.startsWith("/")) return
        val bytes = readImage(path)
        if (bytes == null) {
            pathToRef[path] = unpackedRef(path)
            return
        }
        val ref = "blobs/${sha256Hex(bytes)}.jpg"
        pathToRef[path] = ref
        if (seenRefs.add(ref)) writeBlob(ref, bytes)
    }
}

// WHY: ContentBlock.Image always serializes non-default mimeType; skipping non-matching rows avoids decoding >99% of messages.
internal fun mightHaveImage(raw: String): Boolean = raw.contains("\"mimeType\"")

internal fun mightHaveMediaOrAttachments(raw: String): Boolean =
    mightHaveImage(raw) || raw.contains("<zfr-files")

internal fun rewriteEntryMessageJson(
    raw: String,
    pathToRef: Map<String, String>,
): String {
    if (!mightHaveImage(raw)) return raw
    val message = tryOrNull { backupJson.decodeFromString(Message.serializer(), raw) }
        ?: return fallbackMessageJson(raw, pathToRef)
    if (imagePaths(message).isEmpty()) return raw
    val element = applyPathMap(
        backupJson.encodeToJsonElement(Message.serializer(), rewriteMessage(message, pathToRef)),
        pathToRef,
    )
    return element.toString()
}

private fun fallbackMessageJson(raw: String, pathToRef: Map<String, String>): String {
    val element = tryOrNull { backupJson.parseToJsonElement(raw) } ?: return JsonPrimitive(raw).toString()
    return applyPathMap(element, pathToRef).toString()
}

internal fun externalAttachmentCount(message: Message): Int {
    if (message !is Message.User) return 0
    return message.content.filterIsInstance<ContentBlock.Text>().sumOf { block ->
        FilesBlock.strip(block.text).files.size
    }
}

internal fun imagePaths(message: Message): List<String> {
    return when (message) {
        is Message.User -> message.content.mapNotNull { imagePath(it) }
        is Message.Assistant -> message.message.content.mapNotNull { imagePath(it) }
        is Message.ToolResult -> {
            val outcome = message.outcome
            if (outcome is ToolCallOutcome.Success) {
                outcome.images.map { it.path }
            } else {
                emptyList()
            }
        }
    }
}

private fun imagePath(block: ContentBlock): String? {
    return (block as? ContentBlock.Image)?.path
}

private fun unpackedRef(path: String): String {
    val name = path.substringAfterLast('/').takeIf { safeFileName(it) } ?: "unknown"
    return "blobs/unpacked/$name"
}

private fun safeFileName(name: String): Boolean {
    if (name.isEmpty() || name.length > 80) return false
    return name.all { char -> char.isLetterOrDigit() || char == '.' || char == '_' || char == '-' }
}

private fun rewritePath(path: String, pathToRef: Map<String, String>): String {
    pathToRef[path]?.let { return it }
    return if (path.startsWith("/")) unpackedRef(path) else path
}

private fun rewriteMessage(message: Message, pathToRef: Map<String, String>): Message {
    return when (message) {
        is Message.User -> message.copy(content = message.content.map { rewriteBlock(it, pathToRef) })
        is Message.Assistant -> message.copy(
            message = message.message.copy(
                content = message.message.content.map { rewriteBlock(it, pathToRef) },
            ),
        )
        is Message.ToolResult -> {
            val outcome = message.outcome
            if (outcome is ToolCallOutcome.Success) {
                message.copy(
                    outcome = outcome.copy(
                        images = outcome.images.map { image ->
                            image.copy(path = rewritePath(image.path, pathToRef))
                        },
                    ),
                )
            } else {
                message
            }
        }
    }
}

private fun rewriteBlock(block: ContentBlock, pathToRef: Map<String, String>): ContentBlock {
    val image = block as? ContentBlock.Image ?: return block
    return image.copy(path = rewritePath(image.path, pathToRef))
}

private fun applyPathMap(element: JsonElement, pathToRef: Map<String, String>): JsonElement {
    if (pathToRef.isEmpty()) return element
    var text = element.toString()
    pathToRef.entries.sortedByDescending { it.key.length }.forEach { (from, to) ->
        text = text.replace(from, to)
    }
    return tryOrNull { backupJson.parseToJsonElement(text) } ?: element
}

internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    return digest.joinToString("") { byte -> "%02x".format(byte) }
}
