package com.niki914.okia.protocol

import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.message.Usage
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolSchemaSanitizer
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.SseEventParser
import com.niki914.okia.transport.SseLine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

class OpenAIChatCompletionProtocol(
    private val codec: Json = Json,
    override val compat: Compat = DeepSeekCompat()
) : ChatProtocol {

    override val id: String get() = compat.id
    override val defaultEndpoint: String? get() = compat.defaultEndpoint

    override fun withCodec(codec: Json): ChatProtocol = OpenAIChatCompletionProtocol(codec, compat)

    override fun useApiKey(apiKey: String): Map<String, String> =
        if (apiKey.isEmpty()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")

    override suspend fun buildRequest(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): HttpRequest =
        HttpRequest(
            url = snapshot.endpoint,
            method = "POST",
            headers = mergeHeadersCaseInsensitive(useApiKey(snapshot.apiKey), snapshot.headers),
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
            if (event.data == DONE_MARKER) return@collect

            if (event.event == "error") {
                emit(ProtocolEvent.Error(IllegalStateException("openai stream error: ${event.data}")))
                failed = true
                return@collect
            }

            val chunk = try {
                codec.parseToJsonElement(event.data) as? JsonObject
            } catch (e: SerializationException) {
                val preview = event.data.take(160).replace("\n", " ").trim()
                emit(ProtocolEvent.Error(SerializationException("malformed chunk ($preview): ${e.message}", e)))
                failed = true
                return@collect
            }
            if (chunk == null) {
                val preview = event.data.take(160).replace("\n", " ").trim()
                emit(ProtocolEvent.Error(SerializationException("chunk is not a json object ($preview)")))
                failed = true
                return@collect
            }

            val errorElement = chunk["error"]
            if (errorElement != null) {
                val errorMsg = when (errorElement) {
                    is JsonObject -> {
                        val msg = (errorElement["message"] as? JsonPrimitive)?.contentOrNull
                        val type = (errorElement["type"] as? JsonPrimitive)?.contentOrNull
                        val code = (errorElement["code"] as? JsonPrimitive)?.contentOrNull
                        buildString {
                            if (!msg.isNullOrBlank()) append(msg) else append(errorElement.toString())
                            if (!type.isNullOrBlank()) append(" (type: $type)")
                            if (!code.isNullOrBlank()) append(" (code: $code)")
                        }
                    }
                    is JsonPrimitive -> errorElement.content
                    else -> errorElement.toString()
                }
                emit(ProtocolEvent.Error(IllegalStateException("openai stream error: $errorMsg")))
                failed = true
                return@collect
            }

            (chunk["usage"] as? JsonObject)?.let { state.usage = parseUsage(it) }
            (chunk["model"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                if (state.responseModel == null) state.responseModel = it
            }

            val choice =
                (chunk["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return@collect
            (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?.let {
                    state.finishReason = it
                }
            val delta = choice["delta"] as? JsonObject ?: return@collect
            (delta["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                emit(ProtocolEvent.TextDelta(it))
            }
            (delta["reasoning_content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?.let {
                    emit(ProtocolEvent.ThinkingDelta(it))
                }
            (delta["reasoning"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
                ?.let {
                    emit(ProtocolEvent.ThinkingDelta(it))
                }
            // WHY: OpenAI delta.reasoning.encrypted_content is opaque and ignored; only plaintext content is emitted.
            (delta["reasoning"] as? JsonObject)?.let { reasoning ->
                (reasoning["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }
                    ?.let {
                        emit(ProtocolEvent.ThinkingDelta(it))
                    }
            }
            (delta["tool_calls"] as? JsonArray)?.forEach { tc ->
                (tc as? JsonObject)?.let { handleToolCallDelta(it, state, ::emit) }
            }
        }
        if (!failed) finishStream(state, ::emit)
    }

    override fun encodeToolResult(call: ContentBlock.ToolCall, outcome: ToolCallOutcome): Message =
        Message.ToolResult(call.id, call.name, outcome)

    private suspend fun buildRequestBody(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): JsonObject =
        buildJsonObject {
            put("model", snapshot.model)
            put("messages", buildJsonArray {
                snapshot.systemPrompt?.let {
                    add(buildJsonObject {
                        put("role", "system")
                        put("content", it)
                    })
                }
                history.forEach { message ->
                    convertMessages(
                        snapshot,
                        message
                    ).forEach { add(it) }
                }
            })
            put("stream", true)
            put("stream_options", buildJsonObject { put("include_usage", true) })
            put(
                when (compat.maxTokensField) {
                    MaxTokensField.MaxTokens -> "max_tokens"
                    MaxTokensField.MaxCompletionTokens -> "max_completion_tokens"
                },
                snapshot.maxTokens
            )
            put("temperature", snapshot.temperature)
            // WHY: null omits reasoning_effort to preserve provider defaults; OFF sends wireValue ("none").
            snapshot.thinkingLevel?.let {
                put("reasoning_effort", it.wireValue)
            }
            if (snapshot.tools.isNotEmpty()) {
                put("tools", buildJsonArray { snapshot.tools.forEach { add(convertTool(it)) } })
            }
        }

    private suspend fun convertMessages(
        snapshot: RequestSnapshot,
        message: Message
    ): List<JsonObject> = when (message) {
        is Message.User -> listOf(buildJsonObject {
            put("role", "user")
            val content = userContent(snapshot, message.content)
            if (content is JsonPrimitive) {
                put("content", content.content)
            } else {
                put("content", content)
            }
        })

        is Message.Assistant -> listOfNotNull(convertAssistant(message.message))
        is Message.ToolResult -> toolResultMessages(snapshot, message)
    }

    // WHY: OpenAI tool role only accepts string content, so tool-result images are split into a trailing user message.
    private suspend fun toolResultMessages(
        snapshot: RequestSnapshot,
        message: Message.ToolResult
    ): List<JsonObject> {
        val images = (message.outcome as? ToolCallOutcome.Success)?.images.orEmpty()
        val (loaded, notes) = loadToolImages(snapshot, images)
        val text = buildString {
            append(message.outcome.providerContent())
            if (notes.isNotEmpty()) {
                if (isNotEmpty()) append("\n")
                append(notes)
            }
        }
        val toolMessage = buildJsonObject {
            put("role", "tool")
            put("tool_call_id", message.callId)
            put("content", text)
        }
        if (loaded.isEmpty()) return listOf(toolMessage)
        return listOf(toolMessage, buildJsonObject {
            put("role", "user")
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", "Attached image(s) from tool result:")
                })
                loaded.forEach { (dataUrl, _) ->
                    add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject { put("url", dataUrl) })
                    })
                }
            })
        })
    }

    private suspend fun userContent(
        snapshot: RequestSnapshot,
        blocks: List<ContentBlock>
    ): kotlinx.serialization.json.JsonElement {
        val text = blocks.filterIsInstance<ContentBlock.Text>().joinToString("\n") { it.text }
        val images = blocks.filterIsInstance<ContentBlock.Image>()
        if (images.isEmpty()) {
            return JsonPrimitive(text)
        }
        if (!snapshot.supportsImages || snapshot.imageLoader == null) {
            return JsonPrimitive(
                text.withImageNotes(images) {
                    if (snapshot.supportsImages) "[image omitted: file not found]"
                    else "[image omitted: model does not support images]"
                }
            )
        }
        val loader = snapshot.imageLoader
        val parts = mutableListOf<JsonElement>()
        if (text.isNotBlank()) {
            parts += buildJsonObject {
                put("type", "text")
                put("text", text)
            }
        }
        for (image in images) {
            val bytes = loader.load(image.path)
            if (bytes != null) {
                parts += buildJsonObject {
                    put("type", "image_url")
                    put("image_url", buildJsonObject {
                        put("url", "data:${image.mimeType};base64,${Base64.encode(bytes)}")
                    })
                }
            } else {
                parts += buildJsonObject {
                    put("type", "text")
                    put("text", "[image omitted: file not found]")
                }
            }
        }
        if (parts.size == 1 && (parts[0] as? JsonObject)?.get("type")
                ?.let { it as? JsonPrimitive }?.content == "text"
        ) {
            return JsonPrimitive((parts[0] as JsonObject)["text"]?.jsonPrimitive?.content.orEmpty())
        }
        return buildJsonArray {
            parts.forEach { add(it) }
        }
    }

    private fun convertAssistant(message: AssistantMessage): JsonObject? {
        val textBlocks = message.content.filterIsInstance<ContentBlock.Text>()
        val thinkingBlocks = message.content.filterIsInstance<ContentBlock.Thinking>()
        val toolCalls = message.content.filterIsInstance<ContentBlock.ToolCall>()
        val thinkingText = thinkingBlocks.joinToString("\n") { it.text }

        // WHY: providers reject empty assistant messages with neither text nor tool calls.
        if (textBlocks.isEmpty() && toolCalls.isEmpty()) return null

        return buildJsonObject {
            put("role", "assistant")
            // WHY: DeepSeek replays reasoning_content (empty string if absent); OpenAI merges thinking into content when requiresThinkingAsText is set.
            val text = textBlocks.joinToString("") { it.text }
            val content = if (!compat.requiresReasoningContentOnAssistantMessages &&
                thinkingText.isNotEmpty() && compat.requiresThinkingAsText
            ) {
                if (text.isEmpty()) thinkingText else "$thinkingText\n$text"
            } else {
                text
            }
            if (content.isEmpty()) put("content", JsonNull) else put("content", content)
            if (compat.requiresReasoningContentOnAssistantMessages) {
                if (thinkingText.isEmpty()) put(
                    "reasoning_content",
                    ""
                ) else put("reasoning_content", thinkingText)
            }
            if (toolCalls.isNotEmpty()) {
                put("tool_calls", buildJsonArray {
                    toolCalls.forEach { call ->
                        add(buildJsonObject {
                            put("id", call.id)
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", call.name)
                                put("arguments", call.argumentsJson)
                            })
                            // WHY: Google Gemini requires thought_signature replayed on tool_calls (400 if missing); non-Google providers reject unknown fields.
                            val signature = call.signature
                            if (compat.replaysToolCallSignature && signature != null) {
                                put("extra_content", buildJsonObject {
                                    put("google", buildJsonObject {
                                        put("thought_signature", signature)
                                    })
                                })
                            }
                        })
                    }
                })
            }
        }
    }

    private fun convertTool(tool: ToolDescriptor): JsonObject =
        buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", tool.wireName)
                put("description", tool.description)
                tool.inputSchemaJson?.let {
                    put("parameters", ToolSchemaSanitizer.sanitize(codec.parseToJsonElement(it)))
                }
            })
        }

    private fun parseUsage(usage: JsonObject): Usage {
        val promptTokens = (usage["prompt_tokens"] as? JsonPrimitive)?.longOrNull ?: 0
        val completionTokens = (usage["completion_tokens"] as? JsonPrimitive)?.longOrNull ?: 0
        val promptDetails = usage["prompt_tokens_details"] as? JsonObject
        val cacheRead =
            promptDetails?.let { (it["cached_tokens"] as? JsonPrimitive)?.longOrNull } ?: 0
        val cacheWrite =
            promptDetails?.let { (it["cache_write_tokens"] as? JsonPrimitive)?.longOrNull } ?: 0
        val completionDetails = usage["completion_tokens_details"] as? JsonObject
        val reasoningTokens =
            completionDetails?.let { (it["reasoning_tokens"] as? JsonPrimitive)?.longOrNull } ?: 0
        // WHY: inputTokens excludes cached tokens (cacheRead + cacheWrite) per pi Usage semantics.
        val input = (promptTokens - cacheRead - cacheWrite).coerceAtLeast(0)
        return Usage(
            inputTokens = input,
            outputTokens = completionTokens,
            cacheReadTokens = cacheRead,
            cacheWriteTokens = cacheWrite,
            reasoningTokens = reasoningTokens
        )
    }

    private suspend fun handleToolCallDelta(
        delta: JsonObject,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val index = (delta["index"] as? JsonPrimitive)?.int
        val id = (delta["id"] as? JsonPrimitive)?.contentOrNull
        val function = delta["function"] as? JsonObject
        val name = function?.let { (it["name"] as? JsonPrimitive)?.contentOrNull }
        val args = function?.let { (it["arguments"] as? JsonPrimitive)?.contentOrNull }
        val signature = ((delta["extra_content"] as? JsonObject)?.get("google") as? JsonObject)
            ?.let { (it["thought_signature"] as? JsonPrimitive)?.contentOrNull }

        // WHY: Gemini omits tool_call index, so fall back to matching id, then a new slot for new ids, or the last slot for continuations.
        val slot = index
            ?: state.toolCalls.entries.firstOrNull { id != null && it.value.id == id }?.key
            ?: if (id != null) state.toolCalls.size else state.toolCalls.keys.lastOrNull() ?: 0

        val call = state.toolCalls.getOrPut(slot) {
            PartialToolCall(slot).also {
                emit(
                    ProtocolEvent.ToolCallStarted(
                        id ?: "",
                        name ?: ""
                    )
                )
            }
        }
        if (id != null && call.id.isEmpty()) call.id = id
        if (name != null && call.name.isEmpty()) call.name = name
        if (signature != null && call.signature == null) call.signature = signature
        if (args != null && args.isNotEmpty()) {
            call.arguments.append(args)
            emit(ProtocolEvent.ToolCallDelta(call.id, call.name, args))
        }
    }

    private suspend fun finishStream(state: StreamState, emit: suspend (ProtocolEvent) -> Unit) {
        when (state.finishReason) {
            null -> emit(ProtocolEvent.Error(IllegalStateException("stream ended without finish_reason (server disconnected prematurely)")))
            // WHY: Gemini ends tool-call turns with finish_reason="stop", so settle accumulated tool calls here too.
            "stop", "end" -> {
                settleToolCalls(state, emit)
                emit(
                    ProtocolEvent.Completed(
                        state.usage,
                        state.responseModel,
                        if (state.toolCalls.isEmpty()) StopReason.Stop else StopReason.ToolUse
                    )
                )
            }

            "length" -> {
                // WHY: settle truncated tool calls on Length so the loop can pair them with failure outcomes.
                settleToolCalls(state, emit)
                emit(
                    ProtocolEvent.Completed(
                        state.usage,
                        state.responseModel,
                        StopReason.Length
                    )
                )
            }

            "function_call", "tool_calls" -> {
                settleToolCalls(state, emit)
                emit(ProtocolEvent.Completed(state.usage, state.responseModel, StopReason.ToolUse))
            }

            else -> emit(
                ProtocolEvent.Error(IllegalStateException("unsupported finish_reason: ${state.finishReason}"))
            )
        }
    }

    private suspend fun settleToolCalls(state: StreamState, emit: suspend (ProtocolEvent) -> Unit) {
        state.toolCalls.values.forEach { call ->
            emit(
                ProtocolEvent.ToolCallReady(
                    call.id,
                    call.name,
                    call.arguments.toString(),
                    call.signature
                )
            )
        }
    }

    private class StreamState {
        var usage: Usage? = null
        var responseModel: String? = null
        var finishReason: String? = null
        val toolCalls = LinkedHashMap<Int, PartialToolCall>()
    }

    private class PartialToolCall(
        val index: Int,
        var id: String = "",
        var name: String = "",
        var signature: String? = null,
        val arguments: StringBuilder = StringBuilder()
    )

    private companion object {
        const val DONE_MARKER = "[DONE]"
    }
}

private fun ToolCallOutcome.providerContent(): String = when (this) {
    is ToolCallOutcome.Success -> content
    is ToolCallOutcome.Failure -> content ?: ""
    is ToolCallOutcome.Intercepted -> content ?: ""
    is ToolCallOutcome.Interrupted -> content ?: ""
    is ToolCallOutcome.Unknown -> content ?: ""
}