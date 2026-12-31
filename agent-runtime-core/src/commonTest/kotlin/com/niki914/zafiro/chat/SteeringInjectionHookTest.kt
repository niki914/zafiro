// WHY: 保护：SteeringInjectionHook 必须在段边界把待插话（含文件块与图片）构造成 Message.User 注入 boundary，并在通道发出 SteeringCommitted。
package com.niki914.zafiro.chat

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import com.niki914.okia.hooks.SegmentBoundaryHolder
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.zafiro.api.model.Attachment
import com.niki914.zafiro.api.model.FileRef
import com.niki914.zafiro.api.model.SteeringMessage
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.BeforeTest
import kotlin.test.Test

class SteeringInjectionHookTest {

    @BeforeTest
    fun silenceLogger() {
        Logger.install(object : Backend {
            override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
        })
    }

    @Test
    fun beforeNextSegmentAppendsUserMessageWithFilesAndImagesAndEmitsEvent() = runBlocking {
        var pending: SteeringMessage? = SteeringMessage(
            text = "focus on tests",
            images = listOf(Attachment("/sandbox/img.jpg", "image/jpeg")),
            files = listOf(FileRef("/tmp/spec.md")),
        )
        val channel = Channel<LlmStreamEvent>(capacity = 4)
        val hook = SteeringInjectionHook(
            drainSteering = { pending.also { pending = null } },
            currentChannel = { channel },
        )
        val boundary = SegmentBoundaryHolder(history = emptyList(), lastAssistant = null)

        hook.beforeNextSegment(boundary)

        val appended = boundary.appendedMessages.single() as Message.User
        val textBlock = appended.content.filterIsInstance<ContentBlock.Text>().single()
        val imageBlock = appended.content.filterIsInstance<ContentBlock.Image>().single()
        assertTrue(textBlock.text.contains("/tmp/spec.md"))
        assertTrue(textBlock.text.endsWith("focus on tests"))
        assertEquals("/sandbox/img.jpg", imageBlock.path)
        val committed = channel.tryReceive().getOrThrow() as LlmStreamEvent.SteeringCommitted
        assertEquals("focus on tests", committed.message.text)
    }
}
