// WHY: 保护：订阅与 API Key 共用 Responses 时的请求参数、授权边界与流式事件处理。
package com.niki914.okia.protocol

import com.niki914.okia.util.runCatchingCancellable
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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAIResponsesProtocolTest {

    private val protocol = OpenAIResponsesProtocol()
    private val codec = Json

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
        endpoint: String = "https://api.deepseek.com/responses",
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

    private fun textTurnStream(text: String): List<Pair<String, String>> = listOf(
        ev(
            "response.created",
            """{"type":"response.created","response":{"id":"r1","status":"in_progress"}}"""
        ),
        ev(
            "response.output_item.added",
            """{"type":"response.output_item.added","item":{"type":"message","id":"m1","role":"assistant","content":[]},"output_index":0}"""
        ),
        ev(
            "response.content_part.added",
            """{"type":"response.content_part.added","content_index":0,"part":{"type":"output_text","text":""}}"""
        ),
        ev(
            "response.output_text.delta",
            """{"type":"response.output_text.delta","delta":"$text"}"""
        ),
        ev(
            "response.output_item.done",
            """{"type":"response.output_item.done","item":{"type":"message","id":"m1","status":"completed","content":[{"type":"output_text","text":"$text"}]},"output_index":0}"""
        ),
        ev(
            "response.completed",
            """{"type":"response.completed","response":{"id":"r1","status":"completed","model":"deepseek-v4-flash","output":[{"type":"message","content":[{"type":"output_text","text":"$text"}]}],"usage":{"input_tokens":10,"output_tokens":5,"total_tokens":15}}}"""
        )
    )

    @Test
    fun subscriptionUsesFreshCredentialsAndStatelessStreamingAfterCodecReplacement() = runTest {
        var counter = 0
        val plan = OpenAIResponsesProtocol(chatGptToken = { "token-" + ++counter }).withCodec(Json)
        val config = snapshot(endpoint = "https://api.openai.com/v1/responses", apiKey = "")
        val first = body(plan.buildRequest(config, listOf(user("hello"))))
        assertEquals("false", first["store"]?.toString())
        assertTrue(first["stream"].toString() == "true" && "temperature" !in first && "max_output_tokens" !in first)
        assertEquals("Bearer token-2", plan.buildRequest(config, listOf(user("again"))).headers["Authorization"])
    }

    @Test
    fun subscriptionRejectsRelayAndHeaderOverrideBeforeResolvingToken() = runTest {
        var calls = 0
        val plan = OpenAIResponsesProtocol(chatGptToken = { calls++; "fixture" })
        val wrongHost = snapshot(apiKey = "")
        val injected = snapshot(endpoint = "https://api.openai.com/v1/responses", apiKey = "",
            headers = mapOf("authorization" to "injected"))
        for (config in listOf(wrongHost, injected)) {
            val result = runCatchingCancellable { plan.buildRequest(config, listOf(user("hello"))) }
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        }
        assertEquals(0, calls)
    }

    @Test
    fun requestShellCarriesEndpointAndBearer() {
        val request =
            runBlocking { protocol.buildRequest(snapshot(apiKey = "sk-abc"), emptyList()) }
        assertEquals("https://api.deepseek.com/responses", request.url)
        assertEquals("POST", request.method)
        assertEquals("Bearer sk-abc", request.headers["Authorization"])
    }

    @Test
    fun requestBodyCarriesResponsesFields() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(
                    model = "deepseek-v4-flash",
                    maxTokens = 512,
                    temperature = 0.3f,
                    systemPrompt = "你简短"
                ),
                listOf(user("你好"))
            )
        }
        val json = body(request)
        assertEquals("deepseek-v4-flash", json["model"]!!.jsonPrimitive.content)
        assertEquals(512, json["max_output_tokens"]!!.jsonPrimitive.content.toInt())
        assertEquals("0.3", json["temperature"]!!.jsonPrimitive.content)
        assertEquals(true, json["stream"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("你简短", json["instructions"]!!.jsonPrimitive.content)
    }

    @Test
    fun inputMapsUserAndAssistantAndToolRoundtrip() {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    user("你好"),
                    assistant(listOf(ContentBlock.Text("收到"))),
                    assistant(
                        listOf(
                            ContentBlock.ToolCall(
                                "call_1",
                                "get_weather",
                                """{"city":"北京"}"""
                            )
                        )
                    ),
                    toolResult("call_1", ToolCallOutcome.Success("""{"temp":26}"""))
                )
            )
        }
        val input = body(request)["input"]!!.jsonArray.map { it.jsonObject }
        assertEquals(
            listOf("user", "assistant", "function_call", "function_call_output"),
            input.map {
                it["type"]?.jsonPrimitive?.contentOrNull ?: it["role"]!!.jsonPrimitive.content
            }
        )
        val call = input[2]
        assertEquals("call_1", call["call_id"]!!.jsonPrimitive.content)
        assertEquals("get_weather", call["name"]!!.jsonPrimitive.content)
        assertEquals("""{"city":"北京"}""", call["arguments"]!!.jsonPrimitive.content)
        val output = input[3]
        assertEquals("call_1", output["call_id"]!!.jsonPrimitive.content)
        assertEquals("""{"temp":26}""", output["output"]!!.jsonPrimitive.content)
    }

    @Test
    fun thinkingConvertsToTextOnReplay() {
        // WHY: plain thinking without an opaque payload cannot be replayed as encrypted reasoning, so it converts to text.
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(assistant(listOf(ContentBlock.Thinking("推导"), ContentBlock.Text("答案"))))
            )
        }
        val input = body(request)["input"]!!.jsonArray
        assertEquals(1, input.size)
        assertEquals("assistant", input[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("推导\n答案", input[0].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun toolsSerializeAsResponsesFunctions() {
        val tool = ToolDescriptor(
            name = "get_weather",
            description = "查询天气",
            inputSchemaJson = """{"type":"object","properties":{"city":{"type":"string"}}}""",
            kind = ToolKind.Local
        )
        val request =
            runBlocking { protocol.buildRequest(snapshot(tools = listOf(tool)), emptyList()) }
        val t = body(request)["tools"]!!.jsonArray[0].jsonObject
        assertEquals("function", t["type"]!!.jsonPrimitive.content)
        assertEquals("get_weather", t["name"]!!.jsonPrimitive.content)
        assertEquals("object", t["parameters"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun toolsOmittedWhenEmpty() {
        val request = runBlocking { protocol.buildRequest(snapshot(), emptyList()) }
        assertNull(body(request)["tools"])
    }

    @Test
    fun textTurnEmitsDeltasAndCompletedStop() = runTest {
        val events = parse(*textTurnStream("你好").toTypedArray())
        assertEquals(
            listOf(
                ProtocolEvent.TextDelta("你好"),
                ProtocolEvent.Completed(Usage(10, 5, 0, 0, 0), "deepseek-v4-flash", StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun reasoningDeltaEmitsThinkingDelta() = runTest {
        // WHY: DeepSeek emits response.reasoning_text.delta while official OpenAI emits response.reasoning_summary_text.delta.
        val events = parse(
            ev(
                "response.reasoning_text.delta",
                """{"type":"response.reasoning_text.delta","delta":"想"}"""
            ),
            ev(
                "response.reasoning_text.delta",
                """{"type":"response.reasoning_text.delta","delta":"考"}"""
            ),
            *textTurnStream("答").toTypedArray()
        )
        assertEquals(
            listOf(
                ProtocolEvent.ThinkingDelta("想"),
                ProtocolEvent.ThinkingDelta("考"),
                ProtocolEvent.TextDelta("答"),
                ProtocolEvent.Completed(Usage(10, 5, 0, 0, 0), "deepseek-v4-flash", StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun reasoningSummaryDeltaEmitsThinkingDelta() = runTest {
        val events = parse(
            ev(
                "response.reasoning_summary_text.delta",
                """{"type":"response.reasoning_summary_text.delta","delta":"摘要"}"""
            ),
            *textTurnStream("答").toTypedArray()
        )
        assertEquals(
            listOf(
                ProtocolEvent.ThinkingDelta("摘要"),
                ProtocolEvent.TextDelta("答"),
                ProtocolEvent.Completed(Usage(10, 5, 0, 0, 0), "deepseek-v4-flash", StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun toolCallRoundtripAssemblesArguments() = runTest {
        val events = parse(
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"function_call","id":"itm_1","call_id":"call_1","name":"get_weather","arguments":""},"output_index":0}"""
            ),
            ev(
                "response.function_call_arguments.delta",
                """{"type":"response.function_call_arguments.delta","item_id":"itm_1","delta":"{\"city\":"}"""
            ),
            ev(
                "response.function_call_arguments.delta",
                """{"type":"response.function_call_arguments.delta","item_id":"itm_1","delta":"\"北京\"}"}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":{"type":"function_call","id":"itm_1","call_id":"call_1","name":"get_weather","arguments":"{\"city\":\"北京\"}"},"output_index":0}"""
            ),
            ev(
                "response.completed",
                """{"type":"response.completed","response":{"id":"r1","status":"completed","model":"deepseek-v4-flash","output":[{"type":"function_call","call_id":"call_1","name":"get_weather","arguments":"{\"city\":\"北京\"}"}]}}"""
            )
        )
        assertEquals(
            listOf(
                ProtocolEvent.ToolCallStarted("call_1", "get_weather"),
                ProtocolEvent.ToolCallDelta("call_1", "", """{"city":"""),
                ProtocolEvent.ToolCallDelta("call_1", "", """"北京"}"""),
                ProtocolEvent.ToolCallReady("call_1", "get_weather", """{"city":"北京"}"""),
                ProtocolEvent.Completed(null, "deepseek-v4-flash", StopReason.ToolUse)
            ),
            events
        )
    }

    @Test
    fun toolCallWithoutDeltasFillsArgumentsFromDone() = runTest {
        // WHY: providers that omit arguments deltas send full arguments in output_item.done, so parseStream must synthesize a Delta.
        val events = parse(
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"function_call","id":"itm_1","call_id":"call_1","name":"t","arguments":""},"output_index":0}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":{"type":"function_call","id":"itm_1","call_id":"call_1","name":"t","arguments":"{\"x\":1}"},"output_index":0}"""
            ),
            ev(
                "response.completed",
                """{"type":"response.completed","response":{"id":"r1","status":"completed","output":[{"type":"function_call"}]}}"""
            )
        )
        assertEquals(
            listOf(
                ProtocolEvent.ToolCallStarted("call_1", "t"),
                ProtocolEvent.ToolCallDelta("call_1", "", """{"x":1}"""),
                ProtocolEvent.ToolCallReady("call_1", "t", """{"x":1}"""),
                ProtocolEvent.Completed(null, null, StopReason.ToolUse)
            ),
            events
        )
    }

    @Test
    fun incompleteMaxOutputMapsToLength() = runTest {
        val events = parse(
            ev(
                "response.completed",
                """{"type":"response.completed","response":{"id":"r1","status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"model":"m","usage":{"input_tokens":3,"output_tokens":9}}}"""
            )
        )
        assertEquals(
            ProtocolEvent.Completed(Usage(3, 9, 0, 0, 0), "m", StopReason.Length),
            events.lastOrNull()
        )
    }

    @Test
    fun responseIncompleteEventMapsToLength() = runTest {
        // WHY: response.incomplete is a distinct terminal event rather than a status variant on response.completed.
        val events = parse(
            ev(
                "response.incomplete",
                """{"type":"response.incomplete","response":{"id":"r1","status":"incomplete","incomplete_details":{"reason":"max_tokens"},"model":"m","usage":{"input_tokens":3,"output_tokens":9}}}"""
            )
        )
        assertEquals(
            ProtocolEvent.Completed(Usage(3, 9, 0, 0, 0), "m", StopReason.Length),
            events.lastOrNull()
        )
    }

    @Test
    fun reasoningItemReplayedLosslesslyFromOpaquePayload() = runTest {
        // WHY: encrypted reasoning items must be replayed verbatim as separate input items without duplicating their text into message content.
        val reasoningItem =
            """{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"摘要"}],"content":[{"type":"reasoning_text","text":"推导"}],"encrypted_content":"U2FsdGVkX1=="}"""
        val payload = "openai-responses:reasoning:v1:" + """{"items":[$reasoningItem]}"""
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    assistant(
                        listOf(
                            ContentBlock.Thinking("推导", opaquePayload = payload),
                            ContentBlock.Text("答案")
                        )
                    )
                )
            )
        }
        val input = body(request)["input"]!!.jsonArray
        assertEquals(2, input.size)
        assertEquals("reasoning", input[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("rs_1", input[0].jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(
            "U2FsdGVkX1==",
            input[0].jsonObject["encrypted_content"]!!.jsonPrimitive.content
        )
        assertEquals("答案", input[1].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun unknownOpaquePayloadPrefixFallsBackToPlainText() = runTest {
        val request = runBlocking {
            protocol.buildRequest(
                snapshot(),
                listOf(
                    assistant(
                        listOf(
                            ContentBlock.Thinking(
                                "推导",
                                opaquePayload = "other-provider:v9:whatever"
                            ),
                            ContentBlock.Text("答案")
                        )
                    )
                )
            )
        }
        val input = body(request)["input"]!!.jsonArray
        assertEquals(1, input.size)
        assertEquals("推导\n答案", input[0].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun reasoningItemCapturedAsOpaquePayloadEnvelope() = runTest {
        // WHY: reasoning items are buffered until the next non-reasoning item so they emit as one opaque envelope before text deltas.
        val reasoningItem =
            """{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"摘要"}],"content":[{"type":"reasoning_text","text":"推导"}],"encrypted_content":"U2FsdGVkX1=="}"""
        val events = parse(
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"reasoning","id":"rs_1","summary":[],"content":[]},"output_index":0}"""
            ),
            ev(
                "response.reasoning_text.delta",
                """{"type":"response.reasoning_text.delta","delta":"推导"}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":$reasoningItem,"output_index":0}"""
            ),
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"message","id":"m1","role":"assistant","content":[]},"output_index":1}"""
            ),
            ev(
                "response.output_text.delta",
                """{"type":"response.output_text.delta","delta":"答案"}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":{"type":"message","id":"m1","status":"completed","content":[{"type":"output_text","text":"答案"}]},"output_index":1}"""
            ),
            ev(
                "response.completed",
                """{"type":"response.completed","response":{"id":"r1","status":"completed","model":"m","usage":{"input_tokens":3,"output_tokens":9}}}"""
            )
        )
        assertEquals(
            listOf(
                ProtocolEvent.ThinkingDelta("推导"),
                ProtocolEvent.ThinkingOpaquePayload(
                    "openai-responses:reasoning:v1:" + """{"items":[$reasoningItem]}"""
                ),
                ProtocolEvent.TextDelta("答案"),
                ProtocolEvent.Completed(Usage(3, 9, 0, 0, 0), "m", StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun reasoningItemWithoutTextStillCaptured() = runTest {
        // WHY: payload-only reasoning responses emit no text deltas yet must still emit the opaque envelope.
        val reasoningItem =
            """{"type":"reasoning","id":"rs_1","summary":[],"content":[],"encrypted_content":"U2FsdGVkX1=="}"""
        val events = parse(
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"reasoning","id":"rs_1"},"output_index":0}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":$reasoningItem,"output_index":0}"""
            ),
            ev(
                "response.completed",
                """{"type":"response.completed","response":{"id":"r1","status":"completed","model":"m","usage":{"input_tokens":3,"output_tokens":9}}}"""
            )
        )
        assertEquals(
            listOf(
                ProtocolEvent.ThinkingOpaquePayload(
                    "openai-responses:reasoning:v1:" + """{"items":[$reasoningItem]}"""
                ),
                ProtocolEvent.Completed(Usage(3, 9, 0, 0, 0), "m", StopReason.Stop)
            ),
            events
        )
    }

    @Test
    fun incompleteEventFlushesReasoningEnvelopeBeforeLength() = runTest {
        // WHY: response.incomplete is terminal with no trailing response.completed, so buffered reasoning items must flush before Length.
        val reasoningItem =
            """{"type":"reasoning","id":"rs_1","summary":[],"content":[],"encrypted_content":"U2FsdGVkX1=="}"""
        val events = parse(
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"reasoning","id":"rs_1"},"output_index":0}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":$reasoningItem,"output_index":0}"""
            ),
            ev(
                "response.incomplete",
                """{"type":"response.incomplete","response":{"id":"r1","status":"incomplete","incomplete_details":{"reason":"max_tokens"},"model":"m","usage":{"input_tokens":3,"output_tokens":9}}}"""
            )
        )
        assertEquals(
            ProtocolEvent.ThinkingOpaquePayload(
                "openai-responses:reasoning:v1:" + """{"items":[$reasoningItem]}"""
            ),
            events.first()
        )
        assertEquals(
            ProtocolEvent.Completed(Usage(3, 9, 0, 0, 0), "m", StopReason.Length),
            events.last()
        )
    }

    @Test
    fun multipleReasoningItemsKeptInOneEnvelope() = runTest {
        // WHY: multiple reasoning items must all be preserved in one array envelope rather than overwriting.
        val item1 =
            """{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"一"}],"content":[],"encrypted_content":"U2FsdGVkXzE="}"""
        val item2 =
            """{"type":"reasoning","id":"rs_2","summary":[{"type":"summary_text","text":"二"}],"content":[],"encrypted_content":"U2FsdGVkXzI="}"""
        val events = parse(
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"reasoning","id":"rs_1"},"output_index":0}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":$item1,"output_index":0}"""
            ),
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"reasoning","id":"rs_2"},"output_index":1}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":$item2,"output_index":1}"""
            ),
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"message","id":"m1"},"output_index":2}"""
            ),
            ev(
                "response.output_text.delta",
                """{"type":"response.output_text.delta","delta":"答"}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":{"type":"message","id":"m1"},"output_index":2}"""
            ),
            ev(
                "response.completed",
                """{"type":"response.completed","response":{"id":"r1","status":"completed","model":"m","usage":{"input_tokens":3,"output_tokens":9}}}"""
            )
        )
        val payload = events.filterIsInstance<ProtocolEvent.ThinkingOpaquePayload>().single()
        assertEquals(
            "openai-responses:reasoning:v1:" + """{"items":[$item1,$item2]}""",
            payload.payload
        )
    }

    @Test
    fun usageParsesCachedAndReasoningTokens() = runTest {
        val events = parse(
            ev(
                "response.completed",
                """{"type":"response.completed","response":{"id":"r1","status":"completed","usage":{"input_tokens":100,"input_tokens_details":{"cached_tokens":20},"output_tokens":30,"output_tokens_details":{"reasoning_tokens":10}}}}"""
            )
        )
        assertEquals(Usage(80, 30, 20, 0, 10), (events.last() as ProtocolEvent.Completed).usage)
    }

    @Test
    fun responseFailedEmitsError() = runTest {
        val events = parse(
            ev(
                "response.failed",
                """{"type":"response.failed","response":{"id":"r1","status":"failed","error":{"message":"boom"}}}"""
            )
        )
        assertTrue(events.single() is ProtocolEvent.Error)
    }

    @Test
    fun streamEndWithoutCompletedEmitsError() = runTest {
        val events = parse(
            ev(
                "response.output_text.delta",
                """{"type":"response.output_text.delta","delta":"话没说完"}"""
            )
        )
        assertEquals(listOf(ProtocolEvent.TextDelta("话没说完")), events.dropLast(1))
        assertTrue(events.last() is ProtocolEvent.Error)
    }

    @Test
    fun nonJsonDataEmitsError() = runTest {
        val events = protocol.parseStream(
            listOf(
                SseLine("event: response.completed"),
                SseLine("data: not-json"),
                SseLine("")
            ).asFlow()
        ).toList()
        assertTrue(events.single() is ProtocolEvent.Error)
    }

    @Test
    fun unknownEventsIgnored() = runTest {
        val events = parse(
            ev(
                "response.in_progress",
                """{"type":"response.in_progress","response":{"id":"r1"}}"""
            ),
            ev("response.content_part.done", """{"type":"response.content_part.done"}"""),
            ev("response.output_text.done", """{"type":"response.output_text.done"}"""),
            *textTurnStream("好").toTypedArray()
        )
        assertEquals(
            listOf(
                ProtocolEvent.TextDelta("好"),
                ProtocolEvent.Completed(Usage(10, 5, 0, 0, 0), "deepseek-v4-flash", StopReason.Stop)
            ),
            events
        )
    }

    private fun loaderOf(vararg missing: String) = ImageLoader { path ->
        if (path in missing) null else path.toByteArray()
    }

    @Test
    fun toolResultEncodesAllImagesAsInputImageParts() = runBlocking {
        val snapshot = snapshot().copy(
            supportsImages = true,
            imageLoader = loaderOf()
        )
        val request = protocol.buildRequest(
            snapshot,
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
        val item = body(request)["input"]!!.jsonArray.single().jsonObject
        assertEquals("function_call_output", item["type"]!!.jsonPrimitive.content)
        val output = item["output"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, output.size)
        assertEquals("input_text", output[0]["type"]!!.jsonPrimitive.content)
        assertEquals("two shots", output[0]["text"]!!.jsonPrimitive.content)
        assertEquals("input_image", output[1]["type"]!!.jsonPrimitive.content)
        assertEquals("input_image", output[2]["type"]!!.jsonPrimitive.content)
        assertTrue(output[1]["image_url"]!!.jsonPrimitive.content.startsWith("data:image/png;base64,"))
    }

    @Test
    fun toolResultImageLoadFailureBecomesTextNote() = runBlocking {
        val snapshot = snapshot().copy(
            supportsImages = true,
            imageLoader = loaderOf("/gone.png")
        )
        val request = protocol.buildRequest(
            snapshot,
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
        val item = body(request)["input"]!!.jsonArray.single().jsonObject
        val output = item["output"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, output.size)
        val text = output[0]["text"]!!.jsonPrimitive.content
        assertTrue(text.contains("[image omitted"))
        assertEquals("input_image", output[1]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun userMessageEncodesAllImagesAsInputImageParts() = runBlocking {
        val snapshot = snapshot().copy(supportsImages = true, imageLoader = loaderOf())
        val request = protocol.buildRequest(
            snapshot,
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
        val item = body(request)["input"]!!.jsonArray.single().jsonObject
        assertEquals("user", item["role"]!!.jsonPrimitive.content)
        val content = item["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, content.size)
        assertEquals("input_text", content[0]["type"]!!.jsonPrimitive.content)
        assertEquals("see these", content[0]["text"]!!.jsonPrimitive.content)
        assertEquals("input_image", content[1]["type"]!!.jsonPrimitive.content)
        assertEquals("input_image", content[2]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun userMessageImagesOnlyOmitsTextPart() = runBlocking {
        val snapshot = snapshot().copy(supportsImages = true, imageLoader = loaderOf())
        val request = protocol.buildRequest(
            snapshot,
            listOf(Message.User(listOf(ContentBlock.Image("/a.png", "image/png"))))
        )
        val item = body(request)["input"]!!.jsonArray.single().jsonObject
        val content = item["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(1, content.size)
        assertEquals("input_image", content[0]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun userMessageImageLoadFailureKeepsTextAndNotes() = runBlocking {
        val snapshot = snapshot().copy(supportsImages = true, imageLoader = loaderOf("/gone.png"))
        val request = protocol.buildRequest(
            snapshot,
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
        val item = body(request)["input"]!!.jsonArray.single().jsonObject
        val content = item["content"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, content.size)
        assertEquals("input_text", content[0]["type"]!!.jsonPrimitive.content)
        val text = content[0]["text"]!!.jsonPrimitive.content
        assertTrue(text.contains("look"))
        assertTrue(text.contains("[image omitted"))
        assertEquals("input_image", content[1]["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun userMessageImagesWithoutSupportDegradesToNotes() = runBlocking {
        val snapshot = snapshot().copy(supportsImages = false)
        val request = protocol.buildRequest(
            snapshot,
            listOf(
                Message.User(
                    listOf(
                        ContentBlock.Text("look"),
                        ContentBlock.Image("/a.png", "image/png"),
                    )
                )
            )
        )
        val item = body(request)["input"]!!.jsonArray.single().jsonObject
        val content = item["content"]!!.jsonPrimitive.content
        assertTrue(content.contains("look"))
        assertTrue(content.contains("[image omitted"))
    }

    @Test
    fun thinkingLevelOmittedByDefault() = runBlocking {
        val request = protocol.buildRequest(snapshot(), emptyList())
        assertTrue(body(request)["reasoning"] == null)
    }

    @Test
    fun thinkingLevelSentAsReasoningEffort() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(thinkingLevel = ThinkingLevel.MEDIUM),
            emptyList()
        )
        val reasoning = body(request)["reasoning"]!!.jsonObject
        assertEquals("medium", reasoning["effort"]!!.jsonPrimitive.content)
    }

    @Test
    fun thinkingLevelOffSentAsNone() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(thinkingLevel = ThinkingLevel.OFF),
            emptyList()
        )
        val reasoning = body(request)["reasoning"]!!.jsonObject
        assertEquals("none", reasoning["effort"]!!.jsonPrimitive.content)
        assertNull(reasoning["summary"])
        assertNull(body(request)["include"])
    }

    @Test
    fun activeThinkingLevelIncludesEncryptedReasoningContent() = runBlocking {
        val request = protocol.buildRequest(
            snapshot().copy(thinkingLevel = ThinkingLevel.HIGH),
            emptyList()
        )
        val include = body(request)["include"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("reasoning.encrypted_content"), include)
        assertEquals("auto", body(request)["reasoning"]!!.jsonObject["summary"]!!.jsonPrimitive.content)
    }

    @Test
    fun reasoningSummaryPartDoneInsertsParagraphSeparator() = runTest {
        val events = parse(
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"reasoning","id":"rs_1"},"output_index":0}"""
            ),
            ev(
                "response.reasoning_summary_text.delta",
                """{"type":"response.reasoning_summary_text.delta","delta":"段一"}"""
            ),
            ev(
                "response.reasoning_summary_part.done",
                """{"type":"response.reasoning_summary_part.done","part":{"type":"summary_text","text":"段一"}}"""
            ),
            ev(
                "response.reasoning_summary_text.delta",
                """{"type":"response.reasoning_summary_text.delta","delta":"段二"}"""
            ),
            *textTurnStream("答").toTypedArray()
        )
        assertEquals(
            listOf("段一", "\n\n", "段二"),
            events.filterIsInstance<ProtocolEvent.ThinkingDelta>().map { it.text }
        )
    }

    @Test
    fun reasoningOutputItemDoneFallsBackToSummaryWhenNoDeltasStreamed() = runTest {
        val reasoningItem =
            """{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"一"},{"type":"summary_text","text":"二"}],"content":[],"encrypted_content":"enc_1"}"""
        val events = parse(
            ev(
                "response.output_item.added",
                """{"type":"response.output_item.added","item":{"type":"reasoning","id":"rs_1"},"output_index":0}"""
            ),
            ev(
                "response.output_item.done",
                """{"type":"response.output_item.done","item":$reasoningItem,"output_index":0}"""
            ),
            *textTurnStream("答").toTypedArray()
        )
        assertEquals(
            listOf("一\n\n二"),
            events.filterIsInstance<ProtocolEvent.ThinkingDelta>().map { it.text }
        )
    }
}