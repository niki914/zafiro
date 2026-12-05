// 保护：失败分流必须先判对「模型可控 vs 外部」——判反了要么把环境错误写进 memory
// 污染学习台账，要么把模型自己的错误只丢进日志、下次照犯。
package com.niki914.zafiro.chat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FailureRouterTest {

    private fun routerWith(
        memory: MutableList<String>,
        logDir: File?,
    ) = FailureRouter(
        appendMemory = { memory += it },
        errorLogDir = { logDir },
    )

    @Test
    fun toolArgSchemaErrorIsInControl() {
        val r = routerWith(mutableListOf(), null)
        assertEquals(FailureRouter.Kind.IN_CONTROL, r.classifyToolFailure("Invalid argument: 'path' required"))
        assertEquals(FailureRouter.Kind.IN_CONTROL, r.classifyToolFailure("unknown tool: flie_read"))
        assertEquals(FailureRouter.Kind.IN_CONTROL, r.classifyToolFailure("invalid json in arguments"))
    }

    @Test
    fun environmentToolErrorIsExternal() {
        val r = routerWith(mutableListOf(), null)
        assertEquals(FailureRouter.Kind.EXTERNAL, r.classifyToolFailure("Permission denied"))
        assertEquals(FailureRouter.Kind.EXTERNAL, r.classifyToolFailure("No such file or directory"))
        assertEquals(FailureRouter.Kind.EXTERNAL, r.classifyToolFailure("connection timed out"))
        assertEquals(FailureRouter.Kind.EXTERNAL, r.classifyToolFailure("No module named 'PIL'"))
    }

    @Test
    fun providerTurnErrorsAreExternalRepetitionAndIdleAreInControl() {
        val r = routerWith(mutableListOf(), null)
        assertEquals(FailureRouter.Kind.EXTERNAL, r.classifyTurnError(LlmErrorCode.Transport))
        assertEquals(FailureRouter.Kind.EXTERNAL, r.classifyTurnError(LlmErrorCode.Parse))
        assertEquals(FailureRouter.Kind.EXTERNAL, r.classifyTurnError(LlmErrorCode.Auth))
        assertEquals(FailureRouter.Kind.IN_CONTROL, r.classifyTurnError(LlmErrorCode.Repetition))
        assertEquals(FailureRouter.Kind.IN_CONTROL, r.classifyTurnError(LlmErrorCode.IdleTimeout))
    }

    @Test
    fun inControlFailureWritesMemoryNotLog() = runBlocking {
        val memory = mutableListOf<String>()
        val dir = Files.createTempDirectory("errlog").toFile()
        val r = routerWith(memory, dir)

        r.onToolFailure("read", "Invalid argument: missing 'path'", "conv-1")

        assertEquals(1, memory.size)
        assertTrue(memory.single().startsWith("Pitfall:"))
        assertEquals(0, (dir.listFiles()?.size ?: 0))
    }

    @Test
    fun externalFailureWritesSessionLogNotMemory() = runBlocking {
        val memory = mutableListOf<String>()
        val dir = Files.createTempDirectory("errlog").toFile()
        val r = routerWith(memory, dir)

        r.onToolFailure("read", "Permission denied", "conv-42")

        assertTrue("memory must stay empty for external failures", memory.isEmpty())
        val log = File(dir, "session-conv-42.log")
        assertTrue("expected session log file", log.exists())
        assertTrue(log.readText().contains("Permission denied"))
    }

    @Test
    fun sessionLogFileNameSanitisesConversationId() = runBlocking {
        val dir = Files.createTempDirectory("errlog").toFile()
        val r = routerWith(mutableListOf(), dir)

        r.onToolFailure("shell", "connection timed out", "a/b..c")

        val names = dir.listFiles()?.map { it.name }.orEmpty()
        assertTrue("id must be sanitised, got $names", names.any { it == "session-a_b..c.log" })
    }
}
