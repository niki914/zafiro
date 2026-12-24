package com.niki914.okia.protocol

import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ThinkingLevel
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.message.Usage
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolSchemaSanitizer
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.SseEventParser
import com.niki914.okia.transport.SseLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

class AnthropicMessagesProtocol(
    private val codec: Json = Json,
    override val compat: Compat = AnthropicMessagesCompat()
) : ChatProtocol {

    override val id: String get() = compat.id
    override val defaultEndpoint: String? get() = compat.defaultEndpoint

    override fun withCodec(codec: Json): ChatProtocol = AnthropicMessagesProtocol(codec, compat)

    override fun useApiKey(apiKey: String): Map<String, String> =
        if (apiKey.isEmpty()) emptyMap() else mapOf("x-api-key" to apiKey)

    override suspend fun buildRequest(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): HttpRequest =
        HttpRequest(
            url = snapshot.endpoint,
            method = "POST",
            headers = mergeHeadersCaseInsensitive(ANTHROPIC_HEADERS, useApiKey(snapshot.apiKey), snapshot.headers),
            body = codec.encodeToString(
                JsonObject.serializer(),
                buildRequestBody(snapshot, history)
            ),
            timeouts = snapshot.timeouts,
            sensitiveHeaderNames = compat.sensitiveHeaderNames
        )

    override fun parseStream(rawSseLines: Flow<SseLine>): Flow<ProtocolEvent> = flow {
        val state = StreamState()
        var failed = false
        SseEventParser().parse(rawSseLines).collect { event ->
            if (failed) return@collect
            try {
                when (event.event) {
                    "message_start" -> handleMessageStart(event.data, state)
                    "content_block_start" -> handleBlockStart(event.data, state, ::emit)
                    "content_block_delta" -> handleBlockDelta(event.data, state, ::emit)
                    "content_block_stop" -> handleBlockStop(event.data, state, ::emit)
                    "message_delta" -> handleMessageDelta(event.data, state)
                    "message_stop" -> finishStream(state, ::emit)
                    "ping" -> Unit
                    "error" -> {
                        val error = parseError(event.data)
                        emit(ProtocolEvent.Error(error.cause, error.retryable))
                        failed = true
                    }

                    else -> Unit
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SerializationException) {
                val preview = event.data.take(160).replace("\n", " ").trim()
                emit(ProtocolEvent.Error(SerializationException("malformed chunk ($preview): ${e.message}", e)))
                failed = true
            } catch (e: IllegalStateException) {
                // WHY: loop's stream-termination sentinel is not IllegalStateException and propagates unhandled.
                emit(ProtocolEvent.Error(e))
                failed = true
            }
        }
        if (!failed && !state.finished) {
            emit(ProtocolEvent.Error(IllegalStateException("stream ended without message_stop (server disconnected prematurely)")))
        }
    }

    override fun encodeToolResult(call: ContentBlock.ToolCall, outcome: ToolCallOutcome): Message =
        Message.ToolResult(call.id, call.name, outcome)

    private class MergedMessage(val role: String, val blocks: MutableList<JsonObject>)

    private suspend fun buildRequestBody(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): JsonObject =
        buildJsonObject {
            put("model", snapshot.model)
            put("max_tokens", snapshot.maxTokens)
            put("stream", true)
            // WHY: OFF disables thinking; non-OFF sends adaptive thinking with output_config.effort verbatim.
            snapshot.thinkingLevel?.let { level ->
                when (level) {
                    ThinkingLevel.OFF -> put("thinking", buildJsonObject {
                        put("type", "disabled")
                    })

                    else -> {
                        put("thinking", buildJsonObject {
                            put("type", "adaptive")
                            put("display", "summarized")
                        })
                        put("output_config", buildJsonObject {
                            put("effort", level.wireValue)
                        })
                    }
                }
            }
            snapshot.systemPrompt?.let { prompt ->
                // WHY: system uses a block array so cache_control can be attached.
                put("system", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", prompt)
                        put(CACHE_CONTROL, EPHEMERAL_CACHE)
                    })
                })
            }
            if (snapshot.tools.isNotEmpty()) {
                // WHY: place a cache breakpoint on the last tool so tool definitions cache independently of conversation growth.
                put("tools", buildJsonArray {
                    snapshot.tools.forEachIndexed { index, tool ->
                        val json = convertTool(tool)
                        val marked = if (index == snapshot.tools.lastIndex) {
                            withCacheControl(json)
                        } else json
                        add(marked)
                    }
                })
            }
            put("messages", buildJsonArray {
                val merged = mergeMessages(snapshot, history)
                merged.forEachIndexed { index, message ->
                    // WHY: place a cache breakpoint on the last message so the next turn reuses the cached prefix.
                    val blocks = if (index == merged.lastIndex && message.blocks.isNotEmpty()) {
                        val last = message.blocks.last()
                        message.blocks.dropLast(1) + withCacheControl(last)
                    } else message.blocks
                    add(buildJsonObject {
                        put("role", message.role)
                        put("content", buildJsonArray { blocks.forEach { add(it) } })
                    })
                }
            })
        }

    // WHY: tool definitions omit type and content blocks use text/tool_result/image; all four support cache_control.
    private fun withCacheControl(block: JsonObject): JsonObject {
        val type = (block["type"] as? JsonPrimitive)?.contentOrNull
        val cacheable = type == null || type == "text" || type == "tool_result" || type == "image"
        if (!cacheable) return block
        return JsonObject(block + (CACHE_CONTROL to EPHEMERAL_CACHE))
    }

    // WHY: Anthropic requires strict user/assistant alternation, so consecutive same-role messages (including tool_result as user) are merged.
    private suspend fun mergeMessages(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): List<MergedMessage> {
        val merged = mutableListOf<MergedMessage>()
        for (message in history) {
            val (role, blocks) = when (message) {
                is Message.User -> "user" to userBlocks(snapshot, message.content)
                is Message.Assistant -> "assistant" to assistantBlocks(message.message)
                is Message.ToolResult -> "user" to listOf(toolResultBlock(snapshot, message))
            }
            val last = merged.lastOrNull()
            if (last != null && last.role == role) {
                last.blocks += blocks
            } else {
                merged += MergedMessage(role, blocks.toMutableList())
            }
        }
        return merged
    }

    private suspend fun userBlocks(
        snapshot: RequestSnapshot,
        blocks: List<ContentBlock>
    ): List<JsonObject> {
        val textBlocks = blocks.filterIsInstance<ContentBlock.Text>()
        val images = blocks.filterIsInstance<ContentBlock.Image>()
        if (images.isEmpty()) {
            return textBlocks.map { t ->
                buildJsonObject {
                    put("type", "text")
                    put("text", t.text)
                }
            }
        }
        if (!snapshot.supportsImages || snapshot.imageLoader == null) {
            return textBlocks.map { t ->
                buildJsonObject {
                    put("type", "text")
                    put("text", t.text)
                }
            } + images.map { img ->
                buildJsonObject {
                    put("type", "text")
                    put(
                        "text",
                        "[image omitted: ${if (snapshot.supportsImages) "file not found" else "model does not support images"}]"
                    )
                }
            }
        }
        val loader = snapshot.imageLoader
        val result = mutableListOf<JsonObject>()
        for (t in textBlocks) {
            result += buildJsonObject {
                put("type", "text")
                put("text", t.text)
            }
        }
        for (image in images) {
            val bytes = loader.load(image.path)
            if (bytes != null) {
                result += buildJsonObject {
                    put("type", "image")
                    put("source", buildJsonObject {
                        put("type", "base64")
                        put("media_type", image.mimeType)
                        put("data", Base64.encode(bytes))
                    })
                }
            } else {
                result += buildJsonObject {
                    put("type", "text")
                    put("text", "[image omitted: file not found]")
                }
            }
        }
        return result
    }

    private fun assistantBlocks(message: AssistantMessage): List<JsonObject> =
        message.content.flatMap { block ->
            when (block) {
                is ContentBlock.Text -> listOf(buildJsonObject {
                    put("type", "text")
                    put("text", block.text)
                })

                is ContentBlock.Thinking -> buildList {
                    val redacted = extractRedactedThinking(block.opaquePayload)
                    redacted?.before?.forEach { data ->
                        add(buildJsonObject {
                            put("type", "redacted_thinking")
                            put("data", data)
                        })
                    }
                    // WHY: Anthropic requires a signature to replay thinking blocks; unsigned non-empty thinking falls back to text, while pure redacted blocks emit no empty text fallback.
                    if (block.signature != null) {
                        add(buildJsonObject {
                            put("type", "thinking")
                            put("thinking", block.text)
                            put("signature", block.signature)
                        })
                    } else if (block.text.isNotEmpty()) {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", block.text)
                        })
                    }
                    redacted?.after?.forEach { data ->
                        add(buildJsonObject {
                            put("type", "redacted_thinking")
                            put("data", data)
                        })
                    }
                }

                is ContentBlock.ToolCall -> listOf(buildJsonObject {
                    put("type", "tool_use")
                    put("id", block.id)
                    put("name", block.name)
                    put("input", parseArguments(block.argumentsJson))
                })

                is ContentBlock.Image -> emptyList()
            }
        }

    private suspend fun toolResultBlock(
        snapshot: RequestSnapshot,
        result: Message.ToolResult
    ): JsonObject {
        val images = (result.outcome as? ToolCallOutcome.Success)?.images.orEmpty()
        val (loaded, notes) = loadToolImages(snapshot, images)
        val text = buildString {
            append(result.outcome.providerContent())
            if (notes.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(notes)
            }
        }
        if (loaded.isNotEmpty()) {
            return buildJsonObject {
                put("type", "tool_result")
                put("tool_use_id", result.callId)
                put("content", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "text")
                        put("text", text)
                    })
                    loaded.forEach { (dataUrl, mimeType) ->
                        add(buildJsonObject {
                            put("type", "image")
                            put("source", buildJsonObject {
                                put("type", "base64")
                                put("media_type", mimeType)
                                put("data", dataUrl.substringAfter("base64,"))
                            })
                        })
                    }
                })
                if (result.outcome.isProviderError()) put("is_error", true)
            }
        }
        return buildJsonObject {
            put("type", "tool_result")
            put("tool_use_id", result.callId)
            put("content", text)
            if (result.outcome.isProviderError()) put("is_error", true)
        }
    }

    private fun parseArguments(argumentsJson: String): JsonObject = try {
        codec.parseToJsonElement(argumentsJson) as? JsonObject ?: buildJsonObject { }
    } catch (e: SerializationException) {
        // WHY: malformed tool arguments fall back to an empty JSON object accepted by the provider.
        buildJsonObject { }
    }

    private fun convertTool(tool: ToolDescriptor): JsonObject =
        buildJsonObject {
            put("name", tool.wireName)
            put("description", tool.description)
            tool.inputSchemaJson?.let {
                put("input_schema", ToolSchemaSanitizer.sanitize(codec.parseToJsonElement(it)))
            }
        }

    private fun handleMessageStart(
        data: String,
        state: StreamState
    ) {
        val message = (codec.parseToJsonElement(data) as? JsonObject)?.get("message") as? JsonObject
        (message?.get("model") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
            if (state.responseModel == null) state.responseModel = it
        }
        (message?.get("usage") as? JsonObject)?.let { usage ->
            val input = (usage["input_tokens"] as? JsonPrimitive)?.longOrNull ?: 0
            val cacheRead = (usage["cache_read_input_tokens"] as? JsonPrimitive)?.longOrNull ?: 0
            val cacheWrite =
                (usage["cache_creation_input_tokens"] as? JsonPrimitive)?.longOrNull ?: 0
            // WHY: Anthropic input_tokens already excludes cached tokens, unlike OpenAI; do not subtract cacheRead/cacheWrite.
            state.usage = Usage(
                inputTokens = input,
                outputTokens = 0,
                cacheReadTokens = cacheRead,
                cacheWriteTokens = cacheWrite,
                reasoningTokens = 0
            )
        }
    }

    private suspend fun handleBlockStart(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject
        val index = (obj?.get("index") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val block = obj?.get("content_block") as? JsonObject
            ?: throw SerializationException("content_block_start without content_block")
        when ((block["type"] as? JsonPrimitive)?.contentOrNull) {
            "text" -> {
                emitRedactedThinking(state, emit)
                state.blocks[index] = TextBlock()
            }

            "thinking" -> {
                state.seenThinkingBlock = true
                val thinkingBlock = ThinkingBlock()
                val initialText = (block["thinking"] as? JsonPrimitive)?.contentOrNull
                if (!initialText.isNullOrEmpty()) {
                    thinkingBlock.text.append(initialText)
                    emit(ProtocolEvent.ThinkingDelta(initialText))
                }
                val initialSignature = (block["signature"] as? JsonPrimitive)?.contentOrNull
                if (!initialSignature.isNullOrEmpty()) {
                    thinkingBlock.signature.append(initialSignature)
                }
                state.blocks[index] = thinkingBlock
            }

            "redacted_thinking" -> {
                // WHY: redacted_thinking carries opaque encrypted data that must persist and replay verbatim in its original position relative to thinking.
                val data = (block["data"] as? JsonPrimitive)?.contentOrNull
                if (!data.isNullOrEmpty()) {
                    if (state.seenThinkingBlock) state.redactedAfterThinking += data
                    else state.redactedBeforeThinking += data
                }
                state.blocks[index] = RedactedThinkingBlock
            }

            "tool_use" -> {
                emitRedactedThinking(state, emit)
                val id = (block["id"] as? JsonPrimitive)?.contentOrNull ?: ""
                val name = (block["name"] as? JsonPrimitive)?.contentOrNull ?: ""
                state.blocks[index] = ToolBlock(id, name)
                emit(ProtocolEvent.ToolCallStarted(id, name))
            }

            else -> Unit
        }

    }

    private suspend fun handleBlockDelta(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject
        val index = (obj?.get("index") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        val delta = obj?.get("delta") as? JsonObject
            ?: throw SerializationException("content_block_delta without delta")
        val block = state.blocks[index]
        when ((delta["type"] as? JsonPrimitive)?.contentOrNull) {
            "text_delta" -> {
                val text = (delta["text"] as? JsonPrimitive)?.contentOrNull
                if (!text.isNullOrEmpty()) {
                    (block as? TextBlock)?.text?.append(text)
                    emit(ProtocolEvent.TextDelta(text))
                }
            }

            "thinking_delta" -> {
                val text = (delta["thinking"] as? JsonPrimitive)?.contentOrNull
                if (!text.isNullOrEmpty()) {
                    (block as? ThinkingBlock)?.text?.append(text)
                    emit(ProtocolEvent.ThinkingDelta(text))
                }
            }

            "signature_delta" -> {
                val signature = (delta["signature"] as? JsonPrimitive)?.contentOrNull
                if (!signature.isNullOrEmpty()) {
                    (block as? ThinkingBlock)?.signature?.append(signature)
                }
            }

            "input_json_delta" -> {
                val partial = (delta["partial_json"] as? JsonPrimitive)?.contentOrNull
                if (!partial.isNullOrEmpty()) {
                    val tool = block as? ToolBlock ?: throw SerializationException(
                        "input_json_delta outside tool_use block"
                    )
                    tool.arguments.append(partial)
                    emit(ProtocolEvent.ToolCallDelta(tool.id, tool.name, partial))
                }
            }

            else -> Unit
        }
    }

    private suspend fun handleBlockStop(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject
        val index = (obj?.get("index") as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
        when (val block = state.blocks.remove(index)) {
            is ThinkingBlock -> {
                if (block.signature.isNotEmpty()) {
                    emit(ProtocolEvent.ThinkingSignature(block.signature.toString()))
                }
            }

            is ToolBlock -> emit(ProtocolEvent.ToolCallReady(block.id, block.name, block.arguments.toString()))
            else -> Unit
        }
    }

    private fun handleMessageDelta(
        data: String,
        state: StreamState
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject
        val delta = obj?.get("delta") as? JsonObject
        val stopReason = (delta?.get("stop_reason") as? JsonPrimitive)?.contentOrNull
        stopReason?.let { state.stopReasonRaw = it }
        // WHY: message_delta omits cache counts when unchanged, so preserve cacheRead/cacheWrite from message_start unless explicitly provided.
        (obj?.get("usage") as? JsonObject)?.let { usage ->
            val input = state.usage?.inputTokens ?: 0
            val cacheRead = (usage["cache_read_input_tokens"] as? JsonPrimitive)?.longOrNull
                ?: state.usage?.cacheReadTokens ?: 0
            val cacheWrite = (usage["cache_creation_input_tokens"] as? JsonPrimitive)?.longOrNull
                ?: state.usage?.cacheWriteTokens ?: 0
            val output = (usage["output_tokens"] as? JsonPrimitive)?.longOrNull ?: 0
            state.usage = Usage(
                inputTokens = input,
                outputTokens = output,
                cacheReadTokens = cacheRead,
                cacheWriteTokens = cacheWrite,
                reasoningTokens = 0
            )
        }
    }

    private suspend fun finishStream(state: StreamState, emit: suspend (ProtocolEvent) -> Unit) {
        val stopReason = state.stopReasonRaw
        val stop = when (stopReason) {
            null -> null
            "end_turn", "stop_sequence" -> StopReason.Stop
            "max_tokens" -> StopReason.Length
            "tool_use" -> StopReason.ToolUse
            "refusal" -> StopReason.Error
            else -> StopReason.Error
        }
        if (stop == null) {
            throw SerializationException("stream ended without stop_reason")
        }
        if (stop == StopReason.Error) {
            throw IllegalStateException("provider stop_reason: $stopReason")
        }
        state.finished = true
        emitRedactedThinking(state, emit)
        emit(ProtocolEvent.Completed(state.usage, state.responseModel, stop))
    }

    private fun extractRedactedThinking(payload: String?): RedactedThinkingGroup? {
        if (payload == null || !payload.startsWith(REDACTED_THINKING_PREFIX)) return null
        return try {
            val obj = codec.parseToJsonElement(payload.removePrefix(REDACTED_THINKING_PREFIX)) as? JsonObject
                ?: return null
            fun readList(key: String): List<String> =
                (obj[key] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { data -> data.isNotEmpty() } }
                    .orEmpty()
            val before = readList("before")
            val after = readList("after")
            if (before.isEmpty() && after.isEmpty()) null else RedactedThinkingGroup(before, after)
        } catch (_: SerializationException) {
            null
        }
    }

    private suspend fun emitRedactedThinking(
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        state.seenThinkingBlock = false
        if (state.redactedBeforeThinking.isEmpty() && state.redactedAfterThinking.isEmpty()) return
        val payload = REDACTED_THINKING_PREFIX + codec.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                if (state.redactedBeforeThinking.isNotEmpty()) {
                    put("before", buildJsonArray { state.redactedBeforeThinking.forEach { add(JsonPrimitive(it)) } })
                }
                if (state.redactedAfterThinking.isNotEmpty()) {
                    put("after", buildJsonArray { state.redactedAfterThinking.forEach { add(JsonPrimitive(it)) } })
                }
            }
        )
        state.redactedBeforeThinking.clear()
        state.redactedAfterThinking.clear()
        emit(ProtocolEvent.ThinkingOpaquePayload(payload))
    }

    private fun parseError(data: String): StreamError {
        val obj = codec.parseToJsonElement(data) as? JsonObject
        // WHY: error.type inside the nested error object determines whether the SSE error is retryable.
        val errorObj = obj?.get("error") as? JsonObject
        val errorType = (errorObj?.get("type") as? JsonPrimitive)?.contentOrNull
        val message = (errorObj?.get("message") as? JsonPrimitive)?.contentOrNull
            ?: (obj?.get("message") as? JsonPrimitive)?.contentOrNull
            ?: data
        return StreamError(
            cause = IllegalStateException("anthropic stream error: $message"),
            retryable = errorType in RETRYABLE_ERROR_TYPES
        )
    }

    private data class StreamError(val cause: Throwable, val retryable: Boolean)

    private data class RedactedThinkingGroup(
        val before: List<String>,
        val after: List<String>
    )

    private class StreamState {
        val blocks = mutableMapOf<Int, Block>()
        val redactedBeforeThinking = mutableListOf<String>()
        val redactedAfterThinking = mutableListOf<String>()
        var seenThinkingBlock = false
        var stopReasonRaw: String? = null
        var usage: Usage? = null
        var responseModel: String? = null
        var finished = false
    }

    private sealed interface Block
    private class TextBlock(val text: StringBuilder = StringBuilder()) : Block
    private class ThinkingBlock(
        val text: StringBuilder = StringBuilder(),
        val signature: StringBuilder = StringBuilder()
    ) : Block

    private data object RedactedThinkingBlock : Block

    private class ToolBlock(
        val id: String,
        val name: String,
        val arguments: StringBuilder = StringBuilder()
    ) : Block

    private companion object {
        val ANTHROPIC_HEADERS = mapOf("anthropic-version" to "2023-06-01")
        const val REDACTED_THINKING_PREFIX = "anthropic:redacted_thinking:v1:"

        // WHY: overloaded_error (529) and rate_limit_error (429) are transient; other Anthropic error types are non-retryable.
        val RETRYABLE_ERROR_TYPES = setOf("overloaded_error", "rate_limit_error")

        // WHY: Anthropic allows up to 4 cache_control breakpoints per request; this adapter uses 3 (system, last tool, last message).
        const val CACHE_CONTROL = "cache_control"
        val EPHEMERAL_CACHE = buildJsonObject { put("type", "ephemeral") }
    }
}

private fun ToolCallOutcome.providerContent(): String = when (this) {
    is ToolCallOutcome.Success -> content
    is ToolCallOutcome.Failure -> content ?: ""
    is ToolCallOutcome.Intercepted -> content ?: ""
    is ToolCallOutcome.Interrupted -> content ?: ""
    is ToolCallOutcome.Unknown -> content ?: ""
}

private fun ToolCallOutcome.isProviderError(): Boolean = when (this) {
    is ToolCallOutcome.Success -> false
    is ToolCallOutcome.Failure -> true
    is ToolCallOutcome.Intercepted -> isError
    is ToolCallOutcome.Interrupted -> true
    is ToolCallOutcome.Unknown -> true
}