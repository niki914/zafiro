// WHY: 保护：AppleJsSandboxFileSystem 符号链接与不存在子路径的 realpath 规范化防逃逸以及文件读写删移拷边界
package com.niki914.zafiro.apple

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
class AppleJsSandboxFileSystemTest {

    private lateinit var tempDir: String
    private val fileManager = NSFileManager.defaultManager
    private val fs = AppleJsSandboxFileSystem()

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-js-fs-${NSUUID().UUIDString}"
        fileManager.createDirectoryAtPath(tempDir, true, null, null)
    }

    @AfterTest
    fun tearDown() {
        fileManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun canonicalizeResolvesSymlinkAndNonExistentLeafTraversal() {
        val sandboxDir = "$tempDir/sandbox"
        val outsideDir = "$tempDir/outside"
        fs.mkdirs(sandboxDir)
        fs.mkdirs(outsideDir)
        val linkPath = "$sandboxDir/escape_link"
        assertTrue(fileManager.createSymbolicLinkAtPath(linkPath, outsideDir, null))

        val canonicalOutside = fs.canonicalize(outsideDir)
        assertEquals("$canonicalOutside/new_dir/secret.txt", fs.canonicalize("$linkPath/new_dir/secret.txt"))
        assertEquals(
            "$canonicalOutside/secret.txt",
            fs.canonicalize("$sandboxDir/missing/../escape_link/secret.txt"),
        )
    }

    @Test
    fun writeAppendReadStatAndListRoundTripBytes() {
        val nestedFile = "$tempDir/sub/dir/note.txt"
        fs.writeBytes(nestedFile, "hello".encodeToByteArray())
        fs.appendBytes(nestedFile, " world".encodeToByteArray())

        assertTrue(fs.exists(nestedFile))
        assertContentEquals("hello world".encodeToByteArray(), fs.readBytes(nestedFile))

        val st = fs.stat(nestedFile)
        assertTrue(st.exists)
        assertTrue(st.isFile)
        assertFalse(st.isDirectory)
        assertEquals(11L, st.size)

        val entries = fs.list("$tempDir/sub/dir")
        assertEquals(listOf("note.txt"), entries.map { it.name })
    }

    @Test
    fun deleteRejectsNonEmptyDirectoryUnlessRecursiveAndMoveCopyOverwriteTarget() {
        val dir = "$tempDir/folder"
        val fileA = "$dir/a.txt"
        val fileB = "$tempDir/b.txt"
        fs.writeBytes(fileA, "alpha".encodeToByteArray())
        fs.writeBytes(fileB, "beta".encodeToByteArray())

        assertFailsWith<IllegalStateException> {
            fs.delete(dir, recursive = false)
        }

        fs.copy(fileA, fileB)
        assertEquals("alpha", fs.readBytes(fileB).decodeToString())

        val moved = "$tempDir/moved.txt"
        fs.writeBytes(moved, "old".encodeToByteArray())
        fs.move(fileB, moved)
        assertFalse(fs.exists(fileB))
        assertEquals("alpha", fs.readBytes(moved).decodeToString())

        fs.delete(dir, recursive = true)
        assertFalse(fs.exists(dir))
    }

    @Test
    fun moveAndCopyPreserveDestinationWhenSourceMissing() {
        val existingDst = "$tempDir/important.txt"
        val missingSrc = "$tempDir/does-not-exist.txt"
        fs.writeBytes(existingDst, "keep-me".encodeToByteArray())

        assertFailsWith<IllegalArgumentException> {
            fs.move(missingSrc, existingDst)
        }
        assertEquals("keep-me", fs.readBytes(existingDst).decodeToString())

        assertFailsWith<IllegalArgumentException> {
            fs.copy(missingSrc, existingDst)
        }
        assertEquals("keep-me", fs.readBytes(existingDst).decodeToString())
    }
}
