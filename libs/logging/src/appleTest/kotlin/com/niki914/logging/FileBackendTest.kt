// WHY: 保护：Apple FileBackend 的落盘内容与按 maxBytes 轮转，写坏会让日志文件为空或无限膨胀
package com.niki914.logging

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class FileBackendTest {

    private val dir = NSTemporaryDirectory() + "zafiro-logging-test"

    @BeforeTest
    fun setUp() {
        NSFileManager.defaultManager.removeItemAtPath(dir, null)
        NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)
    }

    @AfterTest
    fun tearDown() {
        NSFileManager.defaultManager.removeItemAtPath(dir, null)
    }

    @Test
    fun writesFormattedLineToFile() {
        val backend = FileBackend(Long.MAX_VALUE) { "$dir/log-0.txt" }
        backend.emit(Level.INFO, "Tag", "hello", null)
        assertTrue(read("$dir/log-0.txt").contains("I/Tag: hello"))
    }

    @Test
    fun rotatesToNextFileAfterMaxBytes() {
        var index = 0
        val backend = FileBackend(10L) { "$dir/log-${index++}.txt" }
        backend.emit(Level.INFO, "Tag", "one", null)
        backend.emit(Level.INFO, "Tag", "two", null)
        val first = read("$dir/log-0.txt")
        val second = read("$dir/log-1.txt")
        assertTrue(first.contains("one") && !first.contains("two"))
        assertTrue(second.contains("two"))
    }

    @Test
    fun swallowsIoFailureWithoutThrowing() {
        val blocker = "$dir/blocker"
        NSFileManager.defaultManager.createFileAtPath(blocker, null, null)
        val backend = FileBackend(Long.MAX_VALUE) { "$blocker/child.log" }
        backend.emit(Level.ERROR, "Tag", "boom", null)
        assertFalse(NSFileManager.defaultManager.fileExistsAtPath("$blocker/child.log"))
    }

    @Test
    fun keepsAppendingToSameFileBelowMaxBytes() {
        var index = 0
        val backend = FileBackend(Long.MAX_VALUE) { "$dir/log-${index++}.txt" }
        backend.emit(Level.INFO, "Tag", "one", null)
        backend.emit(Level.INFO, "Tag", "two", null)
        val only = read("$dir/log-0.txt")
        assertTrue(only.contains("one") && only.contains("two"))
        assertFalse(NSFileManager.defaultManager.fileExistsAtPath("$dir/log-1.txt"))
    }

    private fun read(path: String): String {
        val fp = fopen(path, "r") ?: return ""
        try {
            return memScoped {
                val buf = allocArray<ByteVar>(4096)
                buildString {
                    while (true) {
                        val n = fread(buf, 1uL, 4096uL, fp).toInt()
                        if (n <= 0) break
                        for (i in 0 until n) append(buf[i].toInt().toChar())
                    }
                }
            }
        } finally {
            fclose(fp)
        }
    }
}
