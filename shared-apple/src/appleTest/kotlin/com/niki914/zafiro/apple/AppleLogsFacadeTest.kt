// WHY: 保护：AppleLogsFacade 的日志轮转、保留上限裁剪、清空后重建新文件、防路径穿越读取与导出拼接
package com.niki914.zafiro.apple

import com.niki914.logging.Level
import com.niki914.logging.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.cstr
import kotlinx.cinterop.memScoped
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fwrite
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class AppleLogsFacadeTest {

    private lateinit var tempDir: String
    private lateinit var logsDir: String

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-logs-${NSUUID().UUIDString}"
        logsDir = "$tempDir/logs"
        NSFileManager.defaultManager.createDirectoryAtPath(logsDir, true, null, null)
    }

    @AfterTest
    fun tearDown() {
        NSFileManager.defaultManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun rotatesAndPrunesBeyondMaxRetainedFiles() {
        val facade = AppleLogsFacade(
            logsDir = logsDir,
            subsystem = "com.niki914.zafiro.test",
            maxBytesPerFile = 24L,
            maxRetainedFiles = 3,
        )
        Logger.setDebugProvider { true }
        Logger.install(facade.backend)

        repeat(6) { index ->
            facade.log(Level.INFO, "niki914_zafiro_LogTest", "entry-$index-payload-padding")
        }

        val files = facade.listLogFiles()
        assertTrue(files.size in 1..3, "expected 1..3 files, got ${files.size}")
        assertTrue(facade.exportAllLogsText().contains("entry-5-payload-padding"))
    }

    @Test
    fun rejectsPathTraversalInReadLogText() {
        val secretPath = "$tempDir/secret.log"
        val fp = fopen(secretPath, "w") ?: error("Unable to create secret file")
        try {
            memScoped {
                val payload = "top-secret"
                fwrite(payload.cstr, 1uL, payload.encodeToByteArray().size.toULong(), fp)
            }
        } finally {
            fclose(fp)
        }

        val facade = AppleLogsFacade(
            logsDir = logsDir,
            subsystem = "com.niki914.zafiro.test",
            maxBytesPerFile = 1024L,
            maxRetainedFiles = 4,
        )

        assertNull(facade.readLogText("../secret.log"))
        assertNull(facade.readLogText("nested/other.log"))
    }

    @Test
    fun writesToNewVisibleFileAfterClearLogs() {
        val facade = AppleLogsFacade(
            logsDir = logsDir,
            subsystem = "com.niki914.zafiro.test",
            maxBytesPerFile = 1024L * 1024L,
            maxRetainedFiles = 4,
        )
        Logger.setDebugProvider { true }
        Logger.install(facade.backend)

        facade.log(Level.INFO, "niki914_zafiro_LogTest", "before-clear-entry")
        facade.clearLogs()
        facade.log(Level.INFO, "niki914_zafiro_LogTest", "after-clear-entry")

        val exported = facade.exportAllLogsText()
        assertTrue(facade.listLogFiles().isNotEmpty())
        assertTrue(exported.contains("after-clear-entry"))
        assertFalse(exported.contains("before-clear-entry"))
        facade.close()
    }
}
