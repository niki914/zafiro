// WHY: 保护跨端 Room KMP 的真实 SQLite 行为（级联删、分支折叠 SQL、事务原子性与顺序约束、V2->V4 迁移）——删掉后某端 driver 关外键、SQL 改坏或备份 REPLACE 级联误删条目时无人拦截
package com.niki914.zafiro.conversation

import androidx.sqlite.execSQL
import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ConversationDatabaseTest {
    private lateinit var database: ConversationDatabase
    private lateinit var dao: ConversationDao

    @BeforeTest
    fun setUp() {
        Logger.install(
            object : Backend {
                override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
            },
        )
        database = createTestDatabase()
        dao = database.conversationDao()
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun deleteConversationCascadesToEntries() = runTest {
        dao.insertConversation(conversationEntity(id = "c1", rootId = "c1"))
        dao.insertEntries(
            listOf(
                entryEntity(conversationId = "c1", id = "e1"),
                entryEntity(conversationId = "c1", id = "e2", parentId = "e1"),
            ),
        )

        dao.deleteConversation("c1")

        assertNull(dao.getConversation("c1"))
        assertEquals(0, dao.countEntries("c1"))
    }

    @Test
    fun observeLatestBranchesFoldsByRootIdAndOrdersByUpdatedAt() = runTest {
        dao.insertConversation(conversationEntity(id = "root-a", rootId = "root-a", updatedAt = 100L))
        dao.insertConversation(
            conversationEntity(
                id = "branch-a2",
                rootId = "root-a",
                parentId = "root-a",
                forkTurn = 1,
                updatedAt = 300L,
            ),
        )
        dao.insertConversation(conversationEntity(id = "root-b", rootId = "root-b", updatedAt = 200L))

        val visible = dao.observeLatestBranches().first()

        assertEquals(listOf("branch-a2", "root-b"), visible.map { it.id })
    }

    @Test
    fun appendEntriesTransactionCommitsProgressIdempotentlyWithoutBumpingUpdatedAt() = runTest {
        dao.insertConversation(conversationEntity(id = "c1", rootId = "c1", updatedAt = 500L))
        val entry = entryEntity(conversationId = "c1", id = "e1")

        dao.appendEntriesTransaction(
            conversationId = "c1",
            entries = listOf(entry),
            leafId = "e1",
            lastMessagePreview = "hello",
            turnCount = 1,
        )
        dao.appendEntriesTransaction(
            conversationId = "c1",
            entries = listOf(entry, entryEntity(conversationId = "c1", id = "e2", parentId = "e1")),
            leafId = "e2",
            lastMessagePreview = "world",
            turnCount = 2,
        )

        val row = requireNotNull(dao.getConversation("c1"))
        assertEquals("e2", row.leafId)
        assertEquals("world", row.lastMessagePreview)
        assertEquals(500L, row.updatedAt)
        assertEquals(2, dao.countEntries("c1"))
    }

    @Test
    fun forkConversationTransactionAllowsSharedEntryIdsAcrossConversations() = runTest {
        dao.insertConversation(conversationEntity(id = "src", rootId = "src"))
        dao.insertEntries(listOf(entryEntity(conversationId = "src", id = "shared-entry")))

        dao.forkConversationTransaction(
            conversation = conversationEntity(id = "fork", rootId = "fork", leafId = "shared-entry"),
            entries = listOf(entryEntity(conversationId = "fork", id = "shared-entry")),
        )

        assertEquals(listOf("shared-entry"), dao.listEntries("src").map { it.id })
        assertEquals(listOf("shared-entry"), dao.listEntries("fork").map { it.id })
    }

    @Test
    fun applyBackupTransactionReplacesTargetEntriesWithoutCascadeWipingNewRows() = runTest {
        dao.insertConversation(conversationEntity(id = "keep", rootId = "keep", title = "old"))
        dao.insertEntries(listOf(entryEntity(conversationId = "keep", id = "old-e1")))
        dao.insertConversation(conversationEntity(id = "drop", rootId = "drop"))
        dao.insertEntries(listOf(entryEntity(conversationId = "drop", id = "drop-e1")))

        dao.applyBackupTransaction(
            deleteIds = listOf("drop"),
            conversations = listOf(conversationEntity(id = "keep", rootId = "keep", title = "restored", leafId = "new-e1")),
            entries = listOf(entryEntity(conversationId = "keep", id = "new-e1")),
        )

        val snapshot = dao.readConsistentForBackup()
        assertEquals(listOf("keep"), snapshot.conversations.map { it.id })
        assertEquals("restored", snapshot.conversations.single().title)
        assertEquals(listOf("new-e1"), snapshot.entries.map { it.id })
    }

    // WHY: keyset cursor prevents duplicate or skipped rows when new entries are inserted mid-backup.
    @Test
    fun backupEntryPageWalkCoversExistingRowsOnceDespiteInsertDuringWalk() = runTest {
        dao.insertConversation(conversationEntity(id = "c1", rootId = "c1"))
        dao.insertConversation(conversationEntity(id = "c2", rootId = "c2"))
        dao.insertEntries(
            listOf(
                entryEntity(conversationId = "c1", id = "e1"),
                entryEntity(conversationId = "c1", id = "e2"),
                entryEntity(conversationId = "c2", id = "e1"),
            ),
        )

        val seen = mutableListOf<String>()
        var afterConversationId = ""
        var afterId = ""
        var firstPage = true
        while (true) {
            val page = dao.listEntriesPageForBackup(afterConversationId, afterId, limit = 2)
            if (page.isEmpty()) break
            if (firstPage) {
                firstPage = false
                dao.insertConversation(conversationEntity(id = "c0", rootId = "c0"))
                dao.insertEntries(listOf(entryEntity(conversationId = "c0", id = "e0")))
            }
            seen += page.map { "${it.conversationId}/${it.id}" }
            afterConversationId = page.last().conversationId
            afterId = page.last().id
        }

        assertEquals(listOf("c1/e1", "c1/e2", "c2/e1"), seen)
    }

    @Test
    fun migrationV2ToV4PreservesLegacyRowsAndBackfillsBranchColumns() = runTest {
        withMigratedV2TestDatabase(
            seedV2 = { connection ->
                connection.execSQL(
                    "INSERT INTO conversation VALUES ('c1', 'Legacy', 0, 1000, 1000, 'preview', 1, '', 'e1')",
                )
                connection.execSQL(
                    "INSERT INTO conversation_entry VALUES ('c1', 'e1', NULL, 1000, '{\"text\":\"msg\"}')",
                )
            },
        ) { migratedDb ->
            val migratedDao = migratedDb.conversationDao()
            val row = migratedDao.getConversation("c1")
            assertNotNull(row)
            assertEquals("c1", row.rootId)
            assertEquals("", row.configId)
            assertEquals(false, row.hasUnread)
            assertNull(row.parentId)
            assertNull(row.forkTurn)
            assertEquals(listOf("e1"), migratedDao.listEntries("c1").map { it.id })
        }
    }

    private fun conversationEntity(
        id: String,
        rootId: String,
        title: String = "Title",
        updatedAt: Long = 1000L,
        leafId: String? = null,
        parentId: String? = null,
        forkTurn: Int? = null,
    ) = ConversationEntity(
        id = id,
        title = title,
        titleEdited = false,
        createdAt = 1000L,
        updatedAt = updatedAt,
        lastMessagePreview = "preview",
        turnCount = 1,
        leafId = leafId,
        rootId = rootId,
        parentId = parentId,
        forkTurn = forkTurn,
    )

    private fun entryEntity(
        conversationId: String,
        id: String,
        parentId: String? = null,
    ) = ConversationEntryEntity(
        conversationId = conversationId,
        id = id,
        parentId = parentId,
        timestamp = 1000L,
        messageJson = "{\"text\":\"hello\"}",
    )
}
