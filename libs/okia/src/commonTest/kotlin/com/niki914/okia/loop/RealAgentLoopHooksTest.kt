package com.niki914.okia.loop

import com.niki914.okia.error.LLMErrorCode
import com.niki914.okia.error.RetryPolicy
import com.niki914.okia.event.TurnEvent
import com.niki914.okia.fake.FakeHttpEngine
import com.niki914.okia.fake.FakeProtocolMapper
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.hooks.HttpRequestHolder
import com.niki914.okia.hooks.InputHolder
import com.niki914.okia.hooks.SerializationHolder
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.transport.HttpRequest
import com.niki914.okia.transport.HttpTimeouts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.Test

class RealAgentLoopHooksTest {

    private fun user(text: String) = Message.User(listOf(ContentBlock.Text(text)))

    private fun textOfUser(message: Message): String =
        ((message as Message.User).content.single() as ContentBlock.Text).text

    private fun completed() =
        ProtocolEvent.Completed(stopReason = com.niki914.okia.message.StopReason.Stop)

    private fun loopRequest(
        events: List<ProtocolEvent>,
        hooks: List<Hooks> = emptyList(),
        history: List<Message> = listOf(user("hi")),
        input: String = "hi",
        engine: FakeHttpEngine = FakeHttpEngine(),
        onCommit: suspend (List<Message>) -> Unit = {}
    ): LoopRequest = LoopRequest(
        snapshot = RequestSnapshot(
            endpoint = "https://api.test/v1",
            apiKey = "test-key",
            model = "test-model",
            systemPrompt = null,
            temperature = 0.7f,
            maxTokens = 100,
            headers = emptyMap(),
            timeouts = HttpTimeouts(1_000, 1_000, 1_000),
            tools = emptyList()
        ),
        history = history,
        input = input,
        options = LoopOptions(),
        idleTimeoutSeconds = null,
        toolRegistry = DefaultToolRegistry(),
        protocolMapper = FakeProtocolMapper(events),
        hooks = hooks,
        httpEngine = engine,
        retryPolicy = RetryPolicy(),
        onCommit = onCommit
    )

    private suspend fun runLoop(
        request: LoopRequest,
        emitted: MutableList<TurnEvent> = mutableListOf()
    ): TurnResult = RealAgentLoop().run(request) { emitted += it }

    private class RecordingHooks(
        private val calls: MutableList<String>,
        private val tag: String = "h"
    ) : Hooks {
        override suspend fun beforeInput(input: InputHolder) {
            calls += "$tag:beforeInput"
        }

        override suspend fun afterInput(input: InputHolder) {
            calls += "$tag:afterInput"
        }

        override suspend fun beforeSerialization(request: SerializationHolder) {
            calls += "$tag:beforeSerialization"
        }

        override suspend fun afterSerialization(
            request: SerializationHolder,
            httpRequest: HttpRequest
        ) {
            calls += "$tag:afterSerialization"
        }

        override suspend fun beforeRequest(request: HttpRequestHolder) {
            calls += "$tag:beforeRequest"
        }

        override suspend fun afterRequest(request: HttpRequest) {
            calls += "$tag:afterRequest"
        }
    }

    @Test
    fun chainRunsInRegistrationOrder() = runTest {
        val calls = mutableListOf<String>()
        runLoop(
            loopRequest(
                listOf(completed()),
                listOf(RecordingHooks(calls, "a"), RecordingHooks(calls, "b"))
            )
        )

        assertEquals(
            listOf(
                "a:beforeInput", "b:beforeInput",
                "a:afterInput", "b:afterInput",
                "a:beforeSerialization", "b:beforeSerialization",
                "a:afterSerialization", "b:afterSerialization",
                "a:beforeRequest", "b:beforeRequest",
                "a:afterRequest", "b:afterRequest"
            ),
            calls
        )
    }

    @Test
    fun beforeInputReceivesOriginalInput() = runTest {
        val seen = mutableListOf<String>()
        val hooks = listOf(object : Hooks {
            override suspend fun beforeInput(input: InputHolder) {
                seen += input.text
            }
        })
        runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(listOf("hi"), seen)
    }

