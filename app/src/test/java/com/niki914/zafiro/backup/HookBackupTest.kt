// WHY: 导出必须剔除 build/events 且合并不得覆盖同名套件，否则恢复包会带过期 DEX 并毁掉本机正在调试的源码
package com.niki914.zafiro.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HookBackupTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val harness get() = BackupApplyHarness(folder)

    @Test
    fun overwriteRestoreExcludesBuildAndEventFiles() {
        val store = harness.memoryStore()
        val suite = HookSuiteSnapshot(
            name = "demo",
            files = mapOf(
                "hook.json" to """{"name":"demo"}""".toByteArray(),
                "src/Main.java" to "class Main {}".toByteArray(),
                "build/classes.dex" to byteArrayOf(1, 2, 3),
                "events/com.example.app.jsonl" to "{}\n".toByteArray(),
            ),
        )
        val file = harness.archive(
            harness.request(BackupGroup.Hooks),
            BackupSnapshot(hooks = listOf(suite)),
        )
        val entryNames = (readZip(file) as ZipRead.Ok).entries.keys
        assertTrue(entryNames.none { "classes.dex" in it || "/events/" in it })

        harness.apply(file, setOf(BackupGroup.Hooks), BackupStrategy.Overwrite, store).succeeded()

        assertEquals(setOf("hook.json", "src/Main.java"), store.hooks.single().files.keys)
        assertEquals("class Main {}", store.hooks.single().files.getValue("src/Main.java").decodeToString())
    }

    @Test
    fun mergeKeepsLocalSuiteWithSameName() {
        val store = harness.memoryStore()
        store.hooks = listOf(suite("shared", "local"))
        val file = harness.archive(
            harness.request(BackupGroup.Hooks),
            BackupSnapshot(hooks = listOf(suite("shared", "imported"), suite("incoming", "new"))),
        )

        harness.apply(file, setOf(BackupGroup.Hooks), BackupStrategy.Merge, store).succeeded()

        assertEquals(setOf("shared", "incoming"), store.hooks.map { it.name }.toSet())
        assertEquals("local", store.hooks.single { it.name == "shared" }.files.getValue("src/Main.java").decodeToString())
    }

    @Test
    fun emptyArchiveOverwriteClearsLocalSuitesMergeKeepsThem() {
        val store = harness.memoryStore()
        store.hooks = listOf(suite("local", "local"))
        val file = harness.archive(
            harness.request(BackupGroup.Hooks),
            BackupSnapshot(hooks = emptyList()),
        )

        harness.apply(file, setOf(BackupGroup.Hooks), BackupStrategy.Overwrite, store).succeeded()
        assertTrue(store.hooks.isEmpty())

        store.hooks = listOf(suite("local", "local"))
        harness.apply(file, setOf(BackupGroup.Hooks), BackupStrategy.Merge, store).succeeded()
        assertEquals(setOf("local"), store.hooks.map { it.name }.toSet())
    }

    private fun suite(name: String, source: String): HookSuiteSnapshot {
        return HookSuiteSnapshot(
            name = name,
            files = mapOf(
                "hook.json" to """{"name":"$name"}""".toByteArray(),
                "src/Main.java" to source.toByteArray(),
            ),
        )
    }
}
