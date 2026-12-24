// githooks:ignore-file file-token-limit
package com.niki914.okia.protocol

import com.niki914.okia.ImageLoader
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.message.ThinkingLevel
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.okia.message.Usage
import com.niki914.okia.tooling.ToolDescriptor
import com.niki914.okia.tooling.ToolKind
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.okia.transport.SseLine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class AnthropicMessagesProtocolTest {

    private val protocol = AnthropicMessagesProtocol()

    private fun sse(vararg payloads: Pair<String, String>): Flow<SseLine> =
        buildList {
            payloads.forEach { (event, data) ->
                add(SseLine("event: $event"))
                add(SseLine("data: $data"))
                add(SseLine(""))
            }
        }.asFlow()

    private fun ev(event: String, data: String) = event to data

    private suspend fun parse(vararg payloads: Pair<String, String>): List<ProtocolEvent> =
        protocol.parseStream(sse(*payloads)).toList()

    private fun snapshot(
        endpoint: String = "https://api.deepseek.com/anthropic/v1/messages",
        apiKey: String = "sk-test",
        model: String = "deepseek-v4-flash",
        systemPrompt: String? = null,
        temperature: Float = 0.7f,
        maxTokens: Int = 2048,
        headers: Map<String, String> = emptyMap(),
        tools: List<ToolDescriptor> = emptyList()
    ) = RequestSnapshot(
        endpoint = endpoint,
        apiKey = apiKey,
        model = model,
        systemPrompt = systemPrompt,
        temperature = temperature,
        maxTokens = maxTokens,
        headers = headers,
        timeouts = HttpTimeouts(1000, 2000, 3000),
        tools = tools
    )

    private fun user(text: String) = Message.User(listOf(ContentBlock.Text(text)))

    private fun assistant(blocks: List<ContentBlock>) = Message.Assistant(AssistantMessage(blocks))

    private fun toolResult(callId: String, outcome: ToolCallOutcome) =
        Message.ToolResult(callId, "tool-a", outcome)

    private fun body(request: HttpRequest): JsonObject =
        Json.parseToJsonElement(request.body!!).jsonObject

    private fun messagesOf(request: HttpRequest): List<JsonObject> =
        body(request)["messages"]!!.jsonArray.map { it.jsonObject }

    private fun textTurnStream(text: String): List<Pair<String, String>> = listOf(
        ev(
            "message_start",
            """{"type":"message_start","message":{"id":"m1","type":"message","role":"assistant","model":"deepseek-v4-flash","content":[],"stop_reason":null,"usage":{"input_tokens":6,"cache_creation_input_tokens":2,"cache_read_input_tokens":1,"output_tokens":0}}}"""
        ),
        ev(
            "content_block_start",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}"""
        ),
        ev("ping", """{"type":"ping"}"""),
        ev(
            "content_block_delta",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$text"}}"""
        ),
        ev("content_block_stop", """{"type":"content_block_stop","index":0}"""),
        ev(
            "message_delta",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"input_tokens":6,"cache_creation_input_tokens":2,"cache_read_input_tokens":1,"output_tokens":12}}"""
        ),
        ev("message_stop", """{"type":"message_stop"}""")
    )

    @Test
    fun requestShellCarriesEndpointAndAnthropicHeaders() {
        val request =
            runBlocking { protocol.buildRequest(snapshot(apiKey = "sk-abc"), emptyList()) }
        assertEquals("https://api.deepseek.com/anthropic/v1/messages", request.url)
        assertEquals("POST", request.method)
        assertEquals("sk-abc", request.headers["x-api-key"])
        assertEquals("2023-06-01", request.headers["anthropic-version"])
        assertTrue(request.toString().contains("x-api-key=██"))
    }

    @Test
    fun requestBodyCarriesAnthropicFields() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(model = "deepseek-v4-flash", maxTokens = 512, systemPrompt = "你简短"),
                listOf(user("你好"))
            )
        }
        val json = body(request)
        assertEquals("deepseek-v4-flash", json["model"]!!.jsonPrimitive.content)
        assertEquals(512, json["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals(true, json["stream"]!!.jsonPrimitive.content.toBoolean())
        // WHY: top-level system uses block array form to carry the prompt-caching ephemeral breakpoint.
        val system = json["system"]!!.jsonArray.single().jsonObject
        assertEquals("text", system["type"]!!.jsonPrimitive.content)
        assertEquals("你简短", system["text"]!!.jsonPrimitive.content)
        assertEquals(
            "ephemeral",
            system["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun userMessageMapsToTextBlock() {
        val request = runBlocking { protocol.buildRequest(snapshot(), listOf(user("你好"))) }
        val msg = messagesOf(request).single()
        assertEquals("user", msg["role"]!!.jsonPrimitive.content)
        val block = msg["content"]!!.jsonArray[0].jsonObject
        assertEquals("text", block["type"]!!.jsonPrimitive.content)
        assertEquals("你好", block["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun assistantWithThinkingAndSignatureMapsToThinkingBlock() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    assistant(
                        listOf(
                            ContentBlock.Thinking("推导", signature = "sig_1"),
                            ContentBlock.Text("答案")
                        )
                    )
                )
            )
        }
        val msg = messagesOf(request).single()
        assertEquals("assistant", msg["role"]!!.jsonPrimitive.content)
        val blocks = msg["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("thinking", "text"), blocks.map { it["type"]!!.jsonPrimitive.content })
        assertEquals("推导", blocks[0]["thinking"]!!.jsonPrimitive.content)
        assertEquals("sig_1", blocks[0]["signature"]!!.jsonPrimitive.content)
    }

    @Test
    fun thinkingWithoutSignatureConvertsToText() {
        // WHY: Anthropic rejects unsigned thinking blocks on replay, so unsigned thinking falls back to text.
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(assistant(listOf(ContentBlock.Thinking("推导"))))
            )
        }
        val block = messagesOf(request).single()["content"]!!.jsonArray[0].jsonObject
        assertEquals("text", block["type"]!!.jsonPrimitive.content)
        assertEquals("推导", block["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun toolUseMapsWithParsedInput() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    assistant(
                        listOf(
                            ContentBlock.ToolCall(
                                "toolu_1",
                                "get_weather",
                                """{"city":"北京"}"""
                            )
                        )
                    )
                )
            )
        }
        val block = messagesOf(request).single()["content"]!!.jsonArray[0].jsonObject
        assertEquals("tool_use", block["type"]!!.jsonPrimitive.content)
        assertEquals("toolu_1", block["id"]!!.jsonPrimitive.content)
        assertEquals("get_weather", block["name"]!!.jsonPrimitive.content)
        assertEquals("北京", block["input"]!!.jsonObject["city"]!!.jsonPrimitive.content)
    }

    @Test
    fun toolResultsMergeIntoUserMessage() {
        // WHY: Anthropic enforces strict role alternation, so consecutive tool results merge into one user message.
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    assistant(listOf(ContentBlock.ToolCall("toolu_1", "get_weather", "{}"))),
                    toolResult("toolu_1", ToolCallOutcome.Success("""{"temp":26}""")),
                    toolResult("toolu_1", ToolCallOutcome.Failure("boom", "detail"))
                )
            )
        }
        val messages = messagesOf(request)
        assertEquals(2, messages.size)
        assertEquals("assistant", messages[0]["role"]!!.jsonPrimitive.content)
        assertEquals("user", messages[1]["role"]!!.jsonPrimitive.content)
        val blocks = messages[1]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, blocks.size)
        val first = blocks[0]
        assertEquals("tool_result", first["type"]!!.jsonPrimitive.content)
        assertEquals("toolu_1", first["tool_use_id"]!!.jsonPrimitive.content)
        assertEquals("""{"temp":26}""", first["content"]!!.jsonPrimitive.content)
        val second = blocks[1]
        assertEquals(true, second["is_error"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun toolResultsAndFollowingUserTextShareOneMessage() {
        // WHY: Anthropic disallows consecutive user messages, so tool results and trailing user text merge.
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    assistant(listOf(ContentBlock.ToolCall("t1", "tool-a", "{}"))),
                    toolResult("t1", ToolCallOutcome.Success("ok")),
                    user("继续")
                )
            )
        }
        val messages = messagesOf(request)
        assertEquals(2, messages.size)
        val blocks = messages[1]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(
            listOf("tool_result", "text"),
            blocks.map { it["type"]!!.jsonPrimitive.content })
    }

    @Test
    fun consecutiveSameRoleMessagesMerge() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    assistant(listOf(ContentBlock.Text("a"))),
                    assistant(listOf(ContentBlock.Text("b"))),
                    user("x"),
                    user("y")
                )
            )
        }
        val messages = messagesOf(request)
        assertEquals(2, messages.size)
        val assistantBlocks = messages[0]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, assistantBlocks.size)
    }

    @Test
    fun toolsSerializeWithInputSchema() {
        val tool = ToolDescriptor(
            name = "get_weather",
            description = "查询天气",
            inputSchemaJson = """{"type":"object","properties":{"city":{"type":"string"}}}""",
            kind = ToolKind.Local
        )
        val request =
            runBlocking { protocol.buildRequest(snapshot(tools = listOf(tool)), emptyList()) }
        val t = body(request)["tools"]!!.jsonArray[0].jsonObject
        assertEquals("get_weather", t["name"]!!.jsonPrimitive.content)
        assertEquals("object", t["input_schema"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertNull(t["type"])
    }

    @Test
    fun textTurnEmitsDeltasAndCompletedStop() = runTest {
        val events = parse(*textTurnStream("你好").toTypedArray())
        assertEquals(
            listOf(
                ProtocolEvent.TextDelta("你好"),
                ProtocolEvent.Completed(Usage(6, 12, 1, 2, 0), "deepseek-v4-flash", StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun cacheTokensPreservedWhenMessageDeltaOmitsCacheFields() = runTest {
        // WHY: message_delta.usage omits cache fields, so parseStream must preserve prior cacheRead/cacheWrite counts from message_start.
        val events = parse(
            ev(
                "message_start",
                """{"type":"message_start","message":{"model":"m","usage":{"input_tokens":100,"cache_read_input_tokens":5000,"cache_creation_input_tokens":300,"output_tokens":0}}}"""
            ),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"hi"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":0}"""),
            ev(
                "message_delta",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":80}}"""
            ),
            ev("message_stop", """{"type":"message_stop"}""")
        )
        val completed = events.filterIsInstance<ProtocolEvent.Completed>().single()
        assertEquals(
            Usage(
                inputTokens = 100,
                outputTokens = 80,
                cacheReadTokens = 5000,
                cacheWriteTokens = 300,
                reasoningTokens = 0
            ),
            completed.usage
        )
    }

    @Test
    fun thinkingBlockEmitsThinkingAndSignature() = runTest {
        val events = parse(
            ev(
                "message_start",
                """{"type":"message_start","message":{"model":"m","usage":{"input_tokens":5}}}"""
            ),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"推导"}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"过程"}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig_1"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":0}"""),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"答案"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":1}"""),
            ev(
                "message_delta",
                """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":9}}"""
            ),
            ev("message_stop", """{"type":"message_stop"}""")
        )
        assertEquals(
            listOf(
                ProtocolEvent.ThinkingDelta("推导"),
                ProtocolEvent.ThinkingDelta("过程"),
                ProtocolEvent.ThinkingSignature("sig_1"),
                ProtocolEvent.TextDelta("答案"),
                ProtocolEvent.Completed(Usage(5, 9, 0, 0, 0), "m", StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun toolUseBlockEmitsLifecycleAndToolUseStop() = runTest {
        val events = parse(
            ev(
                "message_start",
                """{"type":"message_start","message":{"model":"m","usage":{"input_tokens":5}}}"""
            ),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"get_weather","input":{}}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\"city\":"}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"\"北京\"}"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":0}"""),
            ev(
                "message_delta",
                """{"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":8}}"""
            ),
            ev("message_stop", """{"type":"message_stop"}""")
        )
        assertEquals(
            listOf(
                ProtocolEvent.ToolCallStarted("toolu_1", "get_weather"),
                ProtocolEvent.ToolCallDelta("toolu_1", "get_weather", """{"city":"""),
                ProtocolEvent.ToolCallDelta("toolu_1", "get_weather", """"北京"}"""),
                ProtocolEvent.ToolCallReady("toolu_1", "get_weather", """{"city":"北京"}"""),
                ProtocolEvent.Completed(Usage(5, 8, 0, 0, 0), "m", StopReason.ToolUse)
            ),
            events
        )
    }

    @Test
    fun maxTokensStopMapsToLength() = runTest {
        val events = parse(
            ev("message_start", """{"type":"message_start","message":{"model":"m"}}"""),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"截断"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":0}"""),
            ev(
                "message_delta",
                """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}"""
            ),
            ev("message_stop", """{"type":"message_stop"}""")
        )
        assertEquals(ProtocolEvent.Completed(null, "m", StopReason.Length), events.lastOrNull())
    }

    @Test
    fun streamErrorEventEmitsError() = runTest {
        val events = parse(
            ev(
                "error",
                """{"type":"error","error":{"type":"overloaded_error","message":"overloaded"}}"""
            )
        )
        val error = events.single()
        assertTrue(error is ProtocolEvent.Error)
        assertTrue((error as ProtocolEvent.Error).cause.message!!.contains("overloaded"))
    }

    @Test
    fun overloadedStreamErrorIsMarkedRetryable() = runTest {
        // WHY: Anthropic overloaded_error can arrive over an HTTP 200 SSE stream and must be marked retryable.
        val events = parse(
            ev(
                "error",
                """{"type":"error","error":{"type":"overloaded_error","message":"overloaded"}}"""
            )
        )
        val error = events.single() as ProtocolEvent.Error
        assertTrue(error.retryable)
    }

    @Test
    fun clientStreamErrorIsNotRetryable() = runTest {
        val events = parse(
            ev(
                "error",
                """{"type":"error","error":{"type":"invalid_request_error","message":"bad request"}}"""
            )
        )
        val error = events.single() as ProtocolEvent.Error
        assertTrue(!error.retryable)
        assertTrue(error.cause.message!!.contains("bad request"))
    }

    @Test
    fun streamEndWithoutMessageStopEmitsError() = runTest {
        val events = parse(
            ev("message_start", """{"type":"message_start","message":{"model":"m"}}""")
        )
        assertTrue(events.single() is ProtocolEvent.Error)
    }

    @Test
    fun unknownStopReasonEmitsError() = runTest {
        val events = parse(
            ev("message_start", """{"type":"message_start","message":{"model":"m"}}"""),
            ev("message_delta", """{"type":"message_delta","delta":{"stop_reason":"weird"}}"""),
            ev("message_stop", """{"type":"message_stop"}""")
        )
        assertTrue(events.single() is ProtocolEvent.Error)
    }

    @Test
    fun nonJsonDataEmitsError() = runTest {
        val events = protocol.parseStream(
            listOf(SseLine("event: message_start"), SseLine("data: not-json"), SseLine("")).asFlow()
        ).toList()
        assertTrue(events.single() is ProtocolEvent.Error)
    }

    private fun loaderOf(vararg missing: String) = ImageLoader { path ->
        if (path in missing) null else path.encodeToByteArray()
    }

    @Test
    fun toolResultEncodesAllImagesAsImageBlocks() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf()),
            listOf(
                toolResult(
                    "toolu_1",
                    ToolCallOutcome.Success(
                        "two shots",
                        images = listOf(
                            ContentBlock.Image("/a.png", "image/png"),
                            ContentBlock.Image("/b.png", "image/png")
                        )
                    )
                )
            )
        )
        val blocks = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals("tool_result", blocks[0]["type"]!!.jsonPrimitive.content)
        val content = blocks[0]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, content.size)
        assertEquals("text", content[0]["type"]!!.jsonPrimitive.content)
        assertEquals("image", content[1]["type"]!!.jsonPrimitive.content)
        assertEquals("image", content[2]["type"]!!.jsonPrimitive.content)
        assertEquals(
            "image/png",
            content[2]["source"]!!.jsonObject["media_type"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun toolResultImageLoadFailureBecomesTextNote() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf("/gone.png")),
            listOf(
                toolResult(
                    "toolu_1",
                    ToolCallOutcome.Success(
                        "ok",
                        images = listOf(
                            ContentBlock.Image("/alive.png", "image/png"),
                            ContentBlock.Image("/gone.png", "image/png")
                        )
                    )
                )
            )
        )
        val blocks = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        val content = blocks[0]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, content.size)
        assertTrue(content[0]["text"]!!.jsonPrimitive.content.contains("[image omitted"))
        assertEquals("image", content[1]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun userMessageEncodesAllImagesAsImageBlocks() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf()),
            listOf(
                Message.User(
                    listOf(
                        ContentBlock.Text("see these"),
                        ContentBlock.Image("/a.png", "image/png"),
                        ContentBlock.Image("/b.png", "image/png"),
                    )
                )
            )
        )
        val content = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, content.size)
        assertEquals("text", content[0]["type"]!!.jsonPrimitive.content)
        assertEquals("see these", content[0]["text"]!!.jsonPrimitive.content)
        assertEquals("image", content[1]["type"]!!.jsonPrimitive.content)
        assertEquals("image", content[2]["type"]!!.jsonPrimitive.content)
        assertEquals(
            "image/png",
            content[1]["source"]!!.jsonObject["media_type"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun userMessageImageLoadFailureBecomesTextNote() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf("/gone.png")),
            listOf(
                Message.User(
                    listOf(
                        ContentBlock.Text("look"),
                        ContentBlock.Image("/gone.png", "image/png"),
                        ContentBlock.Image("/alive.png", "image/png"),
                    )
                )
            )
        )
        val content = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, content.size)
        assertEquals("text", content[0]["type"]!!.jsonPrimitive.content)
        assertEquals("look", content[0]["text"]!!.jsonPrimitive.content)
        assertTrue(content[1]["text"]!!.jsonPrimitive.content.contains("[image omitted"))
        assertEquals("image", content[2]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun userMessageImagesOnlyHasNoTextBlock() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf()),
            listOf(Message.User(listOf(ContentBlock.Image("/a.png", "image/png"))))
        )
        val content = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(1, content.size)
        assertEquals("image", content[0]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun thinkingLevelOmittedByDefault() = runBlocking {
        val request = protocol.buildRequest(snapshot(), emptyList())
        assertTrue(body(request)["thinking"] == null)
        assertTrue(body(request)["output_config"] == null)
    }

    @Test
    fun thinkingLevelSentAsAdaptiveWithEffort() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(thinkingLevel = ThinkingLevel.HIGH),
            emptyList()
        )
        val thinking = body(request)["thinking"]!!.jsonObject
        assertEquals("adaptive", thinking["type"]!!.jsonPrimitive.content)
        val outputConfig = body(request)["output_config"]!!.jsonObject
        assertEquals("high", outputConfig["effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun thinkingLevelOffSentAsDisabled() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(thinkingLevel = ThinkingLevel.OFF),
            emptyList()
        )
        val thinking = body(request)["thinking"]!!.jsonObject
        assertEquals("disabled", thinking["type"]!!.jsonPrimitive.content)
        assertTrue(body(request)["output_config"] == null)
    }

    @Test
    fun customHeadersOverrideBuiltInAnthropicHeadersCaseInsensitively() = runBlocking {
        val request = protocol.buildRequest(
            snapshot(
                apiKey = "sk-builtin",
                headers = mapOf(
                    "X-Api-Key" to "sk-custom",
                    "anthropic-version" to "2024-01-01",
                    "x-opencode-session" to "sess-1"
                )
            ),
            emptyList()
        )
        assertEquals(
            mapOf(
                "X-Api-Key" to "sk-custom",
                "anthropic-version" to "2024-01-01",
                "x-opencode-session" to "sess-1"
            ),
            request.headers
        )
    }

    @Test
    fun signatureDeltaChunksConcatenateBeforeEmitting() = runTest {
        val events = parse(
            ev("message_start", """{"type":"message_start","message":{"model":"m","usage":{"input_tokens":5}}}"""),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"想"}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig_a"}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig_b"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":0}"""),
            ev("message_delta", """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""),
            ev("message_stop", """{"type":"message_stop"}""")
        )
        assertEquals(
            listOf(ProtocolEvent.ThinkingSignature("sig_asig_b")),
            events.filterIsInstance<ProtocolEvent.ThinkingSignature>()
        )
    }

    @Test
    fun redactedThinkingCapturedAndReplayedWithoutEmptyTextFallback() = runTest {
        val events = parse(
            ev("message_start", """{"type":"message_start","message":{"model":"m","usage":{"input_tokens":5}}}"""),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":0,"content_block":{"type":"redacted_thinking","data":"enc_blob"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":0}"""),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"答"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":1}"""),
            ev("message_delta", """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""),
            ev("message_stop", """{"type":"message_stop"}""")
        )
        val payload = events.filterIsInstance<ProtocolEvent.ThinkingOpaquePayload>().single().payload
        val request = protocol.buildRequest(
            snapshot(),
            listOf(
                assistant(
                    listOf(
                        ContentBlock.Thinking("", opaquePayload = payload),
                        ContentBlock.Text("答")
                    )
                )
            )
        )
        val blocks = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, blocks.size)
        assertEquals("redacted_thinking", blocks[0]["type"]!!.jsonPrimitive.content)
        assertEquals("enc_blob", blocks[0]["data"]!!.jsonPrimitive.content)
        assertEquals("text", blocks[1]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun thinkingFollowedByRedactedThinkingPreservesOrderOnReplay() = runTest {
        val events = parse(
            ev("message_start", """{"type":"message_start","message":{"model":"m","usage":{"input_tokens":5}}}"""),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"想"}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig_1"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":0}"""),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":1,"content_block":{"type":"redacted_thinking","data":"enc_after"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":1}"""),
            ev(
                "content_block_start",
                """{"type":"content_block_start","index":2,"content_block":{"type":"text","text":""}}"""
            ),
            ev(
                "content_block_delta",
                """{"type":"content_block_delta","index":2,"delta":{"type":"text_delta","text":"答"}}"""
            ),
            ev("content_block_stop", """{"type":"content_block_stop","index":2}"""),
            ev("message_delta", """{"type":"message_delta","delta":{"stop_reason":"end_turn"}}"""),
            ev("message_stop", """{"type":"message_stop"}""")
        )
        val payload = events.filterIsInstance<ProtocolEvent.ThinkingOpaquePayload>().single().payload
        val request = protocol.buildRequest(
            snapshot(),
            listOf(
                assistant(
                    listOf(
                        ContentBlock.Thinking("想", signature = "sig_1", opaquePayload = payload),
                        ContentBlock.Text("答")
                    )
                )
            )
        )
        val types = messagesOf(request).single()["content"]!!.jsonArray.map {
            it.jsonObject["type"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("thinking", "redacted_thinking", "text"), types)
    }
}