// WHY: 保护：多次插话合并必须按 \n\n 拼接非空文本并对图片/文件按路径去重，避免产生多余空行或重复附件。
package com.niki914.zafiro.api.model

import kotlin.test.Test
import kotlin.test.assertEquals

class SteeringMessageTest {

    @Test
    fun appendJoinsNonBlankTextsWithDoubleNewlineAndDeduplicatesAttachmentsByPath() {
        val first = SteeringMessage(
            text = "first",
            images = listOf(Attachment("/img/a.jpg")),
            files = listOf(FileRef("/doc/1.txt")),
        )
        val second = SteeringMessage(
            text = "second",
            images = listOf(Attachment("/img/a.jpg"), Attachment("/img/b.jpg")),
            files = listOf(FileRef("/doc/1.txt"), FileRef("/doc/2.txt")),
        )

        val merged = first.append(second)

        assertEquals("first\n\nsecond", merged.text)
        assertEquals(listOf("/img/a.jpg", "/img/b.jpg"), merged.images.map { it.path })
        assertEquals(listOf("/doc/1.txt", "/doc/2.txt"), merged.files.map { it.path })
    }

    @Test
    fun appendSkipsBlankTextWithoutLeadingOrTrailingSeparator() {
        val imageOnly = SteeringMessage(text = "  ", images = listOf(Attachment("/img/a.jpg")))
        val textOnly = SteeringMessage(text = "follow up")

        assertEquals("follow up", imageOnly.append(textOnly).text)
        assertEquals("follow up", textOnly.append(imageOnly).text)
    }
}
