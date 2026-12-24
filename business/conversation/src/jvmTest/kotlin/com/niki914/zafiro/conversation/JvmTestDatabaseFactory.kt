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
