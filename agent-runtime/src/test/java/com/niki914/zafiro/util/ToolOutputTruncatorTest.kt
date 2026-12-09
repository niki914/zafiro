package com.niki914.zafiro.util

import com.niki914.zafiro.chat.util.SilentLoggerRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ToolOutputTruncatorTest {

    @get:Rule
    val silentLogger = SilentLoggerRule()

    @Test
    fun head_withinLimits_returnsUntouched() {
        val result = ToolOutputTruncator.truncateHead("a\nb\nc")
        assertFalse(result.truncated)
        assertEquals("a\nb\nc", result.content)
    }

    @Test
    fun head_overLineLimit_keepsFirstLines() {
        val content = (1..2500).joinToString("\n") { "line $it" }
        val result = ToolOutputTruncator.truncateHead(content, maxLines = 10)

        assertTrue(result.truncated)
        assertEquals(2500, result.totalLines)
        assertEquals(
            "line 1\nline 2\nline 3\nline 4\nline 5\nline 6\nline 7\nline 8\nline 9\nline 10",
            result.content
        )
    }

    @Test
    fun head_overByteLimit_stopsAtCompleteLines() {
        val content = "aa\nbb\ncc\ndd"
        val result = ToolOutputTruncator.truncateHead(content, maxLines = 100, maxBytes = 7)

        assertTrue(result.truncated)
        // WHY: "aa\nbb\ncc" is 8 UTF-8 bytes (> 7), so truncation stops at the last complete line ("aa\nbb").
        assertEquals("aa\nbb", result.content)
    }

    @Test
    fun head_keepsMultibyteLinesByBytes() {
        val content = "a\n中文\nb"
        val result = ToolOutputTruncator.truncateHead(content, maxLines = 100, maxBytes = 9)

        assertTrue(result.truncated)
        // WHY: "a\n中文" is 8 UTF-8 bytes (<= 9) while adding "\nb" reaches 10 bytes, so truncation keeps "a\n中文".
        assertEquals("a\n中文", result.content)
    }

    @Test
    fun tail_overLineLimit_keepsLastLines() {
        val content = (1..2500).joinToString("\n") { "line $it" }
        val result = ToolOutputTruncator.truncateTail(content, maxLines = 10)

        assertTrue(result.truncated)
        assertEquals(2500, result.totalLines)
        assertEquals(
            (2491..2500).joinToString("\n") { "line $it" },
            result.content,
        )
    }

    @Test
    fun tail_overByteLimit_keepsTailCompleteLines() {
        val content = "aa\nbb\ncc\ndd"
        val result = ToolOutputTruncator.truncateTail(content, maxLines = 100, maxBytes = 7)

        assertTrue(result.truncated)
        assertEquals("cc\ndd", result.content)
    }

    @Test
    fun tail_singleHugeLine_takesPartialEnd() {
        val content = "x".repeat(100)
        val result = ToolOutputTruncator.truncateTail(content, maxLines = 100, maxBytes = 10)

        assertTrue(result.truncated)
        assertEquals("x".repeat(10), result.content)
    }

    @Test
    fun tail_neverCutsMultibyteChar() {
        val content = "第一行\n第二行"
        val result = ToolOutputTruncator.truncateTail(content, maxLines = 100, maxBytes = 10)

        assertTrue(result.truncated)
        // WHY: "第二行" is 9 UTF-8 bytes plus 1 byte for the preceding newline, so maxBytes=10 keeps only "第二行" without splitting a character.
        assertEquals("第二行", result.content)
    }

    private fun tempDir(): File = Files.createTempDirectory("export").toFile()

    @Test
    fun filter_smallOutput_noExportAndFileDeleted() {
        val exportDir = tempDir()
        val transfer = File.createTempFile("tmp", ".log", tempDir())
        transfer.writeText("ok\n")

        val result = ToolOutputTruncator.filterForAgent("ok\n", transfer, exportDir)

        assertEquals("ok\n", result)
        assertFalse(transfer.exists())
        assertEquals(0, exportDir.listFiles()?.size)
    }

    @Test
    fun filter_truncated_movesTransferFileToExportDir() {
        val exportDir = tempDir()
        val transfer = File.createTempFile("tmp", ".log", tempDir())
        val big = "x\n".repeat(30000)
        transfer.writeText(big)

        val result = ToolOutputTruncator.filterForAgent(big, transfer, exportDir)

        assertTrue(result.contains("[Output truncated"))
        assertTrue(result.contains("[Full output: "))
        assertFalse(transfer.exists())
        val exported = exportDir.listFiles()!!.single()
        assertEquals(big, exported.readText())
    }

    @Test
    fun filter_truncatedWithoutFile_writesExportFile() {
        val exportDir = tempDir()
        val big = "y".repeat(60_000)

        val result =
            ToolOutputTruncator.filterForAgent(big, existingFile = null, exportDir = exportDir)

        assertTrue(result.contains("[Full output: "))
        val exported = exportDir.listFiles()!!.single()
        assertEquals(big, exported.readText())
    }

    @Test
    fun filter_truncatedWithoutExportDir_noPathHint() {
        val big = "z\n".repeat(30000)

        val result = ToolOutputTruncator.filterForAgent(big, existingFile = null, exportDir = null)

        assertTrue(result.contains("[Output truncated"))
        assertFalse(result.contains("[Full output"))
    }

    @Test
    fun filter_exportFileName_is8HexDotLog() {
        val exportDir = tempDir()
        ToolOutputTruncator.filterForAgent("z\n".repeat(30000), exportDir = exportDir)
        val name = exportDir.listFiles()!!.single().name
        assertTrue(name.matches(Regex("[0-9a-f]{8}\\.log")))
    }
}
