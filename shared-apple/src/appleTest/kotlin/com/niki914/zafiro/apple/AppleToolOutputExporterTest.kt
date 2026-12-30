// WHY: 保护：AppleToolOutputExporter 8 位十六进制日志落盘与按文件数、字节数、过期时间裁剪分支
package com.niki914.zafiro.apple

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUUID
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.stringWithContentsOfFile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class AppleToolOutputExporterTest {

    private lateinit var tempDir: String
    private val fileManager = NSFileManager.defaultManager

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-tool-output-${NSUUID().UUIDString}"
        fileManager.createDirectoryAtPath(tempDir, true, null, null)
    }

    @AfterTest
    fun tearDown() {
        fileManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun exportsContentToEightHexLogFileAndCreatesMissingDir() {
        val exportDir = "$tempDir/nested/tool_output"
        val exporter = AppleToolOutputExporter(toolOutputDir = exportDir)

        val path = exporter.invoke("line-1\nline-2\n")
        assertNotNull(path)
        assertTrue(path.startsWith("$exportDir/"))
        val fileName = path.substringAfterLast('/')
        assertTrue(Regex("^[0-9a-f]{8}\\.log$").matches(fileName))
        assertEquals(
            "line-1\nline-2\n",
            NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null),
        )
    }

    @Test
    fun prunesOldestFilesWhenOverMaxFilesAndLeavesSubdirectoriesUntouched() {
        val exportDir = "$tempDir/tool_output"
        val subDir = "$exportDir/keep_dir"
        fileManager.createDirectoryAtPath(subDir, true, null, null)
        val exporter = AppleToolOutputExporter(
            toolOutputDir = exportDir,
            maxFiles = 2,
            maxBytes = 1024L * 1024L,
            maxAgeMs = 7L * 24L * 60L * 60L * 1000L,
            nowMsProvider = { 2_000_000_000_000L },
        )

        val first = exporter.invoke("first")!!
        setMtimeMs(first, 1_999_999_000_000L)
        val second = exporter.invoke("second")!!
        setMtimeMs(second, 1_999_999_500_000L)
        val third = exporter.invoke("third")!!

        assertFalse(fileManager.fileExistsAtPath(first))
        assertTrue(fileManager.fileExistsAtPath(second))
        assertTrue(fileManager.fileExistsAtPath(third))
        assertTrue(fileManager.fileExistsAtPath(subDir))
    }

    @Test
    fun prunesExpiredAndOverByteLimitWithoutDeletingJustWrittenFile() {
        val exportDir = "$tempDir/tool_output_bytes"
        val nowMs = 2_000_000_000_000L
        val exporter = AppleToolOutputExporter(
            toolOutputDir = exportDir,
            maxFiles = 10,
            maxBytes = 8L,
            maxAgeMs = 10_000L,
            nowMsProvider = { nowMs },
        )

        val expired = exporter.invoke("old")!!
        setMtimeMs(expired, nowMs - 60_000L)
        val recent = exporter.invoke("123456")!!
        setMtimeMs(recent, nowMs - 1_000L)
        val newest = exporter.invoke("abcdefghij")!!

        assertFalse(fileManager.fileExistsAtPath(expired))
        assertFalse(fileManager.fileExistsAtPath(recent))
        assertTrue(fileManager.fileExistsAtPath(newest))
    }

    private fun setMtimeMs(path: String, epochMs: Long) {
        val date = NSDate.dateWithTimeIntervalSince1970(epochMs / 1000.0)
        fileManager.setAttributes(
            mapOf<Any?, Any?>(NSFileModificationDate to date),
            ofItemAtPath = path,
            error = null,
        )
    }
}
