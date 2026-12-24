// WHY: 保护：EnvContextInjectionHook 维持历史轮次前缀缓存稳定、跳过压缩摘要、纯图消息追加与仅最新轮注入虚拟屏的契约。
package com.niki914.zafiro.envcontext

import com.niki914.okia.conversation.Conversation
import com.niki914.okia.conversation.MessageEntry
import com.niki914.okia.hooks.SerializationHolder
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.protocol.RequestSnapshot
import com.niki914.okia.transport.HttpTimeouts
import com.niki914.zafiro.api.screen.ScreenId
import com.niki914.zafiro.api.screen.VirtualDisplayContext
import com.niki914.zafiro.api.text.SummaryBlock
import com.niki914.zafiro.settings.model.RuntimeEnvContextConfig
import com.niki914.zafiro.settings.model.RuntimeLlmConfig
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EnvContextInjectionHookTest {

    private val shanghaiZone = "Asia/Shanghai"
    private val ts1000 = 1794708000000L
    private val ts1200 = 1794715200000L
    private val ts1400 = 1794722400000L
    private val ts1530 = 1794727800000L
    private val ts1600 = 1794729600000L

    private fun stubSnapshot() = RequestSnapshot(
        endpoint = "https://example.com/v1",
        apiKey = "test-key",
        model = "test-model",
        systemPrompt = "system prompt",
        temperature = 0.5f,
        maxTokens = 2048,
        headers = emptyMap(),
        timeouts = HttpTimeouts(connectMs = 1000L, readMs = 1000L, writeMs = 1000L),
        tools = emptyList(),
    )

    @Test
    fun beforeSerialization_preservesPrefixCacheForHistoricalTurns() = runTest {
        val config = RuntimeEnvContextConfig(
            enabled = true,
            keys = setOf(RuntimeEnvContextConfig.KEY_TIME, RuntimeEnvContextConfig.KEY_DEVICE),
            variables = emptyMap(),
        )

        val committedTurn1User = Message.User(listOf(ContentBlock.Text("Turn 1 Question")))
        val committedConversation = Conversation(
            id = "conv-1",
            leafId = "entry-1",
            history = listOf(
                MessageEntry(id = "entry-1", timestamp = ts1400, message = committedTurn1User),
            ),
        )

        val turn2User = Message.User(listOf(ContentBlock.Text("Turn 2 Question")))
        val hook = EnvContextInjectionHook(
            getLlmConfig = { RuntimeLlmConfig(envContext = config) },
            deviceStateProvider = {
                DeviceStateSnapshot(model = "OnePlus 12", battery = "Battery: 80%", networkType = "Wi-Fi")
            },
            getConversation = { committedConversation },
            clock = { ts1530 },
            timeZoneId = { shanghaiZone },
        )

        val holder = SerializationHolder(
            stubSnapshot(),
            listOf(committedTurn1User, turn2User),
        )

        hook.beforeSerialization(holder)

        assertEquals("env_context", holder.lastWriter)
        val resultHistory = holder.history
        assertEquals(2, resultHistory.size)

        val historicalUser = resultHistory[0] as Message.User
        val historicalText = (historicalUser.content[0] as ContentBlock.Text).text
        val activeUser = resultHistory[1] as Message.User
        val activeText = (activeUser.content[0] as ContentBlock.Text).text

        // WHY: historical turns omit dynamic battery/network fields so the LLM prefix cache stays stable.
        assertTrue(historicalText.contains("Turn 1 Question"))
        assertTrue(historicalText.contains("14:00"))
        assertTrue(historicalText.contains("OnePlus 12"))
        assertTrue(!historicalText.contains("80%"))

        assertTrue(activeText.contains("Turn 2 Question"))
        assertTrue(activeText.contains("15:30"))
        assertTrue(activeText.contains("OnePlus 12 · Battery: 80% · Wi-Fi"))
    }

    @Test
    fun beforeSerialization_skipsSummaryBlockAndAlignsPrunedHistory() = runTest {
        val config = RuntimeEnvContextConfig(
            enabled = true,
            keys = setOf(RuntimeEnvContextConfig.KEY_TIME),
            variables = emptyMap(),
        )

        val turn1Msg = Message.User(listOf(ContentBlock.Text("Turn 1 Old Question")))
        val turn2Msg = Message.User(listOf(ContentBlock.Text("Turn 2 Kept Question")))
        val turn3Msg = Message.User(listOf(ContentBlock.Text("Turn 3 Active Question")))

        val summaryMsg = Message.User(
            listOf(ContentBlock.Text(SummaryBlock.block(SummaryBlock.Payload(keepTurns = 1, summary = "Summary of turn 1"))))
        )

        val committedConversation = Conversation(
            id = "conv-pruned",
            leafId = "entry-3",
            history = listOf(
                MessageEntry(id = "e1", timestamp = ts1000, message = turn1Msg),
                MessageEntry(id = "e2", timestamp = ts1200, message = turn2Msg),
                MessageEntry(id = "e3", timestamp = ts1600, message = turn3Msg),
            ),
        )

        val holder = SerializationHolder(
            stubSnapshot(),
            listOf(summaryMsg, turn2Msg, turn3Msg),
        )

        val hook = EnvContextInjectionHook(
            getLlmConfig = { RuntimeLlmConfig(envContext = config) },
            deviceStateProvider = { DeviceStateSnapshot(model = "Pixel 8") },
            getConversation = { committedConversation },
            clock = { ts1600 },
            timeZoneId = { shanghaiZone },
        )

        hook.beforeSerialization(holder)

        val resultSummary = holder.history[0] as Message.User
        val resultSummaryText = (resultSummary.content[0] as ContentBlock.Text).text
        val resultTurn2 = holder.history[1] as Message.User
        val resultTurn2Text = (resultTurn2.content[0] as ContentBlock.Text).text

        assertFalse(resultSummaryText.contains("<zfr-context>"))
        assertTrue(resultTurn2Text.contains("12:00"))
        assertFalse(resultTurn2Text.contains("10:00"))
    }

    @Test
    fun beforeSerialization_appendsContextToPureImageMessage() = runTest {
        val config = RuntimeEnvContextConfig(
            enabled = true,
            keys = setOf(RuntimeEnvContextConfig.KEY_TIME),
            variables = emptyMap(),
        )

        val pureImageUser = Message.User(listOf(ContentBlock.Image(path = "/test.png", mimeType = "image/png")))
        val holder = SerializationHolder(stubSnapshot(), listOf(pureImageUser))

        val hook = EnvContextInjectionHook(
            getLlmConfig = { RuntimeLlmConfig(envContext = config) },
            deviceStateProvider = { DeviceStateSnapshot(model = "Pixel 8") },
            clock = { 1700000000000L },
        )

        hook.beforeSerialization(holder)

        val updatedUser = holder.history[0] as Message.User
        assertEquals(2, updatedUser.content.size)
        assertTrue(updatedUser.content[0] is ContentBlock.Image)
        val textBlock = updatedUser.content[1] as ContentBlock.Text
        assertTrue(textBlock.text.contains("<zfr-context>"))
    }

    @Test
    fun beforeSerialization_noopWhenDisabled() = runTest {
        val hook = EnvContextInjectionHook(
            getLlmConfig = {
                RuntimeLlmConfig(envContext = RuntimeEnvContextConfig(enabled = false))
            },
        )

        val initialHistory = listOf(
            Message.User(listOf(ContentBlock.Text("Hello"))),
        )
        val holder = SerializationHolder(stubSnapshot(), initialHistory)

        hook.beforeSerialization(holder)

        assertNull(holder.lastWriter)
        assertEquals(initialHistory, holder.history)
    }

    @Test
    fun beforeSerialization_injectsVirtualDisplayOnlyInLatestTurnAndHandlesNoApp() = runTest {
        val config = RuntimeEnvContextConfig(
            enabled = true,
            keys = setOf(RuntimeEnvContextConfig.KEY_VIRTUAL_DISPLAY),
            variables = emptyMap(),
        )

        val turn1User = Message.User(listOf(ContentBlock.Text("Turn 1")))
        val committedConversation = Conversation(
            id = "conv-vd",
            leafId = "entry-1",
            history = listOf(
                MessageEntry(id = "entry-1", timestamp = ts1400, message = turn1User),
            ),
        )
        val turn2User = Message.User(listOf(ContentBlock.Text("Turn 2")))

        val hook = EnvContextInjectionHook(
            getLlmConfig = { RuntimeLlmConfig(envContext = config) },
            getConversation = { committedConversation },
            virtualDisplayProvider = {
                VirtualDisplayContext(screenId = ScreenId("vd-2"))
            },
            clock = { ts1530 },
            timeZoneId = { shanghaiZone },
        )

        val holder = SerializationHolder(stubSnapshot(), listOf(turn1User, turn2User))
        hook.beforeSerialization(holder)

        val historicalText = ((holder.history[0] as Message.User).content[0] as ContentBlock.Text).text
        val activeText = ((holder.history[1] as Message.User).content[0] as ContentBlock.Text).text

        assertFalse(historicalText.contains("Virtual Display:"))
        assertTrue(activeText.contains("Virtual Display: vd-2, No App Launched"))
        assertFalse(activeText.contains("Unknown Keys"))
    }
}
