// WHY: 保护：ConversationFormatter 的快照还原与摘要规则（位置 ID 与流式归约一致、内容块保序、相邻文本合并、未配对工具结算、摘要块转分割线与叶子链投影）——删掉后历史对话还原错位、工具卡死在运行态或内部标记泄漏到列表预览
package com.niki914.zafiro.conversation

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.conversation.MessageEntry
import com.niki914.okia.conversation.SessionSnapshot
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.ConversationId
import com.niki914.zafiro.api.model.ToolOutcome
import com.niki914.zafiro.api.model.TurnBlock
import com.niki914.zafiro.api.model.turnIdAt
import com.niki914.zafiro.api.text.SummaryBlock
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConversationFormatterTest {

    @BeforeTest
    fun setUp() {
        Logger.install(
            object : Backend {
                override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
            },
        )
    }

    @Test
    fun previewFromTextStripsMarkersFlattensWhitespaceAndTruncatesAtLimit() {
        assertEquals(
            "第一行内容 第二行内容 第三行",
            ConversationFormatter.previewFromText("第一行内容\n\n第二行内容\t第三行"),
        )
        assertEquals(
            "核".repeat(120) + "...",
            ConversationFormatter.previewFromText("**" + "核".repeat(130)),
        )
    }

    @Test
    fun previewFromEntriesAndMessagesSkipsToolResultsAndMapsCompactedSummary() {
        val entries = listOf(
            ConversationEntry("e0", null, 0L, Message.User(listOf(ContentBlock.Text("q")))),
            ConversationEntry("e1", "e0", 1L, Message.ToolResult("c1", "t", ToolCallOutcome.Success("r"))),
        )
        assertEquals("q", ConversationFormatter.previewFromEntries(entries))

        val summaryText = SummaryBlock.block(
            SummaryBlock.Payload(keepTurns = 2, summary = "## Goal\nSome summary"),
        )
        val preview = ConversationFormatter.previewFromMessages(
            listOf(
                MessageEntry(
                    id = "e1",
                    timestamp = 1000L,
                    message = Message.User(listOf(ContentBlock.Text(summaryText))),
                ),
            ),
        )
        assertEquals(ConversationFormatter.COMPACTED_PREVIEW_TEXT, preview)
    }

    @Test
    fun projectLeafFollowsParentChainAndFallsBackToLastEntryWhenLeafNull() {
        val entries = listOf(
            ConversationEntry("e0", null, 0L, Message.User(listOf(ContentBlock.Text("a")))),
            ConversationEntry("e1", "e0", 1L, Message.User(listOf(ContentBlock.Text("b")))),
            ConversationEntry("e2", "e1", 2L, Message.User(listOf(ContentBlock.Text("c")))),
        )

        assertEquals(listOf("e0", "e1"), ConversationFormatter.projectLeaf(entries, "e1").map { it.id })
        assertEquals(listOf("e0", "e1", "e2"), ConversationFormatter.projectLeaf(entries, null).map { it.id })
    }

    @Test
    fun toConversationPreservesBlockOrderMergesAdjacentTextAndAssignsStableIds() {
        val snapshot = snapshotOf(
            Message.User(
                listOf(
                    ContentBlock.Text("first"),
                    ContentBlock.Image("/files/a.png", "image/png"),
                ),
            ),
            Message.Assistant(
                AssistantMessage(
                    listOf(
                        ContentBlock.Thinking("想一"),
                        ContentBlock.Text("上半"),
                        ContentBlock.Text("下半"),
                        ContentBlock.Thinking("想二"),
                        ContentBlock.ToolCall("c1", "search", "{}"),
                        ContentBlock.Text("工具后"),
                    ),
                ),
            ),
            Message.ToolResult("c1", "search", ToolCallOutcome.Success("ok")),
        )

        val conversation = ConversationFormatter.toConversation(snapshot)
        val turn = conversation.turns.single()

        assertEquals(ConversationId("session-1"), conversation.id)
        assertEquals(listOf(Attachment("/files/a.png", "image/png")), turn.images)
        assertEquals(listOf("t0:0", "t0:1", "t0:2", "t0:3", "t0:4"), turn.blocks.map { it.id })
        assertEquals("上半下半", (turn.blocks[1] as TurnBlock.Text).text)
        assertEquals(ToolOutcome.Succeeded("ok"), (turn.blocks[3] as TurnBlock.Tool).outcome)
    }

    @Test
    fun toConversationSkipsOrphanAssistantSettlesUnpairedToolAndMapsSummaryDivider() {
        val summaryText = SummaryBlock.block(
            SummaryBlock.Payload(keepTurns = 2, summary = "## Goal\nSummary"),
        )
        val snapshot = snapshotOf(
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("orphan")))),
            Message.User(listOf(ContentBlock.Text("u1"))),
            Message.Assistant(AssistantMessage(listOf(ContentBlock.ToolCall("c1", "search", "{}")))),
            Message.User(listOf(ContentBlock.Text(summaryText))),
            Message.User(listOf(ContentBlock.Text("u2"))),
        )

        val conversation = ConversationFormatter.toConversation(snapshot)

        assertEquals(3, conversation.turns.size)
        assertEquals(turnIdAt(0), conversation.turns[0].id)
        val unpaired = conversation.turns[0].blocks.single() as TurnBlock.Tool
        assertEquals(ToolOutcome.Failed(message = ""), unpaired.outcome)
        assertTrue(conversation.turns[1].isCompactedDivider)
        assertFalse(conversation.turns[2].isCompactedDivider)
    }

    private fun snapshotOf(vararg messages: Message): SessionSnapshot {
        var parent: String? = null
        val entries = messages.mapIndexed { index, message ->
            val entry = ConversationEntry(
                id = "e$index",
                parentId = parent,
                timestamp = 1000L + index,
                message = message,
            )
            parent = entry.id
            entry
        }
        return SessionSnapshot(
            id = "session-1",
            leafId = entries.lastOrNull()?.id,
            version = 1,
            entries = entries,
        )
    }
}
