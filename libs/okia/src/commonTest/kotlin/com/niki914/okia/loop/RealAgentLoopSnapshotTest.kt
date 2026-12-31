package com.niki914.okia.loop

import com.niki914.okia.error.RetryPolicy
import com.niki914.okia.fake.FakeHttpEngine
import com.niki914.okia.fake.FakeProtocolMapper
import com.niki914.okia.fake.RecordingToolExecutor
import com.niki914.okia.fake.localTool
import com.niki914.okia.hooks.Hooks
import com.niki914.okia.hooks.ToolCallHolder
import com.niki914.okia.hooks.ToolResultHolder
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.StopReason
import com.niki914.okia.protocol.ProtocolEvent
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.tooling.DefaultToolRegistry
import com.niki914.okia.transport.HttpTimeouts
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RealAgentLoopSnapshotTest {

    @Test
    fun toolsAreReSnapshottedPerSegment() = runTest {
        val registry = DefaultToolRegistry()
        registry.register(localTool("tool-a"), RecordingToolExecutor())
        val toolB = mutableListOf<String>()
        val hooks = listOf(object : Hooks {
            override suspend fun afterToolCall(call: ToolCallHolder, result: ToolResultHolder) {
                registry.register(localTool("tool-b"), RecordingToolExecutor())
                toolB += call.name
            }
        })

        val rounds = listOf(
            listOf(
                ProtocolEvent.ToolCallReady("call-a", "tool-a", "{}"),
                ProtocolEvent.Completed(stopReason = StopReason.ToolUse)
            ),
            listOf(
                ProtocolEvent.TextDelta("done"),
                ProtocolEvent.Completed(stopReason = StopReason.Stop)
            )
        )
        val mapper = FakeProtocolMapper(rounds)

        val request = LoopRequest(
            snapshot = RequestSnapshot(
                endpoint = "https://api.test/v1",
                apiKey = "k",
                model = "m",
                systemPrompt = null,
                temperature = 0.7f,
                maxTokens = 100,
                headers = emptyMap(),
                timeouts = HttpTimeouts(1_000, 1_000, 1_000),
                // WHY: seed empty tools on initial snapshot to verify per-segment registry re-snapshotting overrides it.
                tools = emptyList()
            ),
            history = listOf(Message.User(listOf(ContentBlock.Text("hi")))),
            input = "hi",
            options = LoopOptions(),
            idleTimeoutSeconds = null,
            toolRegistry = registry,
            protocolMapper = mapper,
            hooks = hooks,
            httpEngine = FakeHttpEngine(),
            retryPolicy = RetryPolicy(),
            onCommit = {}
        )

        val result = RealAgentLoop().run(request) { }
        assertTrue(result is TurnResult.Completed)
        assertTrue(toolB == listOf("tool-a"))

        assertEquals(2, mapper.builtSnapshots.size)
        val firstTools = mapper.builtSnapshots[0].tools.map { it.name }
        assertTrue("tool-a" in firstTools)
        assertTrue("tool-b" !in firstTools)
        val secondTools = mapper.builtSnapshots[1].tools.map { it.name }
        assertTrue("tool-a" in secondTools)
        assertTrue("tool-b" in secondTools)
    }
}