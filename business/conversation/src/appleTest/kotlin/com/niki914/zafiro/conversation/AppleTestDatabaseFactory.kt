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
