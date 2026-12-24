// WHY: 保护：platformImageCacheDir 的真实文件系统行为（Apple/JVM 仅列举普通文件、mtime 毫秒单位正确、拒绝路径穿越与目录删除）——删掉后 NSFileType 桥接或时间单位写错会导致孤儿图清理失效或误删宽限期内草稿图
package com.niki914.zafiro.conversation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImageCacheDirTest {

    @Test
    fun listFilesReturnsRegularFilesWithMillisMtimeAndSkipsSubdirectories() {
        withTempImageCacheDir {
            createFile("photo.jpg")
            createSubdir("nested")

            val files = cacheDir.listFiles()

            assertEquals(listOf("photo.jpg"), files.map { it.name })
            assertTrue(files.single().lastModifiedMs > 1_000_000_000_000L)
        }
    }

    @Test
    fun deleteRemovesRegularFile() {
        withTempImageCacheDir {
            createFile("target.jpg")

            assertTrue(cacheDir.delete("target.jpg"))
            assertFalse(exists("target.jpg"))
        }
    }

    @Test
    fun deleteRejectsPathTraversalAndSubdirectories() {
        withTempImageCacheDir {
            createFile("../escape.jpg")
            createSubdir("subdir")

            assertFalse(cacheDir.delete("../escape.jpg"))
            assertFalse(cacheDir.delete("subdir"))
            assertTrue(exists("../escape.jpg") && exists("subdir"))
        }
    }
}
