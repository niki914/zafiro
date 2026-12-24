package com.niki914.zafiro.conversation

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import java.io.File
import java.nio.file.Files

actual fun createTestDatabase(): ConversationDatabase = createInMemoryConversationDatabase()

actual suspend fun withMigratedV2TestDatabase(
    seedV2: (SQLiteConnection) -> Unit,
    block: suspend (ConversationDatabase) -> Unit,
) {
    val dbFile = Files.createTempFile("zafiro-conv-mig-", ".db").toFile()
    val path = dbFile.absolutePath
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
        listOf("", "-wal", "-shm").forEach { suffix ->
            File("$path$suffix").delete()
        }
    }
}

internal actual fun withTempImageCacheDir(block: TempImageCacheFixture.() -> Unit) {
    val root = Files.createTempDirectory("zafiro-img-cache-").toFile()
    val cacheRoot = File(root, IMAGE_CACHE_DIR_NAME).apply { mkdirs() }
    val fixture = object : TempImageCacheFixture {
        override val cacheDir: ImageCacheDir = platformImageCacheDir(cacheRoot.absolutePath)

        override fun createFile(relativePath: String) {
            val file = File(cacheRoot, relativePath)
            file.parentFile?.mkdirs()
            file.writeText("x")
        }

        override fun createSubdir(name: String) {
            File(cacheRoot, name).mkdirs()
        }

        override fun exists(relativePath: String): Boolean = File(cacheRoot, relativePath).exists()
    }
    try {
        fixture.block()
    } finally {
        root.deleteRecursively()
    }
}
