// WHY: 保护：SearchSnippetHelper 的滑动窗口截断与高亮区间匹配（首尾省略号、非对称前导半径保可见、保留 Markdown 符号、大小写不敏感多命中）——删掉后搜索结果单行截断会把关键词裁掉或高亮偏移
package com.niki914.zafiro.conversation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SearchSnippetHelperTest {

    @Test
    fun extractSnippetAddsEllipsisOnlyOnClippedSides() {
        val midText = "这是一段非常冗长且包含很多背景说明的前置上下文文本 特殊标记词 后面跟着同样很长的一大堆后续补充说明文本信息"
        val mid = SearchSnippetHelper.extractSnippet(midText, "特殊标记词", radius = 10)
        assertTrue(mid.startsWith("...") && mid.endsWith("...") && mid.contains("特殊标记词"))

        val start = SearchSnippetHelper.extractSnippet("关机指令已成功接收，正在准备挂起后台进程", "关机", radius = 10)
        assertTrue(start.startsWith("关机") && start.endsWith("..."))

        val end = SearchSnippetHelper.extractSnippet("已检查所有正在运行的前台服务，全部已关机", "关机", radius = 10)
        assertTrue(end.startsWith("...") && end.endsWith("关机"))
    }

    @Test
    fun extractSnippetFlattensWhitespacePreservesMarkersAndKeepsKeywordNearStart() {
        val flattened = SearchSnippetHelper.extractSnippet(
            "第一行文本\n\n\t第二行带有   大量空格以及关键词在最后",
            "关键词",
            radius = 10,
        )
        assertFalse(flattened.contains("\n") || flattened.contains("\t"))
        assertTrue(flattened.contains("带有 大量空格以及关键词"))

        val marked = SearchSnippetHelper.extractSnippet(
            "前言这是#**重要提示**，请务必留意后面还有很多字用来迫使截断",
            "重要提示",
        )
        assertTrue(marked.contains("**重要提示**") && marked.contains("#"))

        val asymmetric = SearchSnippetHelper.extractSnippet(
            "这是一个很长很长很长很长的前置背景介绍，核心词汇在这里出现",
            "核心词汇",
        )
        assertTrue(asymmetric.indexOf("核心词汇") in 3..9)
    }

    @Test
    fun findMatchRangesFindsAllCaseInsensitiveOccurrencesAndHandlesBlank() {
        val ranges = SearchSnippetHelper.findMatchRanges("Hello world, HELLO android, hello zafiro", "hello")
        assertEquals(listOf(0 until 5, 13 until 18, 28 until 33), ranges)
        assertTrue(SearchSnippetHelper.findMatchRanges("Some text", "   ").isEmpty())
    }
}
