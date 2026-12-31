package com.niki914.zafiro.conversation

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

actual fun createTestDatabase(): ConversationDatabase = createInMemoryConversationDatabase()

@OptIn(ExperimentalUuidApi::class, ExperimentalForeignApi::class)
actual suspend fun withMigratedV2TestDatabase(
    seedV2: (SQLiteConnection) -> Unit,
    block: suspend (ConversationDatabase) -> Unit,
) {
    val tempDir = NSTemporaryDirectory().trimEnd('/')
    val path = "$tempDir/zafiro-conv-mig-${Uuid.random()}.db"
    try {
        val connection = BundledSQLiteDriver().open(path)
        try {
            initializeV2Schema(connection)
            seedV2(connection)
        } finally {
            connection.close()
        }
        val database = createConversationDatabase(path)
        try {
            block(database)
        } finally {
            database.close()
        }
    } finally {
        val manager = NSFileManager.defaultManager
        listOf("", "-wal", "-shm").forEach { suffix ->
            manager.removeItemAtPath("$path$suffix", null)
        }
    }
}

@OptIn(ExperimentalUuidApi::class, ExperimentalForeignApi::class)
internal actual fun withTempImageCacheDir(block: TempImageCacheFixture.() -> Unit) {
    val manager = NSFileManager.defaultManager
    val root = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-img-cache-${Uuid.random()}"
    val cacheRoot = "$root/$IMAGE_CACHE_DIR_NAME"
    manager.createDirectoryAtPath(
        path = cacheRoot,
        withIntermediateDirectories = true,
        attributes = null,
        error = null,
    )
    val fixture = object : TempImageCacheFixture {
        override val cacheDir: ImageCacheDir = platformImageCacheDir(cacheRoot)

        override fun createFile(relativePath: String) {
            val target = "$cacheRoot/$relativePath"
            val parent = target.substringBeforeLast('/')
            manager.createDirectoryAtPath(
                path = parent,
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
            manager.createFileAtPath(target, contents = null, attributes = null)
        }

        override fun createSubdir(name: String) {
            manager.createDirectoryAtPath(
                path = "$cacheRoot/$name",
                withIntermediateDirectories = true,
                attributes = null,
                error = null,
            )
        }

        override fun exists(relativePath: String): Boolean =
            manager.fileExistsAtPath("$cacheRoot/$relativePath")
    }
    try {
        fixture.block()
    } finally {
        manager.removeItemAtPath(root, error = null)
    }
}
