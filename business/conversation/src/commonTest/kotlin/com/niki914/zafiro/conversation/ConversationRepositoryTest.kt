// WHY: 保护：ConversationRepository 的跨端核心行为（分支组折叠与删除隔离、Fork/Regenerate/Rewind 截断与前缀防叠、全文搜索、孤儿图片引用与宽限期清理）——删掉后分支误删、前缀叠写、搜索误命中 JSON 键或误删在用图片会漏到用户端
package com.niki914.zafiro.conversation

import com.niki914.logging.Backend
import com.niki914.logging.Level
import com.niki914.logging.Logger
import com.niki914.okia.conversation.ConversationEntry
import com.niki914.okia.message.AssistantMessage
import com.niki914.okia.message.ContentBlock
import com.niki914.okia.message.Message
import com.niki914.okia.message.ToolCallOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConversationRepositoryTest {
    private lateinit var database: ConversationDatabase
    private lateinit var imageCache: InMemoryImageCacheDir
    private lateinit var repository: ConversationRepository
    private var fakeNowMs: Long = 1_000_000L

    @BeforeTest
    fun setUp() {
        Logger.install(
            object : Backend {
                override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) = Unit
            },
        )
        fakeNowMs = 1_000_000L
        database = createTestDatabase()
        imageCache = InMemoryImageCacheDir()
        repository = ConversationRepository(
            database = database,
            imageCacheDir = imageCache,
            nowMs = { fakeNowMs },
        )
    }

    @AfterTest
    fun tearDown() {
        database.close()
    }

    @Test
    fun insertEntriesIsIdempotentAndPassesNullLeafThrough() = runTest {
        val id = repository.createConversation("session-1", "hi")
        val entries = linearEntries(
            Message.User(listOf(ContentBlock.Text("q1"))),
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("a1")))),
            Message.ToolResult("c1", "search", ToolCallOutcome.Success("result")),
        )

        repository.insertEntries(id, entries)
        repository.insertEntries(id, entries)

        val snapshot = requireNotNull(repository.getConversation(id)).snapshot
        assertEquals(3, snapshot.entries.size)
        assertNull(snapshot.leafId)
        assertEquals(entries.map { it.message }, snapshot.entries.map { it.message })
    }

    @Test
    fun forkAtTurnForkKeepsWholeTurnAndAvoidsStackingPrefix() = runTest {
        val sourceId = repository.createConversation("session-src", "hi", title = "Fork · original")
        val entries = linearEntries(
            Message.User(listOf(ContentBlock.Text("u1"))),
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("a1")))),
            Message.User(listOf(ContentBlock.Text("u2"))),
        )
        repository.insertEntries(sourceId, entries)
        repository.updateLeafId(sourceId, entries.last().id)

        val result = requireNotNull(repository.forkAtTurn(sourceId, turnIndex = 0, kind = ForkKind.Fork))
        val newRecord = requireNotNull(repository.getConversation(result.newConversationId))

        assertEquals("Fork · original", newRecord.summary.title)
        assertEquals(listOf(entries[0].id, entries[1].id), newRecord.snapshot.entries.map { it.id })
        assertEquals("", result.promptText)
    }

    @Test
    fun forkAtTurnRegenerateJoinsBranchGroupAndExtractsInput() = runTest {
        val sourceId = repository.createConversation("session-src", "original")
        val entries = linearEntries(
            Message.User(
                listOf(
                    ContentBlock.Text("u1"),
                    ContentBlock.Image("/image.jpg", "image/jpeg"),
                ),
            ),
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("a1")))),
            Message.User(listOf(ContentBlock.Text("u2"))),
        )
        repository.insertEntries(sourceId, entries)
        repository.updateLeafId(sourceId, entries.last().id)

        val result = requireNotNull(repository.forkAtTurn(sourceId, turnIndex = 0, kind = ForkKind.Regenerate))
        val newRecord = requireNotNull(repository.getConversation(result.newConversationId))

        assertEquals("original", newRecord.summary.title)
        assertEquals(sourceId, newRecord.summary.rootId)
        assertEquals(0, newRecord.summary.forkTurn)
        assertTrue(newRecord.snapshot.entries.isEmpty())
        assertEquals("u1", result.promptText)
        assertEquals(listOf("/image.jpg"), result.images.map { it.path })
    }

    @Test
    fun forkAtTurnRewindExtractsTargetTurnInput() = runTest {
        val sourceId = repository.createConversation("session-src", "original")
        val entries = linearEntries(
            Message.User(listOf(ContentBlock.Text("u1"))),
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("a1")))),
            Message.User(listOf(ContentBlock.Text("u2"))),
        )
        repository.insertEntries(sourceId, entries)
        repository.updateLeafId(sourceId, entries.last().id)

        val result = requireNotNull(repository.forkAtTurn(sourceId, turnIndex = 1, kind = ForkKind.Rewind))
        val newRecord = requireNotNull(repository.getConversation(result.newConversationId))

        assertEquals("Rewind · original", newRecord.summary.title)
        assertEquals(2, newRecord.snapshot.entries.size)
        assertEquals("u2", result.promptText)
    }

    @Test
    fun forkAtTurnReturnsNullWhenSourceOrTurnMissing() = runTest {
        val sourceId = repository.createConversation("session-src", "original")
        val entries = linearEntries(Message.User(listOf(ContentBlock.Text("u1"))))
        repository.insertEntries(sourceId, entries)
        repository.updateLeafId(sourceId, entries.last().id)

        assertNull(repository.forkAtTurn("missing", turnIndex = 0, kind = ForkKind.Fork))
        assertNull(repository.forkAtTurn(sourceId, turnIndex = 1, kind = ForkKind.Fork))
    }

    @Test
    fun forkConversationCopiesAllEntriesAndConfigId() = runTest {
        val sourceId = repository.createConversation("session-src", "original", configId = "cfg-1")
        val entries = linearEntries(
            Message.User(listOf(ContentBlock.Text("u1"))),
            Message.Assistant(AssistantMessage(listOf(ContentBlock.Text("a1")))),
        )
        repository.insertEntries(sourceId, entries)
        repository.updateLeafId(sourceId, entries.last().id)

        val forkedId = requireNotNull(repository.forkConversation(sourceId))
        val forked = requireNotNull(repository.getConversation(forkedId))

        assertEquals("Fork · original", forked.summary.title)
        assertEquals("cfg-1", forked.configId)
        assertEquals(2, forked.snapshot.entries.size)
    }

    @Test
    fun observeConversationsCollapsesBranchGroupToMostRecentlyUpdated() = runTest {
        val sourceId = repository.createConversation("session-src", "original", now = 1000L)
        val entries = linearEntries(Message.User(listOf(ContentBlock.Text("u1"))))
        repository.insertEntries(sourceId, entries)
        repository.updateLeafId(sourceId, entries.last().id)
        assertTrue(repository.branchGroup(sourceId).isEmpty())

        val regen = requireNotNull(repository.forkAtTurn(sourceId, turnIndex = 0, kind = ForkKind.Regenerate, now = 2000L))
        assertEquals(2, repository.branchGroup(regen.newConversationId).size)
        assertEquals(regen.newConversationId, repository.observeConversations().first().single().id)

        repository.touchConversation(sourceId, now = 3000L)
        assertEquals(sourceId, repository.latestBranchId(sourceId))
        assertEquals(sourceId, repository.observeConversations().first().single().id)
    }

    @Test
    fun deleteConversationRemovesWholeRegenGroupWithoutAffectingForkRelatives() = runTest {
        val a = repository.createConversation("a", "A")
        repository.insertEntries(a, linearEntries(Message.User(listOf(ContentBlock.Text("u1")))))
        val b = requireNotNull(repository.forkAtTurn(a, turnIndex = 0, kind = ForkKind.Fork)).newConversationId
        repository.insertEntries(b, linearEntries(Message.User(listOf(ContentBlock.Text("u1")))))

        val c = requireNotNull(repository.forkAtTurn(b, turnIndex = 0, kind = ForkKind.Regenerate)).newConversationId
        val d = requireNotNull(repository.forkAtTurn(b, turnIndex = 0, kind = ForkKind.Regenerate)).newConversationId
        repository.insertEntries(c, linearEntries(Message.User(listOf(ContentBlock.Text("u1")))))
        val e = requireNotNull(repository.forkAtTurn(c, turnIndex = 0, kind = ForkKind.Fork)).newConversationId

        repository.deleteConversation(d)

        assertFalse(repository.exists(b))
        assertFalse(repository.exists(c))
        assertFalse(repository.exists(d))
        assertTrue(repository.exists(a))
        assertTrue(repository.exists(e))
    }

    @Test
    fun renameConversationUpdatesWholeBranchGroup() = runTest {
        val rootId = repository.createConversation("session-1", "original")
        val entries = linearEntries(Message.User(listOf(ContentBlock.Text("u1"))))
        repository.insertEntries(rootId, entries)
        repository.updateLeafId(rootId, entries.last().id)
        val regen = requireNotNull(repository.forkAtTurn(rootId, turnIndex = 0, kind = ForkKind.Regenerate))

        repository.renameConversation(regen.newConversationId, "new title")

        assertEquals("new title", requireNotNull(repository.getConversation(rootId)).summary.title)
        assertEquals("new title", requireNotNull(repository.getConversation(regen.newConversationId)).summary.title)
    }

    @Test
    fun searchConversationsMatchesTitleBodyAndIgnoresRawJsonKeys() = runTest {
        repository.createConversation("s-title", "first", title = "Kotlin Coroutines")
        val bodyId = repository.createConversation("s-body", "General Chat")
        val bodyText = "这是一段很长的前置文本用于验证滑动窗口提取算法是否能准确聚焦关键词并省略前后超长内容"
        repository.insertEntries(
            bodyId,
            linearEntries(
                Message.Assistant(AssistantMessage(listOf(ContentBlock.Text(bodyText)))),
                Message.ToolResult("uniqueToolCallId123", "search", ToolCallOutcome.Success("clean output")),
            ),
        )

        assertTrue(repository.searchConversations("   ").isEmpty())
        val titleHit = repository.searchConversations("Coroutines").single()
        assertTrue(titleHit.matchedInTitle)
        assertFalse(titleHit.matchedInBody)

        val bodyHit = repository.searchConversations("滑动窗口").single()
        assertTrue(bodyHit.matchedInBody)
        assertTrue(requireNotNull(bodyHit.matchedSnippet).contains("滑动窗口"))

        assertTrue(repository.searchConversations("uniqueToolCallId123").isEmpty())
    }

    @Test
    fun deleteConversationDeletesOrphanUserAndScreenshotImagesOnlyWhenUnreferenced() = runTest {
        val sharedPath = "/sandbox/image_cache/shared01.jpg"
        val screenshotPath = "/sandbox/image_cache/screen01.jpg"
        imageCache.put("shared01.jpg", lastModifiedMs = 100L)
        imageCache.put("screen01.jpg", lastModifiedMs = 100L)

        val id1 = repository.createConversation("s1", "chat 1")
        val id2 = repository.createConversation("s2", "chat 2")
        repository.insertEntries(
            id1,
            linearEntries(
                Message.User(listOf(ContentBlock.Image(sharedPath, "image/jpeg"))),
                Message.ToolResult(
                    callId = "call-1",
                    toolName = "screenshot",
                    outcome = ToolCallOutcome.Success(
                        content = "captured: $screenshotPath",
                        images = listOf(ContentBlock.Image(screenshotPath, "image/jpeg")),
                    ),
                ),
            ),
        )
        repository.insertEntries(
            id2,
            linearEntries(Message.User(listOf(ContentBlock.Image(sharedPath, "image/jpeg")))),
        )

        repository.deleteConversation(id1)
        repository.lastCleanupJob?.join()
        assertTrue(imageCache.contains("shared01.jpg"))
        assertFalse(imageCache.contains("screen01.jpg"))

        repository.deleteConversation(id2)
        repository.lastCleanupJob?.join()
        assertFalse(imageCache.contains("shared01.jpg"))
    }

    @Test
    fun cleanAllOrphanImagesRespectsGracePeriod() = runTest {
        val graceMs = 5 * 60 * 1000L
        imageCache.put("legacy01.jpg", lastModifiedMs = fakeNowMs - 10 * 60 * 1000L)
        imageCache.put("recent01.jpg", lastModifiedMs = fakeNowMs - 10 * 1000L)

        val deleted = repository.cleanAllOrphanImages(gracePeriodMs = graceMs)

        assertEquals(1, deleted)
        assertFalse(imageCache.contains("legacy01.jpg"))
        assertTrue(imageCache.contains("recent01.jpg"))
    }

    private fun linearEntries(vararg messages: Message): List<ConversationEntry> {
        var parent: String? = null
        return messages.mapIndexed { index, message ->
            val entry = ConversationEntry(
                id = "entry-$index",
                parentId = parent,
                timestamp = 1000L + index,
                message = message,
            )
            parent = entry.id
            entry
        }
    }

    private class InMemoryImageCacheDir : ImageCacheDir {
        private val files = mutableMapOf<String, Long>()

        fun put(name: String, lastModifiedMs: Long) {
            files[name] = lastModifiedMs
        }

        fun contains(name: String): Boolean = name in files

        override fun listFiles(): List<CachedImageFile> =
            files.map { (name, modified) -> CachedImageFile(name = name, lastModifiedMs = modified) }

        override fun delete(fileName: String): Boolean = files.remove(fileName) != null
    }
}
