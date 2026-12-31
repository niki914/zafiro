// WHY: 保护：LegacyTitlePrefix 对存量多语言嵌套前缀的解析清洗（含俄语兼容与文件名防误判）及标准前缀防叠编码——删掉后老用户列表会裸露旧前缀、丢失来源图标或二次 Fork 叠出多重前缀
package com.niki914.zafiro.conversation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LegacyTitlePrefixTest {

    @Test
    fun parseStripsNestedMultiLocalePrefixesAndExtractsLeadingOriginKind() {
        assertEquals(
            ParsedConversationTitle("深度测试", ConversationOriginKind.Regenerate),
            LegacyTitlePrefix.parse("Regenerate · Regenerate · 深度测试"),
        )
        assertEquals(
            ParsedConversationTitle("派生后重新生成", ConversationOriginKind.Fork),
            LegacyTitlePrefix.parse("Fork · Regenerate · 派生后重新生成"),
        )
        assertEquals(
            ParsedConversationTitle("回退后分支", ConversationOriginKind.Rewind),
            LegacyTitlePrefix.parse("Rewind · Fork · 回退后分支"),
        )
        assertEquals(
            ParsedConversationTitle("Mi charla", ConversationOriginKind.Regenerate),
            LegacyTitlePrefix.parse("Regenerar · Mi charla"),
        )
        assertEquals(
            ParsedConversationTitle("中文会话", ConversationOriginKind.Regenerate),
            LegacyTitlePrefix.parse("重新生成 · 中文会话"),
        )
        assertEquals(
            ParsedConversationTitle("日本語の会話", ConversationOriginKind.Regenerate),
            LegacyTitlePrefix.parse("再生成 · 日本語の会話"),
        )
        assertEquals(
            ParsedConversationTitle("Русский чат", ConversationOriginKind.Fork),
            LegacyTitlePrefix.parse("Ответвление · Русский чат"),
        )
        assertEquals(
            ParsedConversationTitle("Русский откат", ConversationOriginKind.Rewind),
            LegacyTitlePrefix.parse("Откат · Русский откат"),
        )
    }

    @Test
    fun parseHandlesDelimitersPrefixOnlyAndPreservesFilenames() {
        assertEquals(
            ParsedConversationTitle("圆点分隔", ConversationOriginKind.Regenerate),
            LegacyTitlePrefix.parse("Regenerate • 圆点分隔"),
        )
        assertEquals(
            ParsedConversationTitle("全角冒号", ConversationOriginKind.Rewind),
            LegacyTitlePrefix.parse("Rewind：全角冒号"),
        )
        assertEquals(
            ParsedConversationTitle("", ConversationOriginKind.Regenerate),
            LegacyTitlePrefix.parse("Regenerate · "),
        )
        val filename = LegacyTitlePrefix.parse("Fork.kt is a kotlin file")
        assertEquals("Fork.kt is a kotlin file", filename.cleanTitle)
        assertNull(filename.originKind)
    }

    @Test
    fun markForkAndRewindSanitizeExistingPrefixesBeforeEncoding() {
        assertEquals("Fork · 原标题", LegacyTitlePrefix.markFork("Fork · Regenerate · 原标题"))
        assertEquals("Rewind · 原标题", LegacyTitlePrefix.markRewind("Ответвление · 原标题"))
    }
}
