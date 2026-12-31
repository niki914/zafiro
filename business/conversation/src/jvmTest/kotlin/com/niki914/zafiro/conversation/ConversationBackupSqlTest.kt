// WHY: guards VACUUM INTO snapshot export and prepared-statement Merge/Overwrite/Delete import against real SQLite FK and column-list bugs.
package com.niki914.zafiro.conversation

import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConversationBackupSqlTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun vacuumExportAndPreparedMergeKeepsLocalAndAddsIncoming() = runBlocking {
        val srcDb = createConversationDatabase(File(folder.root, "src.db").absolutePath)
        val dstDb = createConversationDatabase(File(folder.root, "dst.db").absolutePath)
        val snapshotFile = File(folder.root, "snap.db")
        try {
            val srcRepo = ConversationRepository(srcDb)
            val dstRepo = ConversationRepository(dstDb)

            srcRepo.createConversation("c1", "src-c1", title = "src-c1", now = 10L)
            srcRepo.insertEntries("c1", listOf(entry("e1", "from-src-c1")))
            srcRepo.createConversation("c2", "src-c2", title = "src-c2", now = 20L)
            srcRepo.insertEntries("c2", listOf(entry("e2", "from-src-c2")))

            dstRepo.createConversation("c1", "local-c1", title = "local-c1", now = 30L)
            dstRepo.insertEntries("c1", listOf(entry("e1", "from-local-c1")))

            srcRepo.exportDatabaseSnapshot(snapshotFile.absolutePath)
            assertTrue(snapshotFile.isFile && snapshotFile.length() > 0)

            val snapDb = createConversationDatabase(snapshotFile.absolutePath)
            try {
                val snapRepo = ConversationRepository(snapDb)
                val localIds = dstRepo.backupConversations().map { it.id }.toSet()
                val toAdd = snapRepo.backupConversations().filter { it.id !in localIds }
                val addIds = toAdd.map { it.id }.toSet()
                val snapEntries = snapRepo.backupEntryPage("", "", 100)

                dstRepo.applyBackupPrepared(
                    deleteIds = emptyList(),
                    conversations = toAdd,
                ) { emit ->
                    snapEntries.filter { it.conversationId in addIds }.forEach { row ->
                        emit(row.conversationId, row.id, row.parentId, row.timestamp, row.messageJson)
                    }
                }
            } finally {
                snapDb.close()
            }

            val convs = dstRepo.backupConversations().associateBy { it.id }
            assertEquals("local-c1", convs.getValue("c1").title)
            assertEquals("src-c2", convs.getValue("c2").title)
            val c1Text = (dstRepo.getConversation("c1")!!.snapshot.entries.single().message as Message.User)
                .content.filterIsInstance<ContentBlock.Text>().single().text
            val c2Text = (dstRepo.getConversation("c2")!!.snapshot.entries.single().message as Message.User)
                .content.filterIsInstance<ContentBlock.Text>().single().text
            assertEquals("from-local-c1", c1Text)
            assertEquals("from-src-c2", c2Text)
        } finally {
            srcDb.close()
            dstDb.close()
        }
    }

    @Test
    fun preparedOverwriteReplacesSameAndDeletesRemovedIds() = runBlocking {
        val srcDb = createConversationDatabase(File(folder.root, "src2.db").absolutePath)
        val dstDb = createConversationDatabase(File(folder.root, "dst2.db").absolutePath)
        val snapshotFile = File(folder.root, "snap2.db")
        try {
            val srcRepo = ConversationRepository(srcDb)
            val dstRepo = ConversationRepository(dstDb)

            srcRepo.createConversation("c1", "new-c1", title = "new-c1", now = 10L)
            srcRepo.insertEntries("c1", listOf(entry("e-new", "replaced-msg")))

            dstRepo.createConversation("c1", "old-c1", title = "old-c1", now = 10L)
            dstRepo.insertEntries("c1", listOf(entry("e-old", "old-msg")))
            dstRepo.createConversation("c-drop", "drop", title = "drop", now = 20L)
            dstRepo.insertEntries("c-drop", listOf(entry("e-drop", "drop-msg")))

            srcRepo.exportDatabaseSnapshot(snapshotFile.absolutePath)

            val snapDb = createConversationDatabase(snapshotFile.absolutePath)
            try {
                val snapRepo = ConversationRepository(snapDb)
                val incoming = snapRepo.backupConversations()
                val snapEntries = snapRepo.backupEntryPage("", "", 100)
                dstRepo.applyBackupFromDb(
                    sourceDbPath = snapshotFile.absolutePath,
                    deleteIds = listOf("c-drop"),
                    replaceSame = true,
                    conversations = incoming,
                ) { emit ->
                    snapEntries.forEach { row ->
                        emit(row.conversationId, row.id, row.parentId, row.timestamp, row.messageJson)
                    }
                }
            } finally {
                snapDb.close()
            }

            assertEquals(listOf("c1"), dstRepo.backupConversations().map { it.id })
            assertEquals("new-c1", dstRepo.backupConversations().single().title)
            val entryIds = dstRepo.getConversation("c1")!!.snapshot.entries.map { it.id }
            assertEquals(listOf("e-new"), entryIds)
        } finally {
            srcDb.close()
            dstDb.close()
        }
    }

    private fun entry(id: String, text: String): ConversationEntry {
        return ConversationEntry(
            id = id,
            parentId = null,
            timestamp = 1L,
            message = Message.User(listOf(ContentBlock.Text(text))),
        )
    }
}