    @Test
    fun beforeInputRewriteReachesBuildRequestAndEventKeepsOriginal() = runTest {
        val mapper = FakeProtocolMapper(listOf(completed()))
        val emitted = mutableListOf<TurnEvent>()
        val hooks = listOf(object : Hooks {
            override suspend fun beforeInput(input: InputHolder) {
                input.write("rewritten", "h1")
            }
        })

        val result =
            runLoop(loopRequest(listOf(completed()), hooks).copy(protocolMapper = mapper), emitted)

        assertEquals(TurnResult.Completed(CompletionReason.Stop), result)
        assertEquals("rewritten", textOfUser(mapper.builtHistories.single().last()))
        assertEquals(TurnEvent.TurnStarted("hi"), emitted.first())
    }

    @Test
    fun afterInputSeesRewrittenValueAndWriter() = runTest {
        val seen = mutableListOf<Pair<String, String?>>()
        val hooks = listOf(object : Hooks {
            override suspend fun beforeInput(input: InputHolder) {
                input.write("rewritten", "h1")
            }

            override suspend fun afterInput(input: InputHolder) {
                seen += input.text to input.lastWriter
            }
        })
        runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(listOf<Pair<String, String?>>("rewritten" to "h1"), seen)
    }

    @Test
    fun beforeSerializationHistoryRewriteReachesBuildRequest() = runTest {
        val mapper = FakeProtocolMapper(listOf(completed()))
        val hooks = listOf(object : Hooks {
            override suspend fun beforeSerialization(request: SerializationHolder) {
                request.write(request.snapshot, listOf(user("rewritten")), "h1")
            }
        })
        runLoop(loopRequest(listOf(completed()), hooks).copy(protocolMapper = mapper))
        assertEquals("rewritten", textOfUser(mapper.builtHistories.single().last()))
    }

    @Test
    fun beforeSerializationSnapshotRewriteReachesBuildRequest() = runTest {
        val mapper = FakeProtocolMapper(listOf(completed()))
        val hooks = listOf(object : Hooks {
            override suspend fun beforeSerialization(request: SerializationHolder) {
                request.write(
                    request.snapshot.copy(endpoint = "https://redacted.test/v1"),
                    request.history,
                    "h1"
                )
            }
        })
        runLoop(loopRequest(listOf(completed()), hooks).copy(protocolMapper = mapper))
        assertEquals("https://redacted.test/v1", mapper.builtRequests.single().url)
    }

    @Test
    fun afterSerializationReceivesBuiltRequest() = runTest {
        val seen = mutableListOf<String>()
        val hooks = listOf(object : Hooks {
            override suspend fun afterSerialization(
                request: SerializationHolder,
                httpRequest: HttpRequest
            ) {
                seen += httpRequest.url
            }
        })
        runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(listOf("https://api.test/v1"), seen)
    }

    @Test
    fun earlierSerializationMutationVisibleToLaterHook() = runTest {
        val seenByB = mutableListOf<String>()
        val hooks = listOf(
            object : Hooks {
                override suspend fun beforeSerialization(request: SerializationHolder) {
                    request.write(request.snapshot, listOf(user("from-a")), "a")
                }
            },
            object : Hooks {
                override suspend fun beforeSerialization(request: SerializationHolder) {
                    seenByB += textOfUser(request.history.single())
                }
            }
        )
        runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(listOf("from-a"), seenByB)
    }

    @Test
    fun beforeRequestRewriteReachesEngine() = runTest {
        val engine = FakeHttpEngine()
        val hooks = listOf(object : Hooks {
            override suspend fun beforeRequest(request: HttpRequestHolder) {
                request.write(request.request.copy(url = "https://redacted.test/v1"), "h1")
            }
        })
        runLoop(loopRequest(listOf(completed()), hooks, engine = engine))
        assertEquals("https://redacted.test/v1", engine.streamedRequests.single().url)
    }

    @Test
    fun afterRequestReceivesActuallySentRequest() = runTest {
        val engine = FakeHttpEngine()
        val seen = mutableListOf<String>()
        val hooks = listOf(
            object : Hooks {
                override suspend fun beforeRequest(request: HttpRequestHolder) {
                    request.write(request.request.copy(url = "https://redacted.test/v1"), "h1")
                }
            },
            object : Hooks {
                override suspend fun afterRequest(request: HttpRequest) {
                    seen += request.url
                }
            }
        )
        runLoop(loopRequest(listOf(completed()), hooks, engine = engine))
        assertEquals(listOf("https://redacted.test/v1"), seen)
    }

    @Test
    fun beforeInputFailureFailsTurn() = runTest {
        val hooks = listOf(object : Hooks {
            override suspend fun beforeInput(input: InputHolder) {
                throw RuntimeException("boom")
            }
        })
        val result = runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(LLMErrorCode.HookFailed, (result as TurnResult.Failed).error.code)
    }

