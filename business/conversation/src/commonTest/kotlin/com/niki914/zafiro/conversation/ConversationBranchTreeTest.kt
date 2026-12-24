// WHY: 保护：ConversationBranchTree 的多分支页码计算（单版本隐藏、同轮按创建时间排序、嵌套子树隔离与目标跳最新分支）——删掉后对话页分支切换器会错乱、串子树或点不到最新回复
package com.niki914.zafiro.conversation

import com.niki914.zafiro.api.model.ConversationTurn
import com.niki914.zafiro.api.model.TurnId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationBranchTreeTest {

    @Test
    fun singleConversationHasNoTurnBranches() {
        val result = ConversationBranchTree.computeTurnBranches("c0", listOf(turn(0)), listOf(summary("c0")))
        assertTrue(result.isEmpty())
    }

    @Test
    fun turn0RegenerationsOrderVariantsByCreatedAt() {
        val c0 = summary("c0", createdAt = 1000, updatedAt = 1000)
        val c1 = summary("c1", parentId = "c0", forkTurn = 0, createdAt = 2000, updatedAt = 2000)
        val c2 = summary("c2", parentId = "c1", forkTurn = 0, createdAt = 3000, updatedAt = 3000)
        val family = listOf(c0, c1, c2)
        val turns = listOf(turn(0))

        val state1 = requireNotNull(ConversationBranchTree.computeTurnBranches("c1", turns, family)[0L])
        assertEquals(2 to 3, state1.current to state1.total)
        assertEquals(listOf("c0", "c1", "c2"), state1.variantConversationIds)
    }

    @Test
    fun nestedTurn1RegenerationIsolatesToActiveTurn0Subtree() {
        val c0 = summary("c0", createdAt = 1000, updatedAt = 5000)
        val c1 = summary("c1", parentId = "c0", forkTurn = 0, createdAt = 2000, updatedAt = 2000)
        val c2 = summary("c2", parentId = "c1", forkTurn = 0, createdAt = 3000, updatedAt = 3000)
        val c3 = summary("c3", parentId = "c1", forkTurn = 1, createdAt = 4000, updatedAt = 4500)
        val family = listOf(c0, c1, c2, c3)
        val turns = listOf(turn(0), turn(1))

        val onC3 = ConversationBranchTree.computeTurnBranches("c3", turns, family)
        val onC0 = ConversationBranchTree.computeTurnBranches("c0", turns, family)

        assertEquals(listOf("c0", "c3", "c2"), requireNotNull(onC3[0L]).variantConversationIds)
        assertEquals(listOf("c1", "c3"), requireNotNull(onC3[1L]).variantConversationIds)
        assertNull(onC0[1L])
    }

    private fun summary(
        id: String,
        parentId: String? = null,
        forkTurn: Int? = null,
        createdAt: Long = 1000L,
        updatedAt: Long = 1000L,
    ) = ConversationSummary(
        id = id,
        title = "title",
        titleEdited = false,
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastMessagePreview = "preview",
        turnCount = 1,
        rootId = "c0",
        parentId = parentId,
        forkTurn = forkTurn,
    )

    private fun turn(index: Int) = ConversationTurn(
        id = TurnId("t$index"),
        userText = "user $index",
        images = emptyList(),
        blocks = emptyList(),
    )
}
