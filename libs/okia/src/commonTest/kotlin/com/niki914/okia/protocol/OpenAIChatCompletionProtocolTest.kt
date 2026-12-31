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

class OpenAIChatCompletionProtocolTest {

    private val protocol = OpenAIChatCompletionProtocol()

    private fun sse(vararg payloads: String): Flow<SseLine> =
        buildList {
            payloads.forEach {
                add(SseLine("data: $it"))
                add(SseLine(""))
            }
        }.asFlow()

    private suspend fun parse(vararg payloads: String): List<ProtocolEvent> =
        protocol.parseStream(sse(*payloads)).toList()

    private fun snapshot(
        endpoint: String = "https://api.deepseek.com/chat/completions",
        apiKey: String = "sk-test",
        model: String = "deepseek-chat",
        systemPrompt: String? = null,
        temperature: Float = 0.7f,
        maxTokens: Int = 4096,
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

    private fun userBlocks(vararg blocks: ContentBlock) = Message.User(blocks.toList())

    private fun assistant(blocks: List<ContentBlock>) = Message.Assistant(AssistantMessage(blocks))

    private fun toolResult(callId: String, outcome: ToolCallOutcome) =
        Message.ToolResult(callId, "tool-a", outcome)

    private fun body(request: HttpRequest): JsonObject =
        Json.parseToJsonElement(request.body!!).jsonObject

    private fun messagesOf(request: HttpRequest): List<JsonObject> =
        body(request)["messages"]!!.jsonArray.map { it.jsonObject }

    @Test
    fun requestShellCarriesEndpointMethodAndTimeouts() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(endpoint = "https://example.com/v1/chat/completions"),
                emptyList()
            )
        }
        assertEquals("https://example.com/v1/chat/completions", request.url)
        assertEquals("POST", request.method)
        assertEquals(HttpTimeouts(1000, 2000, 3000), request.timeouts)
    }

    @Test
    fun requestBodyCarriesFixedFields() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(
                    model = "deepseek-reasoner",
                    maxTokens = 2048,
                    temperature = 0.3f
                ), emptyList()
            )
        }
        val json = body(request)
        assertEquals("deepseek-reasoner", json["model"]!!.jsonPrimitive.content)
        assertEquals(2048, json["max_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals("0.3", json["temperature"]!!.jsonPrimitive.content)
        assertEquals(true, json["stream"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(
            true,
            json["stream_options"]!!.jsonObject["include_usage"]!!.jsonPrimitive.content.toBoolean()
        )
    }

    @Test
    fun apiKeyBecomesBearerHeader() {
        val request =
            runBlocking { protocol.buildRequest(snapshot(apiKey = "sk-abc"), emptyList()) }
        assertEquals("Bearer sk-abc", request.headers["Authorization"])
    }

    @Test
    fun emptyApiKeyOmitsAuthorization() {
        val request = runBlocking { protocol.buildRequest(snapshot(apiKey = ""), emptyList()) }
        assertNull(request.headers["Authorization"])
    }

    @Test
    fun snapshotHeadersMergedWithAuthHeader() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(apiKey = "sk-abc", headers = mapOf("X-Custom" to "v1")),
                emptyList()
            )
        }
        assertEquals("v1", request.headers["X-Custom"])
        assertEquals("Bearer sk-abc", request.headers["Authorization"])
    }

    @Test
    fun systemPromptBecomesFirstSystemMessage() {
        val request =
            runBlocking {
                protocol.buildRequest(
                    snapshot(systemPrompt = "你是助手"),
                    listOf(user("你好"))
                )
            }
        val messages = messagesOf(request)
        assertEquals(2, messages.size)
        assertEquals("system", messages[0]["role"]!!.jsonPrimitive.content)
        assertEquals("你是助手", messages[0]["content"]!!.jsonPrimitive.content)
        assertEquals("user", messages[1]["role"]!!.jsonPrimitive.content)
    }

    @Test
    fun nullSystemPromptOmitsSystemMessage() {
        val request = runBlocking { protocol.buildRequest(snapshot(), listOf(user("你好"))) }
        assertEquals(1, messagesOf(request).size)
    }

    @Test
    fun userContentJoinsTextBlocks() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(userBlocks(ContentBlock.Text("a"), ContentBlock.Text("b")))
            )
        }
        val userMsg = messagesOf(request).single()
        assertEquals("a\nb", userMsg["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun assistantWithThinkingMapsToReasoningContent() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(assistant(listOf(ContentBlock.Thinking("推导"), ContentBlock.Text("答案"))))
            )
        }
        val msg = messagesOf(request).single()
        assertEquals("assistant", msg["role"]!!.jsonPrimitive.content)
        assertEquals("答案", msg["content"]!!.jsonPrimitive.content)
        assertEquals("推导", msg["reasoning_content"]!!.jsonPrimitive.content)
    }

    @Test
    fun assistantWithoutThinkingCarriesEmptyReasoningContent() {
        // WHY: DeepSeek requires reasoning_content on assistant messages even when empty.
        val request =
            runBlocking {
                protocol.buildRequest(
                    snapshot(),
                    listOf(assistant(listOf(ContentBlock.Text("答案"))))
                )
            }
        val msg = messagesOf(request).single()
        assertEquals("", msg["reasoning_content"]!!.jsonPrimitive.content)
    }

    @Test
    fun assistantWithToolCallsMapsToToolCallsArray() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    assistant(
                        listOf(
                            ContentBlock.ToolCall(
                                "call_1",
                                "get_weather",
                                """{"city":"北京"}"""
                            )
                        )
                    )
                )
            )
        }
        val msg = messagesOf(request).single()
        val toolCalls = msg["tool_calls"]!!.jsonArray
        assertEquals(1, toolCalls.size)
        val tc = toolCalls[0].jsonObject
        assertEquals("call_1", tc["id"]!!.jsonPrimitive.content)
        assertEquals("function", tc["type"]!!.jsonPrimitive.content)
        assertEquals("get_weather", tc["function"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals(
            """{"city":"北京"}""",
            tc["function"]!!.jsonObject["arguments"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun emptyAssistantMessageIsSkipped() {
        // WHY: empty assistant messages are rejected by the provider and must be omitted.
        val request =
            runBlocking { protocol.buildRequest(snapshot(), listOf(assistant(emptyList()))) }
        assertEquals(0, messagesOf(request).size)
    }

    @Test
    fun toolResultMapsToToolMessage() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(toolResult("call_1", ToolCallOutcome.Success("""{"temp":26}""")))
            )
        }
        val msg = messagesOf(request).single()
        assertEquals("tool", msg["role"]!!.jsonPrimitive.content)
        assertEquals("call_1", msg["tool_call_id"]!!.jsonPrimitive.content)
        assertEquals("""{"temp":26}""", msg["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun toolResultWithoutContentUsesEmptyString() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(toolResult("c1", ToolCallOutcome.Failure("boom")))
            )
        }
        val msg = messagesOf(request).single()
        assertEquals("", msg["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun fullHistoryMapsInOrder() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(systemPrompt = "sys"),
                listOf(
                    user("你好"),
                    assistant(listOf(ContentBlock.ToolCall("c1", "tool-a", "{}"))),
                    toolResult("c1", ToolCallOutcome.Success("ok")),
                    user("继续")
                )
            )
        }
        assertEquals(
            listOf("system", "user", "assistant", "tool", "user"),
            messagesOf(request).map { it["role"]!!.jsonPrimitive.content }
        )
    }

    @Test
    fun toolsSerializeAsFunctions() {
        val tool = ToolDescriptor(
            name = "get_weather",
            description = "查询天气",
            inputSchemaJson = """{"type":"object","properties":{"city":{"type":"string"}}}""",
            kind = ToolKind.Local
        )
        val request =
            runBlocking { protocol.buildRequest(snapshot(tools = listOf(tool)), emptyList()) }
        val tools = body(request)["tools"]!!.jsonArray
        assertEquals(1, tools.size)
        val t = tools[0].jsonObject
        assertEquals("function", t["type"]!!.jsonPrimitive.content)
        val fn = t["function"]!!.jsonObject
        assertEquals("get_weather", fn["name"]!!.jsonPrimitive.content)
        assertEquals("查询天气", fn["description"]!!.jsonPrimitive.content)
        assertEquals(
            "object",
            fn["parameters"]!!.jsonObject["type"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun toolsOmittedWhenEmpty() {
        val request = runBlocking { protocol.buildRequest(snapshot(), emptyList()) }
        assertNull(body(request)["tools"])
    }

    @Test
    fun toolWithoutSchemaOmitsParameters() {
        val tool = ToolDescriptor(name = "noop", description = "noop", kind = ToolKind.Local)
        val request =
            runBlocking { protocol.buildRequest(snapshot(tools = listOf(tool)), emptyList()) }
        val fn = body(request)["tools"]!!.jsonArray[0].jsonObject["function"]!!.jsonObject
        assertNull(fn["parameters"])
    }

    @Test
    fun textStreamEmitsDeltasAndCompleted() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"content":"你"},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"content":"好"},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}"""
        )
        assertEquals(
            listOf(
                ProtocolEvent.TextDelta("你"),
                ProtocolEvent.TextDelta("好"),
                ProtocolEvent.Completed(null, null, StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun thinkingStreamEmitsThinkingDelta() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"reasoning_content":"推导"},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"content":"回答"},"finish_reason":"stop"}]}"""
        )
        assertEquals(
            listOf(
                ProtocolEvent.ThinkingDelta("推导"),
                ProtocolEvent.TextDelta("回答"),
                ProtocolEvent.Completed(null, null, StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun emptyResponseStillCompletes() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}"""
        )
        assertEquals(listOf(ProtocolEvent.Completed(null, null, StopReason.Stop)), events)
    }

    @Test
    fun lengthFinishReasonMapsToLength() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"content":"截断"},"finish_reason":"length"}]}"""
        )
        assertEquals(ProtocolEvent.Completed(null, null, StopReason.Length), events.lastOrNull())
    }

    @Test
    fun modelCarriedIntoCompleted() = runTest {
        val events = parse(
            """{"id":"c1","model":"deepseek-reasoner","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}"""
        )
        val completed = events.last() as ProtocolEvent.Completed
        assertEquals("deepseek-reasoner", completed.responseModel)
    }

    @Test
    fun toolCallStreamAssemblesArguments() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_1","type":"function","function":{"name":"get_weather","arguments":""}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"city\":\"北京\"}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}"""
        )
        assertEquals(
            listOf(
                ProtocolEvent.ToolCallStarted("call_1", "get_weather"),
                ProtocolEvent.ToolCallDelta("call_1", "get_weather", """{"city":"北京"}"""),
                ProtocolEvent.ToolCallReady("call_1", "get_weather", """{"city":"北京"}"""),
                ProtocolEvent.Completed(null, null, StopReason.ToolUse)
            ),
            events
        )
    }

    @Test
    fun parallelToolCallsKeepSeparateStateByIndex() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_a","function":{"name":"a","arguments":"{\"x\":"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":1,"id":"call_b","function":{"name":"b","arguments":"{\"y\":"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"function":{"arguments":"1}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":1,"function":{"arguments":"2}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}"""
        )
        assertEquals(
            listOf(
                ProtocolEvent.ToolCallStarted("call_a", "a"),
                ProtocolEvent.ToolCallDelta("call_a", "a", """{"x":"""),
                ProtocolEvent.ToolCallStarted("call_b", "b"),
                ProtocolEvent.ToolCallDelta("call_b", "b", """{"y":"""),
                ProtocolEvent.ToolCallDelta("call_a", "a", "1}"),
                ProtocolEvent.ToolCallDelta("call_b", "b", "2}"),
                ProtocolEvent.ToolCallReady("call_a", "a", """{"x":1}"""),
                ProtocolEvent.ToolCallReady("call_b", "b", """{"y":2}"""),
                ProtocolEvent.Completed(null, null, StopReason.ToolUse)
            ),
            events
        )
    }

    @Test
    fun geminiStopSettlesAccumulatedToolCallAndReportsToolUse() = runTest {
        // WHY: Gemini-compatible endpoints can finish tool turns with finish_reason=stop and omit delta index.
        val events = parse(
            """{"choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"extra_content":{"google":{"thought_signature":"sig-a"}},"function":{"arguments":"{\"name\":\"Calculator\"}","name":"open_app"},"id":"call_2209771","type":"function"}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"role":"assistant"},"finish_reason":"stop","index":0}]}"""
        )
        assertEquals(
            listOf(
                ProtocolEvent.ToolCallStarted("call_2209771", "open_app"),
                ProtocolEvent.ToolCallDelta(
                    "call_2209771",
                    "open_app",
                    """{"name":"Calculator"}"""
                ),
                ProtocolEvent.ToolCallReady(
                    "call_2209771",
                    "open_app",
                    """{"name":"Calculator"}""",
                    "sig-a"
                ),
                ProtocolEvent.Completed(null, null, StopReason.ToolUse)
            ),
            events
        )
    }

    @Test
    fun indexlessParallelToolCallsKeepSeparateSlotsById() = runTest {
        // WHY: indexless parallel tool calls are routed to slots by id.
        val events = parse(
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"id":"call_a","function":{"name":"a","arguments":"{\"x\":"}},{"id":"call_b","function":{"name":"b","arguments":"{\"y\":"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"id":"call_a","function":{"arguments":"1}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"id":"call_b","function":{"arguments":"2}"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}"""
        )
        assertEquals(
            listOf(
                ProtocolEvent.ToolCallStarted("call_a", "a"),
                ProtocolEvent.ToolCallDelta("call_a", "a", """{"x":"""),
                ProtocolEvent.ToolCallStarted("call_b", "b"),
                ProtocolEvent.ToolCallDelta("call_b", "b", """{"y":"""),
                ProtocolEvent.ToolCallDelta("call_a", "a", "1}"),
                ProtocolEvent.ToolCallDelta("call_b", "b", "2}"),
                ProtocolEvent.ToolCallReady("call_a", "a", """{"x":1}"""),
                ProtocolEvent.ToolCallReady("call_b", "b", """{"y":2}"""),
                ProtocolEvent.Completed(null, null, StopReason.ToolUse)
            ),
            events
        )
    }

    @Test
    fun truncatedToolCallIsSettledOnLength() = runTest {
        // WHY: truncated tool calls on length must still be emitted so the loop can pair a Failure ToolResult.
        val events = parse(
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"call_t","function":{"name":"t","arguments":"{\"q\":12"}}]},"finish_reason":null}]}""",
            """{"choices":[{"index":0,"delta":{},"finish_reason":"length"}]}"""
        )
        assertEquals(
            listOf(
                ProtocolEvent.ToolCallStarted("call_t", "t"),
                ProtocolEvent.ToolCallDelta("call_t", "t", """{"q":12"""),
                ProtocolEvent.ToolCallReady("call_t", "t", """{"q":12"""),
                ProtocolEvent.Completed(null, null, StopReason.Length)
            ),
            events
        )
    }

    @Test
    fun toolCallsWithNoFinishReasonIsError() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"tool_calls":[{"index":0,"id":"c","function":{"name":"t","arguments":"{}"}}]},"finish_reason":null}]}"""
        )
        assertTrue(events.last() is ProtocolEvent.Error)
    }

    @Test
    fun usageChunkCarriedIntoCompleted() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"content":"答"},"finish_reason":"stop"}]}""",
            """{"id":"c1","model":"deepseek-chat","choices":[],"usage":{"prompt_tokens":10,"completion_tokens":5}}"""
        )
        val completed = events.last() as ProtocolEvent.Completed
        assertEquals(Usage(10, 5, 0, 0, 0), completed.usage)
    }

    @Test
    fun usageParsesCacheAndReasoningTokens() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""",
            """{"choices":[],"usage":{"prompt_tokens":100,"completion_tokens":30,"prompt_tokens_details":{"cached_tokens":20,"cache_write_tokens":5},"completion_tokens_details":{"reasoning_tokens":10}}}"""
        )
        val completed = events.last() as ProtocolEvent.Completed
        assertEquals(Usage(75, 30, 20, 5, 10), completed.usage)
    }

    @Test
    fun nonJsonDataEmitsError() = runTest {
        val events = parse("not-json")
        assertTrue(events.single() is ProtocolEvent.Error)
    }

    @Test
    fun doneMarkerIgnored() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"content":"答"},"finish_reason":"stop"}]}""",
            "[DONE]"
        )
        assertEquals(
            listOf(
                ProtocolEvent.TextDelta("答"),
                ProtocolEvent.Completed(null, null, StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun unknownFinishReasonEmitsError() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{},"finish_reason":"content_filter"}]}"""
        )
        assertTrue(events.single() is ProtocolEvent.Error)
    }

    @Test
    fun streamWithoutFinishReasonEmitsError() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"content":"话没说完"}}]}"""
        )
        assertEquals(listOf(ProtocolEvent.TextDelta("话没说完")), events.dropLast(1))
        assertTrue(events.last() is ProtocolEvent.Error)
    }

    @Test
    fun errorChunkMidStreamEmitsErrorEvent() = runTest {
        val events = parse(
            """{"choices":[{"index":0,"delta":{"content":"已经开始输出"}}]}""",
            """{"error":{"message":"server overloaded","type":"server_error","code":503}}"""
        )
        assertEquals(ProtocolEvent.TextDelta("已经开始输出"), events.first())
        val last = events.last()
        assertTrue(last is ProtocolEvent.Error)
        assertTrue((last as ProtocolEvent.Error).cause.message?.contains("server overloaded") == true)
    }

    @Test
    fun keepAliveCommentLinesIgnored() = runTest {
        val events = protocol.parseStream(
            listOf(
                SseLine(null),
                SseLine("""data: {"choices":[{"index":0,"delta":{"content":"答"},"finish_reason":"stop"}]}"""),
                SseLine("")
            ).asFlow()
        ).toList()
        assertEquals(
            listOf(
                ProtocolEvent.TextDelta("答"),
                ProtocolEvent.Completed(null, null, StopReason.Stop)
            ),
            events
        )
    }

    private val openai = OpenAIChatCompletionProtocol(compat = OpenAIChatCompletionCompat())
    private val google = OpenAIChatCompletionProtocol(compat = GoogleOpenAiCompat())

    @Test
    fun openaiCompatUsesMaxCompletionTokensField() {
        val request = runBlocking { openai.buildRequest(snapshot(maxTokens = 1024), emptyList()) }
        val json = Json.parseToJsonElement(request.body!!).jsonObject
        assertEquals(1024, json["max_completion_tokens"]!!.jsonPrimitive.content.toInt())
        assertNull(json["max_tokens"])
    }

    @Test
    fun openaiReasoningDeltaEmitsThinking() = runTest {
        val events = openai.parseStream(
            sse(
                """{"choices":[{"index":0,"delta":{"reasoning":{"content":"推导"}},"finish_reason":null}]}""",
                """{"choices":[{"index":0,"delta":{"content":"回答"},"finish_reason":"stop"}]}"""
            )
        ).toList()
        assertEquals(
            listOf(
                ProtocolEvent.ThinkingDelta("推导"),
                ProtocolEvent.TextDelta("回答"),
                ProtocolEvent.Completed(null, null, StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun openaiAssistantThinkingConvertsToText() {
        // WHY: official OpenAI rejects reasoning_content, so thinking converts to text.
        val request = runBlocking {
            openai.buildRequest(
                snapshot(),
                listOf(assistant(listOf(ContentBlock.Thinking("推导"), ContentBlock.Text("答案"))))
            )
        }
        val msg = messagesOf(request).single()
        assertEquals("assistant", msg["role"]!!.jsonPrimitive.content)
        assertEquals("推导\n答案", msg["content"]!!.jsonPrimitive.content)
        assertNull(msg["reasoning_content"])
    }

    @Test
    fun openaiAssistantWithoutReasoningFieldWhenNoThinking() {
        val request = runBlocking {
            openai.buildRequest(snapshot(), listOf(assistant(listOf(ContentBlock.Text("答案")))))
        }
        val msg = messagesOf(request).single()
        assertEquals("答案", msg["content"]!!.jsonPrimitive.content)
        assertNull(msg["reasoning_content"])
    }

    private fun firstToolCallOf(request: HttpRequest): JsonObject =
        messagesOf(request).single()["tool_calls"]!!.jsonArray[0].jsonObject

    @Test
    fun googleCompatReplaysThoughtSignatureOnAssistantToolCall() = runBlocking {
        // WHY: Gemini 3 requires thought_signature on replayed assistant tool_calls or subsequent turns fail with 400.
        val request = google.buildRequest(
            snapshot(),
            listOf(
                assistant(
                    listOf(
                        ContentBlock.ToolCall(
                            "call_1",
                            "get_weather",
                            """{"city":"北京"}""",
                            "sig-a"
                        )
                    )
                )
            )
        )
        assertEquals(
            "sig-a",
            firstToolCallOf(request)["extra_content"]!!.jsonObject["google"]!!
                .jsonObject["thought_signature"]!!.jsonPrimitive.content
        )
    }

    @Test
    fun nonGoogleCompatDoesNotWriteExtraContent() = runBlocking {
        // WHY: non-Google providers reject unknown extra_content fields during cross-provider replay.
        val request = openai.buildRequest(
            snapshot(),
            listOf(
                assistant(
                    listOf(
                        ContentBlock.ToolCall(
                            "call_1",
                            "get_weather",
                            """{"city":"北京"}""",
                            "sig-a"
                        )
                    )
                )
            )
        )
        assertNull(firstToolCallOf(request)["extra_content"])
    }

    @Test
    fun googleCompatOmitsExtraContentWhenSignatureAbsent() = runBlocking {
        val request = google.buildRequest(
            snapshot(),
            listOf(
                assistant(
                    listOf(
                        ContentBlock.ToolCall("call_1", "get_weather", """{"city":"北京"}""")
                    )
                )
            )
        )
        assertNull(firstToolCallOf(request)["extra_content"])
    }

    private fun loaderOf(vararg missing: String) = ImageLoader { path ->
        if (path in missing) null else path.encodeToByteArray()
    }

    @Test
    fun toolResultEncodesAllImagesInOneUserMessage() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf()),
            listOf(
                toolResult(
                    "call_1",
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
        val messages = messagesOf(request)
        assertEquals(2, messages.size)
        assertEquals("tool", messages[0]["role"]!!.jsonPrimitive.content)
        assertEquals("two shots", messages[0]["content"]!!.jsonPrimitive.content)
        val parts = messages[1]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, parts.size)
        assertEquals("image_url", parts[1]["type"]!!.jsonPrimitive.content)
        assertEquals("image_url", parts[2]["type"]!!.jsonPrimitive.content)
        assertTrue(
            parts[1]["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content
                .startsWith("data:image/png;base64,")
        )
    }

    @Test
    fun toolResultImageLoadFailureBecomesToolTextNote() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf("/gone.png")),
            listOf(
                toolResult(
                    "call_1",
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
        val messages = messagesOf(request)
        val parts = messages[1]["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, parts.size)
        assertTrue(
            messages[0]["content"]!!.jsonPrimitive.content.contains("[image omitted")
        )
    }

    @Test
    fun parallelToolResultsEmitTrailingUserImageAfterAllToolMessages() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf()),
            listOf(
                assistant(
                    listOf(
                        ContentBlock.ToolCall("c1", "screen_operation", "{}"),
                        ContentBlock.ToolCall("c2", "screenshot", "{}"),
                        ContentBlock.ToolCall("c3", "shell", "{}")
                    )
                ),
                toolResult("c1", ToolCallOutcome.Success("ok")),
                toolResult(
                    "c2",
                    ToolCallOutcome.Success(
                        "captured",
                        images = listOf(ContentBlock.Image("/shot.jpg", "image/jpeg"))
                    )
                ),
                toolResult("c3", ToolCallOutcome.Success("done"))
            )
        )
        val messages = messagesOf(request)
        assertEquals(
            listOf("assistant", "tool", "tool", "tool", "user"),
            messages.map { it["role"]!!.jsonPrimitive.content }
        )
        assertEquals(
            listOf("c1", "c2", "c3"),
            messages.subList(1, 4).map { it["tool_call_id"]!!.jsonPrimitive.content }
        )
        assertEquals(2, messages.last()["content"]!!.jsonArray.size)
    }

    @Test
    fun userMessageEncodesAllImagesInContentArray() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf()),
            listOf(
                userBlocks(
                    ContentBlock.Text("see these"),
                    ContentBlock.Image("/a.png", "image/png"),
                    ContentBlock.Image("/b.png", "image/png"),
                )
            )
        )
        val parts = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, parts.size)
        assertEquals("text", parts[0]["type"]!!.jsonPrimitive.content)
        assertEquals("see these", parts[0]["text"]!!.jsonPrimitive.content)
        assertEquals("image_url", parts[1]["type"]!!.jsonPrimitive.content)
        assertEquals("image_url", parts[2]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun userMessageAllImagesFailedKeepsPlainTextWithNote() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf("/gone.png")),
            listOf(
                userBlocks(
                    ContentBlock.Text("look"),
                    ContentBlock.Image("/gone.png", "image/png"),
                )
            )
        )
        val parts = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, parts.size)
        assertEquals("text", parts[0]["type"]!!.jsonPrimitive.content)
        assertEquals("look", parts[0]["text"]!!.jsonPrimitive.content)
        assertTrue(parts[1]["text"]!!.jsonPrimitive.content.contains("[image omitted"))
    }

    @Test
    fun userMessageImagesOnlyHasNoTextPart() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(supportsImages = true, imageLoader = loaderOf()),
            listOf(userBlocks(ContentBlock.Image("/a.png", "image/png")))
        )
        val parts = messagesOf(request).single()["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(1, parts.size)
        assertEquals("image_url", parts[0]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun thinkingLevelOmittedByDefault() = runBlocking {
        val request = protocol.buildRequest(snapshot(), emptyList())
        assertTrue(body(request)["reasoning_effort"] == null)
    }

    @Test
    fun thinkingLevelSentAsReasoningEffort() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(thinkingLevel = ThinkingLevel.HIGH),
            emptyList()
        )
        assertEquals("high", body(request)["reasoning_effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun thinkingLevelOffSentAsNone() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(thinkingLevel = ThinkingLevel.OFF),
            emptyList()
        )
        assertEquals("none", body(request)["reasoning_effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun customHeadersOverrideBuiltInAuthorizationCaseInsensitively() = runBlocking {
        val request = protocol.buildRequest(
            snapshot(
                apiKey = "sk-builtin",
                headers = mapOf(
                    "authorization" to "Bearer custom-override",
                    "x-opencode-session" to "sess-1"
                )
            ),
            emptyList()
        )
        assertEquals(
            mapOf(
                "authorization" to "Bearer custom-override",
                "x-opencode-session" to "sess-1"
            ),
            request.headers
        )
    }

    @Test
    fun reasoningDeltaEmitsOnlyFirstFieldWhenDuplicated() = runTest {
        val events = openai.parseStream(
            sse(
                """{"choices":[{"index":0,"delta":{"reasoning_content":"想","reasoning":"想"},"finish_reason":null}]}""",
                """{"choices":[{"index":0,"delta":{"content":"答"},"finish_reason":"stop"}]}"""
            )
        ).toList()
        assertEquals(
            listOf(
                ProtocolEvent.ThinkingDelta("想"),
                ProtocolEvent.TextDelta("答"),
                ProtocolEvent.Completed(null, null, StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun reasoningDetailsMergeSummaryAndKeepEncryptedDiscrete() = runTest {
        val events = openai.parseStream(
            sse(
                """{"choices":[{"index":0,"delta":{"reasoning":"A","reasoning_details":[{"type":"reasoning.summary","index":0,"summary":"A"}]},"finish_reason":null}]}""",
                """{"choices":[{"index":0,"delta":{"reasoning":"B","reasoning_details":[{"type":"reasoning.summary","index":0,"summary":"B"}]},"finish_reason":null}]}""",
                """{"choices":[{"index":0,"delta":{"reasoning_details":[{"type":"reasoning.encrypted","data":"enc_1"}]},"finish_reason":null}]}""",
                """{"choices":[{"index":0,"delta":{"content":"答"},"finish_reason":"stop"}]}"""
            )
        ).toList()
        val payload = events.filterIsInstance<ProtocolEvent.ThinkingOpaquePayload>().single().payload
        val items = Json.parseToJsonElement(payload.removePrefix("openai-chat:reasoning_details:v1:")).jsonArray
        assertEquals(2, items.size)
        assertEquals("AB", items[0].jsonObject["summary"]!!.jsonPrimitive.content)
        assertEquals("enc_1", items[1].jsonObject["data"]!!.jsonPrimitive.content)
    }

    @Test
    fun reasoningDetailsMergeOverwritesJsonNullFieldsWhenLaterChunkPopulatesThem() = runTest {
        val events = openai.parseStream(
            sse(
                """{"choices":[{"index":0,"delta":{"reasoning":"A","reasoning_details":[{"type":"reasoning.text","index":null,"text":"A","signature":null}]},"finish_reason":null}]}""",
                """{"choices":[{"index":0,"delta":{"reasoning":"B","reasoning_details":[{"type":"reasoning.text","index":0,"text":"B","signature":"sig_1"}]},"finish_reason":null}]}""",
                """{"choices":[{"index":0,"delta":{"content":"答"},"finish_reason":"stop"}]}"""
            )
        ).toList()
        val payload = events.filterIsInstance<ProtocolEvent.ThinkingOpaquePayload>().single().payload
        val item = Json.parseToJsonElement(payload.removePrefix("openai-chat:reasoning_details:v1:")).jsonArray.single().jsonObject
        assertEquals("AB", item["text"]!!.jsonPrimitive.content)
        assertEquals("sig_1", item["signature"]!!.jsonPrimitive.content)
        assertEquals(0, item["index"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun reasoningDetailsReplayOmitsThinkingFromAssistantContent() = runBlocking {
        val payload =
            """openai-chat:reasoning_details:v1:[{"type":"reasoning.summary","summary":"摘要"},{"type":"reasoning.encrypted","data":"enc_1"}]"""
        val request = openai.buildRequest(
            snapshot(),
            listOf(
                assistant(
                    listOf(
                        ContentBlock.Thinking("摘要", opaquePayload = payload),
                        ContentBlock.Text("答案")
                    )
                )
            )
        )
        val msg = messagesOf(request).single()
        assertEquals("答案", msg["content"]!!.jsonPrimitive.content)
        assertEquals(2, msg["reasoning_details"]!!.jsonArray.size)
    }
}
