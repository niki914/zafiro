package com.niki914.okia.protocol

import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.SseLine
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64

interface ChatProtocol {

    val id: String

    // WHY: null means the protocol has no default endpoint and the caller must supply one; explicit config.endpoint overrides non-null defaults.
    val defaultEndpoint: String?

    fun withCodec(codec: Json): ChatProtocol

    fun useApiKey(apiKey: String): Map<String, String>

    // WHY: history already includes the current user input; buildRequest suspends to load images on an IO dispatcher.
    suspend fun buildRequest(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): HttpRequest

    fun parseStream(rawSseLines: Flow<SseLine>): Flow<ProtocolEvent>

    fun encodeToolResult(call: ContentBlock.ToolCall, outcome: ToolCallOutcome): Message

    val compat: Compat
}

// WHY: loads each tool-result image independently, returning data URLs for successes and omission notes for failures.
internal suspend fun loadToolImages(
    snapshot: RequestSnapshot,
    images: List<ContentBlock.Image>
): Pair<List<Pair<String, String>>, String> {
    if (images.isEmpty() || !snapshot.supportsImages) return emptyList<Pair<String, String>>() to ""
    val loader = snapshot.imageLoader ?: return emptyList<Pair<String, String>>() to ""
    val loaded = mutableListOf<Pair<String, String>>()
    val notes = mutableListOf<String>()
    for (image in images) {
        val bytes = loader.load(image.path)
        if (bytes != null) {
            loaded += "data:${image.mimeType};base64,${Base64.encode(bytes)}" to image.mimeType
        } else {
            notes += "[image omitted: file not found]"
        }
    }
    return loaded to notes.joinToString("\n")
}

internal inline fun String.withImageNotes(
    images: List<ContentBlock.Image>,
    crossinline note: (ContentBlock.Image) -> String
): String {
    val notes = images.joinToString("\n") { note(it) }
    return if (isBlank()) notes else "$this\n$notes"
}

// WHY: HTTP headers are case-insensitive; later layers (e.g. user overrides) replace earlier keys regardless of casing.
internal fun mergeHeadersCaseInsensitive(vararg layers: Map<String, String>): Map<String, String> {
    val byLowerKey = linkedMapOf<String, Pair<String, String>>()
    for (layer in layers) {
        for ((name, value) in layer) {
            byLowerKey[name.lowercase()] = name to value
        }
    }
    return byLowerKey.values.toMap()
}
