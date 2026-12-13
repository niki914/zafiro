package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.zafiro.chat.agentic.ToolExecutionPreflight
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.buildin.TextResultBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class FileToolsBuiltinTest {

    private lateinit var dir: File
    private lateinit var writeTool: WriteFileBuiltin
    private lateinit var editTool: EditFileBuiltin

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("file-tools-test").toFile()
        val preflight = ToolExecutionPreflight(
            listExecutionRules = { emptyList() },
            isUnlocked = { true },
            agentControlProvider = { null },
            permissionsProvider = { null },
            sandboxRootsProvider = { setOf(dir.absolutePath) },
        )
        writeTool = WriteFileBuiltin(anchorDir = dir, preflight = preflight)
        editTool = EditFileBuiltin(anchorDir = dir, preflight = preflight)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun write_createsParentDirectories() = runTest {
        val result = invoke(writeTool, """{"path":"sub/deep/a.txt","content":"hello"}""")
        assertEquals(TextToolResult.Status.Success, result.status)
        assertEquals("hello", File(dir, "sub/deep/a.txt").readText(Charsets.UTF_8))
    }

    @Test
    fun edit_success_keepsBom() = runTest {
        val file = File(dir, "a.txt")
        file.writeText("\uFEFFhello\nworld\n", Charsets.UTF_8)
        val result = invoke(
            editTool,
            """{"path":"a.txt","edits":[{"oldText":"world","newText":"there"}]}""",
        )
        assertEquals(TextToolResult.Status.Success, result.status)
        assertEquals("\uFEFFhello\nthere\n", file.readText(Charsets.UTF_8))
    }

    @Test
    fun edit_notFound_leavesFileUnchanged() = runTest {
        val file = File(dir, "a.txt")
        file.writeText("hello\n", Charsets.UTF_8)
        val result = invoke(
            editTool,
            """{"path":"a.txt","edits":[{"oldText":"absent","newText":"x"}]}""",
        )
        assertEquals(TextToolResult.Status.Failure, result.status)
        assertEquals("hello\n", file.readText(Charsets.UTF_8))
    }

    @Test
    fun edit_binaryFile_rejectedAndUnchanged() = runTest {
        val file = File(dir, "bin.dat")
        val bytes = byteArrayOf(0x61, 0x00, 0x62, 0xFF.toByte())
        file.writeBytes(bytes)
        val result = invoke(
            editTool,
            """{"path":"bin.dat","edits":[{"oldText":"a","newText":"x"}]}""",
        )
        assertEquals(TextToolResult.Status.Failure, result.status)
        assertTrue(bytes.contentEquals(file.readBytes()))
    }

    @Test
    fun write_overwritesExistingFile() = runTest {
        val file = File(dir, "a.txt")
        file.writeText("old", Charsets.UTF_8)
        val result = invoke(writeTool, """{"path":"a.txt","content":"new"}""")
        assertEquals(TextToolResult.Status.Success, result.status)
        assertEquals("new", file.readText(Charsets.UTF_8))
    }

    @Test
    fun write_toDirectory_fails() = runTest {
        File(dir, "sub").mkdir()
        val result = invoke(writeTool, """{"path":"sub","content":"x"}""")
        assertEquals(TextToolResult.Status.Failure, result.status)
    }

    @Test
    fun edit_missingFile_fails() = runTest {
        val result = invoke(
            editTool,
            """{"path":"missing.txt","edits":[{"oldText":"a","newText":"x"}]}""",
        )
        assertEquals(TextToolResult.Status.Failure, result.status)
    }

    @Test
    fun edit_crlfFile_writtenBackAsLf() = runTest {
        val file = File(dir, "a.txt")
        file.writeText("hello\r\nworld\r\n", Charsets.UTF_8)
        val result = invoke(
            editTool,
            """{"path":"a.txt","edits":[{"oldText":"world","newText":"there"}]}""",
        )
        assertEquals(TextToolResult.Status.Success, result.status)
        assertEquals("hello\nthere\n", file.readText(Charsets.UTF_8))
    }

    @Test
    fun edit_editsAsJsonString_accepted() = runTest {
        val file = File(dir, "a.txt")
        file.writeText("hello\nworld\n", Charsets.UTF_8)
        val result = invoke(
            editTool,
            """{"path":"a.txt","edits":"[{\"oldText\":\"world\",\"newText\":\"there\"}]"}""",
        )
        assertEquals(TextToolResult.Status.Success, result.status)
        assertEquals("hello\nthere\n", file.readText(Charsets.UTF_8))
    }

    @Test
    fun edit_editsAsSingleObject_accepted() = runTest {
        val file = File(dir, "a.txt")
        file.writeText("hello\nworld\n", Charsets.UTF_8)
        val result = invoke(
            editTool,
            """{"path":"a.txt","edits":{"oldText":"world","newText":"there"}}""",
        )
        assertEquals(TextToolResult.Status.Success, result.status)
        assertEquals("hello\nthere\n", file.readText(Charsets.UTF_8))
    }

    @Test
    fun edit_legacyTopLevelOldAndNew_accepted() = runTest {
        val file = File(dir, "a.txt")
        file.writeText("hello\nworld\n", Charsets.UTF_8)
        val result = invoke(
            editTool,
            """{"path":"a.txt","oldText":"world","newText":"there"}""",
        )
        assertEquals(TextToolResult.Status.Success, result.status)
        assertEquals("hello\nthere\n", file.readText(Charsets.UTF_8))
    }

    @Test
    fun tools_defaultEnabled() {
        assertTrue(writeTool.defaultEnabled)
        assertTrue(editTool.defaultEnabled)
    }

    private suspend fun invoke(
        tool: TextResultBuiltinTool,
        argumentsJson: String,
    ): TextToolResult {
        val raw = tool.invokeRawJson(BuiltinToolRequest(name = tool.name, argumentsJson = argumentsJson))
        return TextToolResultCodec.decode(raw) ?: error("undecodable result: $raw")
    }
}
