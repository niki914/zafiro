package com.niki914.okia.protocol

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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

class OpenAIResponsesProtocol(
    private val codec: Json = Json,
    override val compat: Compat = OpenAIResponsesCompat(),
    private val chatGptToken: (suspend () -> String)? = null,
) : ChatProtocol {

    override val id: String get() = compat.id
    override val defaultEndpoint: String? get() = compat.defaultEndpoint

    override fun withCodec(codec: Json): ChatProtocol = OpenAIResponsesProtocol(codec, compat, chatGptToken)

    override fun useApiKey(apiKey: String): Map<String, String> =
        if (apiKey.isEmpty()) emptyMap() else mapOf("Authorization" to "Bearer $apiKey")

    override suspend fun buildRequest(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): HttpRequest =
        HttpRequest(
            url = snapshot.endpoint,
            method = "POST",
            headers = if (chatGptToken == null) {
                mergeHeadersCaseInsensitive(useApiKey(snapshot.apiKey), snapshot.headers)
            } else {
                // WHY: A subscription grant is scoped to the official Responses endpoint only.
                require(snapshot.endpoint == "https://api.openai.com/v1/responses")
                require(snapshot.apiKey.isEmpty() && snapshot.headers.isEmpty())
                val token = chatGptToken()
                check(token.isNotBlank())
                useApiKey(token)
            },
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
                    "response.output_item.added" -> handleItemAdded(event.data, state, ::emit)
                    "response.output_text.delta" -> handleTextDelta(event.data, ::emit)
                    "response.reasoning_text.delta" -> handleThinkingDelta(event.data, state, ::emit)
                    "response.reasoning_summary_text.delta" -> handleThinkingDelta(event.data, state, ::emit)
                    // WHY: summary parts are separate paragraphs; separate them instead of concatenating bare.
                    "response.reasoning_summary_part.done" -> {
                        if (state.streamedThinkingChars > 0) {
                            state.streamedThinkingChars += 2
                            emit(ProtocolEvent.ThinkingDelta("\n\n"))
                        }
                    }
                    "response.function_call_arguments.delta" ->
                        handleArgsDelta(event.data, state, ::emit)

                    "response.function_call_arguments.done" ->
                        handleArgsDone(event.data, state, ::emit)
                    "response.output_item.done" -> handleItemDone(event.data, state, ::emit)
                    "response.completed" -> handleCompleted(event.data, state, ::emit)
                    // WHY: response.incomplete is a standalone terminal event for max_tokens/max_output_tokens.
                    "response.incomplete" -> handleIncomplete(event.data, state, ::emit)
                    "response.failed" -> {
                        emit(
                            ProtocolEvent.Error(
                                IllegalStateException(
                                    "response.failed: ${
                                        errorMessage(
                                            event.data
                                        )
                                    }"
                                )
                            )
                        )
                        failed = true
                    }

                    "error" -> {
                        emit(
                            ProtocolEvent.Error(
                                IllegalStateException(
                                    "responses stream error: ${
                                        errorMessage(
                                            event.data
                                        )
                                    }"
                                )
                            )
                        )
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
            emit(ProtocolEvent.Error(IllegalStateException("stream ended without response.completed (server disconnected prematurely)")))
        }
    }

    override fun encodeToolResult(call: ContentBlock.ToolCall, outcome: ToolCallOutcome): Message =
        Message.ToolResult(call.id, call.name, outcome)

    private suspend fun buildRequestBody(
        snapshot: RequestSnapshot,
        history: List<Message>
    ): JsonObject =
        buildJsonObject {
            put("model", snapshot.model)
            put("input", buildJsonArray {
                history.forEach { message -> addInputItem(snapshot, message).forEach { add(it) } }
            })
            snapshot.systemPrompt?.let { put("instructions", it) }
            put("stream", true)
            if (chatGptToken != null) {
                put("store", false)
            } else {
                put("max_output_tokens", snapshot.maxTokens)
                put("temperature", snapshot.temperature)
            }
            // WHY: null omits reasoning to keep provider defaults; OFF sends effort="none" without summary/encrypted include; active levels request auto summary and encrypted replay content.
            snapshot.thinkingLevel?.let { level ->
                if (level == ThinkingLevel.OFF) {
                    put("reasoning", buildJsonObject {
                        put("effort", level.wireValue)
                    })
                } else {
                    put("reasoning", buildJsonObject {
                        put("effort", level.wireValue)
                        put("summary", "auto")
                    })
                    put("include", buildJsonArray {
                        add(JsonPrimitive("reasoning.encrypted_content"))
                    })
                }
            }
            if (snapshot.tools.isNotEmpty()) {
                put("tools", buildJsonArray { snapshot.tools.forEach { add(convertTool(it)) } })
            }
        }

    // WHY: replays Thinking blocks with a valid reasoning envelope as raw reasoning items without duplicating their text into the assistant message.
    private suspend fun addInputItem(
        snapshot: RequestSnapshot,
        message: Message
    ): List<JsonObject> = when (message) {
        is Message.User -> listOf(buildJsonObject {
            put("role", "user")
            put("content", userContent(snapshot, message.content))
        })

        is Message.Assistant -> {
            val items = mutableListOf<JsonObject>()
            val textBlocks = message.message.content.filterIsInstance<ContentBlock.Text>()
            val thinkingBlocks = message.message.content.filterIsInstance<ContentBlock.Thinking>()
            val toolCalls = message.message.content.filterIsInstance<ContentBlock.ToolCall>()
            thinkingBlocks.forEach { block ->
                extractReasoningItems(block.opaquePayload)?.forEach { items += it }
            }
            val plainThinkingText = thinkingBlocks
                .filter { extractReasoningItems(it.opaquePayload) == null }
                .joinToString("\n") { it.text }
            val text = textBlocks.joinToString("") { it.text }
            val content = when {
                plainThinkingText.isEmpty() -> text
                text.isEmpty() -> plainThinkingText
                else -> "$plainThinkingText\n$text"
            }
            if (content.isNotEmpty()) {
                items += buildJsonObject {
                    put("role", "assistant")
                    put("content", content)
                }
            }
            toolCalls.forEach { call ->
                items += buildJsonObject {
                    put("type", "function_call")
                    put("call_id", call.id)
                    put("name", call.name)
                    put("arguments", call.argumentsJson)
                }
            }
            items
        }

        is Message.ToolResult -> listOf(buildJsonObject {
            put("type", "function_call_output")
            put("call_id", message.callId)
            val images = (message.outcome as? ToolCallOutcome.Success)?.images.orEmpty()
            val (loaded, notes) = loadToolImages(snapshot, images)
            val text = buildString {
                append(message.outcome.providerContent())
                if (notes.isNotEmpty()) {
                    if (isNotEmpty()) append("\n")
                    append(notes)
                }
            }
            if (loaded.isNotEmpty()) {
                put("output", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "input_text")
                        put("text", text)
                    })
                    loaded.forEach { (dataUrl, _) ->
                        add(buildJsonObject {
                            put("type", "input_image")
                            put("image_url", dataUrl)
                        })
                    }
                })
            } else {
                put("output", text)
            }
        })
    }

    // WHY: versioned prefix wraps reasoning items in {"items":[...]} for opaque round-trip replay.
    private fun reasoningEnvelope(items: List<String>): String =
        REASONING_PAYLOAD_PREFIX + codec.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("items", buildJsonArray { items.forEach { add(codec.parseToJsonElement(it)) } })
            }
        )

    private fun extractReasoningItems(payload: String?): List<JsonObject>? {
        if (payload == null || !payload.startsWith(REASONING_PAYLOAD_PREFIX)) return null
        val envelope = try {
            codec.parseToJsonElement(payload.removePrefix(REASONING_PAYLOAD_PREFIX)) as? JsonObject
        } catch (e: SerializationException) {
            null
        } ?: return null
        return (envelope["items"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
    }

    private suspend fun emitReasoningEnvelope(
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        if (state.reasoningItems.isEmpty()) return
        emit(ProtocolEvent.ThinkingOpaquePayload(reasoningEnvelope(state.reasoningItems)))
        state.reasoningItems.clear()
    }

    private suspend fun userContent(
        snapshot: RequestSnapshot,
        blocks: List<ContentBlock>
    ): kotlinx.serialization.json.JsonElement {
        val text = blocks.filterIsInstance<ContentBlock.Text>().joinToString("\n") { it.text }
        val images = blocks.filterIsInstance<ContentBlock.Image>()
        if (images.isEmpty()) {
            return kotlinx.serialization.json.JsonPrimitive(text)
        }
        if (!snapshot.supportsImages) {
            return kotlinx.serialization.json.JsonPrimitive(
                text.withImageNotes(images) { "[image omitted: model does not support images]" }
            )
        }
        val loader = snapshot.imageLoader
            ?: return kotlinx.serialization.json.JsonPrimitive(
                text.withImageNotes(images) { "[image omitted: file not found]" }
            )
        val parts = mutableListOf<JsonElement>()
        if (text.isNotBlank()) {
            parts += buildJsonObject {
                put("type", "input_text")
                put("text", text)
            }
        }
        val loadNotes = mutableListOf<String>()
        for (image in images) {
            val bytes = loader.load(image.path)
            if (bytes != null) {
                parts += buildJsonObject {
                    put("type", "input_image")
                    put("image_url", "data:${image.mimeType};base64,${Base64.encode(bytes)}")
                }
            } else {
                loadNotes += "[image omitted: file not found]"
            }
        }
        if (loadNotes.isNotEmpty()) {
            val noteText = loadNotes.joinToString("\n")
            val textPart = parts.firstOrNull() as? JsonObject
            if (textPart != null && textPart["type"]?.let { (it as? JsonPrimitive)?.content } == "input_text") {
                parts[0] = buildJsonObject {
                    put("type", "input_text")
                    put("text", text + "\n" + noteText)
                }
            } else {
                parts += buildJsonObject {
                    put("type", "input_text")
                    put("text", noteText)
                }
            }
        }
        return buildJsonArray {
            parts.forEach { add(it) }
        }
    }

    private fun convertTool(tool: ToolDescriptor): JsonObject =
        buildJsonObject {
            put("type", "function")
            put("name", tool.wireName)
            put("description", tool.description)
            tool.inputSchemaJson?.let {
                put("parameters", ToolSchemaSanitizer.sanitize(codec.parseToJsonElement(it)))
            }
        }

    private suspend fun handleItemAdded(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject ?: return
        val item = obj["item"] as? JsonObject ?: return
        val type = (item["type"] as? JsonPrimitive)?.contentOrNull ?: return
        // WHY: flush accumulated reasoning envelope before the next non-reasoning item so the loop attaches it to the current Thinking block.
        if (type != "reasoning") emitReasoningEnvelope(state, emit) else state.streamedThinkingChars = 0
        if (type != "function_call") return
        // WHY: events key arguments deltas by item.id, whereas tool results reference call_id.
        val itemId = (item["id"] as? JsonPrimitive)?.contentOrNull ?: ""
        val callId = (item["call_id"] as? JsonPrimitive)?.contentOrNull ?: itemId
        val name = (item["name"] as? JsonPrimitive)?.contentOrNull ?: ""
        state.itemToCall[itemId] = itemId to callId
        state.toolArgs.putIfAbsent(itemId, StringBuilder())
        emit(ProtocolEvent.ToolCallStarted(callId, name))
    }

    private suspend fun handleTextDelta(data: String, emit: suspend (ProtocolEvent) -> Unit) {
        val obj = codec.parseToJsonElement(data) as? JsonObject ?: return
        val delta = (obj["delta"] as? JsonPrimitive)?.contentOrNull
        if (!delta.isNullOrEmpty()) emit(ProtocolEvent.TextDelta(delta))
    }

    private suspend fun handleThinkingDelta(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject ?: return
        val delta = (obj["delta"] as? JsonPrimitive)?.contentOrNull
        if (!delta.isNullOrEmpty()) {
            state.streamedThinkingChars += delta.length
            emit(ProtocolEvent.ThinkingDelta(delta))
        }
    }

    private suspend fun handleArgsDelta(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject ?: return
        val itemId = (obj["item_id"] as? JsonPrimitive)?.contentOrNull ?: return
        val delta = (obj["delta"] as? JsonPrimitive)?.contentOrNull
        if (delta.isNullOrEmpty()) return
        val (_, callId) = state.itemToCall[itemId] ?: return
        state.toolArgs[itemId]?.append(delta)
        emit(ProtocolEvent.ToolCallDelta(callId, "", delta))
    }

    // WHY: some providers omit argument deltas and supply full arguments only in *.done; emit once if buffer is empty.
    private suspend fun completeArguments(
        obj: JsonObject,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ): String {
        val item = obj["item"] as? JsonObject
        val itemId = (item?.get("id") as? JsonPrimitive)?.contentOrNull
            ?: (obj["item_id"] as? JsonPrimitive)?.contentOrNull
            ?: return ""
        val full = (item?.get("arguments") as? JsonPrimitive)?.contentOrNull
            ?: (obj["arguments"] as? JsonPrimitive)?.contentOrNull
        val (_, callId) = state.itemToCall[itemId] ?: return ""
        val buf = state.toolArgs[itemId] ?: StringBuilder().also { state.toolArgs[itemId] = it }
        if (buf.isEmpty() && !full.isNullOrEmpty()) {
            buf.append(full)
            emit(ProtocolEvent.ToolCallDelta(callId, "", full))
        }
        return buf.toString()
    }

    private suspend fun handleArgsDone(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject ?: return
        completeArguments(obj, state, emit)
    }

    private suspend fun handleItemDone(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject ?: return
        val item = obj["item"] as? JsonObject ?: return
        val type = (item["type"] as? JsonPrimitive)?.contentOrNull ?: return
        // WHY: buffer full reasoning items (including encrypted_content) for emission at phase boundary or stream end.
        if (type == "reasoning") {
            // WHY: gateways that stream no reasoning deltas may still carry the summary on the done item itself.
            if (state.streamedThinkingChars == 0) {
                fun partText(key: String): String =
                    ((item[key] as? JsonArray)?.filterIsInstance<JsonObject>()?.mapNotNull {
                        (it["text"] as? JsonPrimitive)?.contentOrNull?.takeIf { text -> text.isNotEmpty() }
                    }?.joinToString("\n\n") ?: "")
                val fallback = partText("summary").ifEmpty { partText("content") }
                if (fallback.isNotEmpty()) {
                    state.streamedThinkingChars += fallback.length
                    emit(ProtocolEvent.ThinkingDelta(fallback))
                }
            }
            state.reasoningItems += codec.encodeToString(JsonObject.serializer(), item)
            return
        }
        if (type != "function_call") return
        val fullArgs = completeArguments(obj, state, emit)
        val itemId = (item["id"] as? JsonPrimitive)?.contentOrNull ?: ""
        val callId = (item["call_id"] as? JsonPrimitive)?.contentOrNull ?: itemId
        val name = (item["name"] as? JsonPrimitive)?.contentOrNull ?: ""
        emit(ProtocolEvent.ToolCallReady(callId, name, fullArgs))
    }

    private suspend fun handleCompleted(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject ?: return
        val response = obj["response"] as? JsonObject ?: return
        (response["model"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
            if (state.responseModel == null) state.responseModel = it
        }
        val status = (response["status"] as? JsonPrimitive)?.contentOrNull
        val usage = (response["usage"] as? JsonObject)?.let { parseUsage(it) }
        when (status) {
            "completed" -> {
                val hasToolUse = (response["output"] as? JsonArray)
                    ?.any { it is JsonObject && (it["type"] as? JsonPrimitive)?.contentOrNull == "function_call" }
                    ?: false
                state.finished = true
                emitReasoningEnvelope(state, emit)
                emit(
                    ProtocolEvent.Completed(
                        usage,
                        state.responseModel,
                        if (hasToolUse) StopReason.ToolUse else StopReason.Stop
                    )
                )
            }

            "incomplete" -> {
                val reason = (response["incomplete_details"] as? JsonObject)
                    ?.get("reason")?.let { (it as? JsonPrimitive)?.contentOrNull }
                when (reason) {
                    // WHY: OpenAI uses reason="max_tokens"; DeepSeek gateway uses "max_output_tokens".
                    "max_tokens", "max_output_tokens" -> {
                        state.finished = true
                        emitReasoningEnvelope(state, emit)
                        emit(ProtocolEvent.Completed(usage, state.responseModel, StopReason.Length))
                    }

                    else -> throw IllegalStateException("response incomplete, reason: $reason")
                }
            }

            else -> throw IllegalStateException("unexpected response status: $status")
        }
    }

    private suspend fun handleIncomplete(
        data: String,
        state: StreamState,
        emit: suspend (ProtocolEvent) -> Unit
    ) {
        val obj = codec.parseToJsonElement(data) as? JsonObject ?: return
        val response = obj["response"] as? JsonObject ?: return
        (response["model"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
            if (state.responseModel == null) state.responseModel = it
        }
        val usage = (response["usage"] as? JsonObject)?.let { parseUsage(it) }
        val reason = (response["incomplete_details"] as? JsonObject)
            ?.get("reason")?.let { (it as? JsonPrimitive)?.contentOrNull }
        when (reason) {
            "max_tokens", "max_output_tokens" -> {
                state.finished = true
                // WHY: flush buffered reasoning items before completing because response.incomplete is a terminal event.
                emitReasoningEnvelope(state, emit)
                emit(ProtocolEvent.Completed(usage, state.responseModel, StopReason.Length))
            }

            else -> throw IllegalStateException("response incomplete, reason: $reason")
        }
    }

    private fun parseUsage(usage: JsonObject): Usage {
        val inputTokens = (usage["input_tokens"] as? JsonPrimitive)?.longOrNull ?: 0
        val outputTokens = (usage["output_tokens"] as? JsonPrimitive)?.longOrNull ?: 0
        val inputDetails = usage["input_tokens_details"] as? JsonObject
        val cacheRead =
            inputDetails?.let { (it["cached_tokens"] as? JsonPrimitive)?.longOrNull } ?: 0
        val outputDetails = usage["output_tokens_details"] as? JsonObject
        val reasoning =
            outputDetails?.let { (it["reasoning_tokens"] as? JsonPrimitive)?.longOrNull } ?: 0
        return Usage(
            inputTokens = (inputTokens - cacheRead).coerceAtLeast(0),
            outputTokens = outputTokens,
            cacheReadTokens = cacheRead,
            cacheWriteTokens = 0,
            reasoningTokens = reasoning
        )
    }

    private fun errorMessage(data: String): String {
        val response =
            (codec.parseToJsonElement(data) as? JsonObject)?.get("response") as? JsonObject
        val err = response?.get("error")
        return if (err is JsonObject) {
            val message = (err["message"] as? JsonPrimitive)?.contentOrNull ?: response.toString()
            val code = (err["code"] as? JsonPrimitive)?.contentOrNull
            if (chatGptToken != null && code?.startsWith("subscription_sharing_usage_") == true) {
                "$message https://chatgpt.com/settings/usage"
            } else message
        } else {
            data.take(300)
        }
    }

    private class StreamState {
        val itemToCall = mutableMapOf<String, Pair<String, String>>()

        val toolArgs = mutableMapOf<String, StringBuilder>()

        val reasoningItems = mutableListOf<String>()
        var streamedThinkingChars = 0
        var responseModel: String? = null
        var finished = false
    }

    private companion object {
        const val REASONING_PAYLOAD_PREFIX = "openai-responses:reasoning:v1:"
    }
}

private fun ToolCallOutcome.providerContent(): String = when (this) {
    is ToolCallOutcome.Success -> content
    is ToolCallOutcome.Failure -> content ?: ""
    is ToolCallOutcome.Intercepted -> content ?: ""
    is ToolCallOutcome.Interrupted -> content ?: ""
    is ToolCallOutcome.Unknown -> content ?: ""
}