    @Test
    fun beforeSerializationFailureFailsTurn() = runTest {
        val hooks = listOf(object : Hooks {
            override suspend fun beforeSerialization(request: SerializationHolder) {
                throw RuntimeException("boom")
            }
        })
        val result = runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(LLMErrorCode.HookFailed, (result as TurnResult.Failed).error.code)
    }

    @Test
    fun afterSerializationFailureFailsTurn() = runTest {
        val hooks = listOf(object : Hooks {
            override suspend fun afterSerialization(
                request: SerializationHolder,
                httpRequest: HttpRequest
            ) {
                throw RuntimeException("boom")
            }
        })
        val result = runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(LLMErrorCode.HookFailed, (result as TurnResult.Failed).error.code)
    }

    @Test
    fun beforeRequestFailureFailsTurn() = runTest {
        val hooks = listOf(object : Hooks {
            override suspend fun beforeRequest(request: HttpRequestHolder) {
                throw RuntimeException("boom")
            }
        })
        val result = runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(LLMErrorCode.HookFailed, (result as TurnResult.Failed).error.code)
    }

    @Test
    fun afterRequestFailureFailsTurn() = runTest {
        val hooks = listOf(object : Hooks {
            override suspend fun afterRequest(request: HttpRequest) {
                throw RuntimeException("boom")
            }
        })
        val result = runLoop(loopRequest(listOf(completed()), hooks))
        assertEquals(LLMErrorCode.HookFailed, (result as TurnResult.Failed).error.code)
    }

    @Test
    fun hookFailureEmitsTurnFailed() = runTest {
        val emitted = mutableListOf<TurnEvent>()
        val hooks = listOf(object : Hooks {
            override suspend fun beforeSerialization(request: SerializationHolder) {
                throw RuntimeException("boom")
            }
        })
        runLoop(loopRequest(listOf(completed()), hooks), emitted)
        assertTrue(emitted.any { it is TurnEvent.TurnFailed })
    }

    @Test
    fun hookFailureAfterStreamFailureDoesNotMaskTransportError() = runTest {
        val engine = FakeHttpEngine().apply { streamError = RuntimeException("network down") }
        val afterRequestCalls = mutableListOf<String>()
        val hooks = listOf(object : Hooks {
            override suspend fun afterRequest(request: HttpRequest) {
                afterRequestCalls += request.url
            }
        })
        val result = runLoop(loopRequest(listOf(completed()), hooks, engine = engine))
        assertEquals(LLMErrorCode.Transport, (result as TurnResult.Failed).error.code)
        assertTrue(afterRequestCalls.isEmpty())
    }

    @Test
    fun hookCancellationPropagates() = runTest {
        val hooks = listOf(object : Hooks {
            override suspend fun beforeInput(input: InputHolder) {
                throw CancellationException("hook cancelled")
            }
        })
        var caught: CancellationException? = null
        try {
            runLoop(loopRequest(listOf(completed()), hooks))
        } catch (e: CancellationException) {
            caught = e
        }
        assertTrue(caught != null)
    }

    @Test
    fun hooksInterleaveWithEventsInOrder() = runTest {
        val calls = mutableListOf<String>()
        val emitted = mutableListOf<TurnEvent>()
        val hooks = listOf(RecordingHooks(calls))
        runLoop(loopRequest(listOf(completed()), hooks), emitted)

        assertEquals(TurnEvent.TurnStarted("hi"), emitted[0])
        assertEquals("h:beforeInput", calls[0])
        assertEquals("h:beforeSerialization", calls[2])
        assertEquals("h:beforeRequest", calls[4])
        assertEquals(TurnEvent.TurnCompleted::class, emitted.last()::class)
    }

    @Test
    fun illegalArgumentExceptionFromRequestBuildDoesNotRetry() = runTest {
        val engine = FakeHttpEngine().apply {
            streamError = IllegalArgumentException("Unexpected char in header")
        }
        val emitted = mutableListOf<TurnEvent>()
        val result = runLoop(
            loopRequest(emptyList(), engine = engine).copy(
                retryPolicy = RetryPolicy(maxAttempts = 3, baseDelayMs = 1L)
            ),
            emitted
        )

        assertEquals(1, engine.streamedRequests.size)
        assertTrue(emitted.none { it is TurnEvent.RetryScheduled })
        val failed = result as TurnResult.Failed
        assertEquals(LLMErrorCode.Parse, failed.error.code)
    }
}
