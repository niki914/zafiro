// WHY: 保护：套件目录落盘与编译缓存契约——源码变化或工具链指纹变化必须让缓存失效，未构建（含空套件）必须报 dirty，否则 agent 会误判就绪或用到旧 dex。
package com.niki914.zafiro.mod.dynamic

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.niki914.dexcompiler.CompileMetrics
import com.niki914.dexcompiler.CompileResult
import com.niki914.dexcompiler.DexCompiler
import com.niki914.xposed.runtime.dynamic.HookEvent
import com.niki914.xposed.runtime.dynamic.HookEventType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HookStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testToolchainFingerprint = "test-toolchain"

    private fun newStore(): HookStore = HookStore(
        rootDir = tempFolder.newFolder("dynamic_hooks"),
        crashWindowMs = 60_000L,
        maxCrashAttempts = 2
    )

    // WHY: tests write source files directly, mirroring how the agent writes under src/.
    private fun writeSourcesForTest(store: HookStore, name: String, sources: Map<String, String>) {
        for ((relPath, content) in sources) {
            val target = File(store.srcDir(name), relPath)
            target.parentFile?.mkdirs()
            target.writeText(content)
        }
    }

    private fun saveDummyBuild(
        store: HookStore,
        name: String,
        entryClass: String = "com.example.HookMain",
        dex: ByteArray = byteArrayOf(1, 2, 3, 4),
        toolchain: String = testToolchainFingerprint
    ) {
        val hash = store.computeSourceHash(name, toolchain) ?: "empty"
        store.saveBuild(
            name = name,
            buildState = HookBuildState(
                sourceHash = hash,
                toolchainFingerprint = toolchain,
                entryClass = entryClass,
                compiledAtMs = 100L,
                dexSizeBytes = dex.size
            ),
            dexBytes = dex
        )
    }

    @Test
    fun createWriteBuildMoveAndDeleteSuite_usesDirectoryLayout() {
        val store = newStore()
        val sources = mapOf(
            "com/example/MainHook.java" to "package com.example;\nclass MainHook {}",
            "com/example/Helper.java" to "package com.example;\nclass Helper {}"
        )

        store.createSuite(
            name = "bili-ad-skip",
            targets = listOf(TargetRule("com.example.target")),
            description = "skip ads",
            nowMs = 100L
        )
        writeSourcesForTest(store, "bili-ad-skip", sources)

        assertTrue(File(store.suiteDir("bili-ad-skip"), "hook.json").isFile)
        assertTrue(File(store.srcDir("bili-ad-skip"), "com/example/MainHook.java").isFile)
        assertEquals(sources, store.readSources("bili-ad-skip"))

        val beforeBuild = store.listSuites(testToolchainFingerprint).single()
        assertFalse(beforeBuild.hasBuild)
        assertTrue(beforeBuild.dirty)
        assertEquals(2, beforeBuild.sourceFileCount)

        val dex = byteArrayOf(1, 2, 3, 4)
        saveDummyBuild(store, "bili-ad-skip", dex = dex)
        assertArrayEquals(dex, store.readDexBytes("bili-ad-skip"))

        val afterBuild = store.listSuites(testToolchainFingerprint).single()
        assertTrue(afterBuild.hasBuild)
        assertFalse(afterBuild.dirty)

        File(store.srcDir("bili-ad-skip"), "com/example/Helper.java")
            .writeText("package com.example;\nclass Helper { int x = 1; }")
        val afterEdit = store.listSuites(testToolchainFingerprint).single()
        assertTrue(afterEdit.dirty)

        assertTrue(store.moveSuite("bili-ad-skip", "bili-ad-skip-v2", nowMs = 200L))
        assertNull(store.getManifest("bili-ad-skip"))
        assertEquals("bili-ad-skip-v2", store.getManifest("bili-ad-skip-v2")?.name)

        assertTrue(store.deleteSuite("bili-ad-skip-v2"))
        assertNull(store.getManifest("bili-ad-skip-v2"))
    }

    @Test
    fun buildSuite_hitsSha256CacheWhenSourcesUnchangedAndRecompilesOnChange() = runBlocking {
        val store = newStore()
        var compileCalls = 0
        val fakeCompiler = object : DexCompiler {
            override var toolchainFingerprint: String = testToolchainFingerprint
            override fun warmUp() {}
            override suspend fun compile(sources: Map<String, String>): CompileResult {
                compileCalls++
                return CompileResult.Success(
                    dexBytes = byteArrayOf(0x64, 0x65, 0x78, compileCalls.toByte()),
                    entryClass = "com.example.MainHook",
                    metrics = CompileMetrics(10L, 5L, 5L, sources.size, 2, 4, false)
                )
            }
            override fun release() {}
        }
        val context: Context = ApplicationProvider.getApplicationContext()
        val manager = HookManager(context = context, compiler = fakeCompiler, store = store)

        manager.createSuite("cache-demo", listOf(TargetRule("com.example.target")))
        writeSourcesForTest(store, "cache-demo", mapOf("com/example/MainHook.java" to "class MainHook {}"))

        val first = manager.buildSuite("cache-demo")
        assertTrue(first is BuildSuiteResult.Success)
        assertFalse((first as BuildSuiteResult.Success).cached)
        assertEquals(1, compileCalls)

        val second = manager.buildSuite("cache-demo")
        assertTrue(second is BuildSuiteResult.Success)
        assertTrue((second as BuildSuiteResult.Success).cached)
        assertEquals(1, compileCalls)

        File(store.srcDir("cache-demo"), "com/example/MainHook.java")
            .writeText("class MainHook { int v = 2; }")
        val third = manager.buildSuite("cache-demo")
        assertTrue(third is BuildSuiteResult.Success)
        assertFalse((third as BuildSuiteResult.Success).cached)
        assertEquals(2, compileCalls)

        fakeCompiler.toolchainFingerprint = "test-toolchain-v2"
        val fourth = manager.buildSuite("cache-demo")
        assertTrue(fourth is BuildSuiteResult.Success)
        assertFalse((fourth as BuildSuiteResult.Success).cached)
        assertEquals(3, compileCalls)
    }

    @Test
    fun listSuites_reportsDirtyForNeverBuiltEmptySuite() {
        val store = newStore()
        store.createSuite(name = "empty-suite", targets = listOf(TargetRule("com.example.target")))

        val info = store.listSuites(testToolchainFingerprint).single()
        assertFalse(info.hasBuild)
        assertTrue(info.dirty)
    }

    @Test
    fun queryActiveBundles_respectsIncludeSubProcessesAndMultiTarget() {
        val store = newStore()
        store.createSuite(
            name = "multi",
            targets = listOf(
                TargetRule("com.pkg.a", includeSubProcesses = false),
                TargetRule("com.pkg.b", includeSubProcesses = true)
            )
        )
        writeSourcesForTest(store, "multi", mapOf("A.java" to "class A {}"))
        saveDummyBuild(store, "multi", dex = byteArrayOf(9, 8))

        assertEquals(1, store.queryActiveBundlesForPull("com.pkg.a", "com.pkg.a", 1000L).size)
        assertEquals(0, store.queryActiveBundlesForPull("com.pkg.a", "com.pkg.a:remote", 1000L).size)
        assertEquals(1, store.queryActiveBundlesForPull("com.pkg.b", "com.pkg.b:push", 1000L).size)
    }

    @Test
    fun crashLoop_tripsAfterTwoPullsWithoutBootAndMigratesOnMove() {
        val store = newStore()
        store.createSuite("suite_1", listOf(TargetRule("com.example.target")))
        writeSourcesForTest(store, "suite_1", mapOf("A.java" to "class A {}"))
        saveDummyBuild(store, "suite_1", dex = byteArrayOf(1, 2))

        assertEquals(1, store.queryActiveBundlesForPull("com.example.target", "com.example.target", 1000L).size)
        assertEquals(1, store.queryActiveBundlesForPull("com.example.target", "com.example.target", 2000L).size)
        assertEquals(0, store.queryActiveBundlesForPull("com.example.target", "com.example.target", 3000L).size)
        assertTrue(store.getCrashLoopStates()["suite_1::com.example.target::com.example.target"]?.tripped == true)

        assertTrue(store.moveSuite("suite_1", "suite_renamed"))
        assertNull(store.getCrashLoopStates()["suite_1::com.example.target::com.example.target"])
        assertTrue(store.getCrashLoopStates()["suite_renamed::com.example.target::com.example.target"]?.tripped == true)

        store.resetTrip("suite_renamed", "com.example.target")
        assertEquals(1, store.queryActiveBundlesForPull("com.example.target", "com.example.target", 4000L).size)

        store.recordEvents(
            "com.example.target",
            listOf(
                HookEvent(
                    bundleId = "suite_renamed",
                    packageName = "com.example.target",
                    processName = "com.example.target",
                    pid = 123,
                    generation = 1L,
                    timestampMs = 4500L,
                    type = HookEventType.BOOT,
                    tag = "boot",
                    message = "loaded"
                )
            )
        )
        assertFalse(store.getCrashLoopStates().containsKey("suite_renamed::com.example.target::com.example.target"))
        assertEquals(1, store.readEvents("com.example.target").size)
    }

    @Test
    fun crashLoop_isCountedPerProcess_bootClearsOnlyItsOwnProcess() {
        val store = newStore()
        store.createSuite(
            name = "suite_1",
            targets = listOf(TargetRule("com.example.target", includeSubProcesses = true))
        )
        writeSourcesForTest(store, "suite_1", mapOf("A.java" to "class A {}"))
        saveDummyBuild(store, "suite_1", dex = byteArrayOf(1, 2))

        store.queryActiveBundlesForPull("com.example.target", "com.example.target", 1000L)
        store.queryActiveBundlesForPull("com.example.target", "com.example.target", 2000L)
        assertEquals(
            emptyList<Any>(),
            store.queryActiveBundlesForPull("com.example.target", "com.example.target", 3000L)
        )

        assertEquals(
            1,
            store.queryActiveBundlesForPull("com.example.target", "com.example.target:push", 3000L).size
        )
        store.recordEvents(
            "com.example.target",
            listOf(
                HookEvent(
                    bundleId = "suite_1",
                    packageName = "com.example.target",
                    processName = "com.example.target:push",
                    pid = 456,
                    generation = 1L,
                    timestampMs = 3100L,
                    type = HookEventType.BOOT,
                    tag = "boot",
                    message = "loaded"
                )
            )
        )
        val states = store.getCrashLoopStates()
        assertFalse(states.containsKey("suite_1::com.example.target::com.example.target:push"))
        assertTrue(states["suite_1::com.example.target::com.example.target"]?.tripped == true)
    }

    // WHY: 保护：拉取总量护栏的截断语义——超限套件在计数前截断才不会被误计入崩溃循环，多次拉取后不应见到已熔断或被计数的第三套件。删掉本测试，护栏改回计数后截断的回归会让用户套件无故自熔断且无从察觉。
    @Test
    fun pullCapExcludesOverflowingSuitesWithoutCountingThem() {
        val store = HookStore(
            rootDir = tempFolder.newFolder("capped"),
            maxPullTotalBytes = 10
        )
        for (name in listOf("cap-a", "cap-b", "cap-c")) {
            store.createSuite(name, listOf(TargetRule("com.example.target")))
            writeSourcesForTest(store, name, mapOf("A.java" to "class A {}"))
            saveDummyBuild(store, name, dex = byteArrayOf(1, 2, 3, 4))
        }

        val firstPull = store.queryActiveBundlesForPull("com.example.target", "com.example.target", 1000L)
        val secondPull = store.queryActiveBundlesForPull("com.example.target", "com.example.target", 2000L)

        assertEquals(2, firstPull.size)
        assertEquals(2, secondPull.size)
        val excluded = listOf("cap-a", "cap-b", "cap-c") -
            firstPull.map { it.bundleId }.toSet()
        assertEquals(1, excluded.size)
        assertTrue(store.getCrashLoopStates().keys.none { it.startsWith("${excluded.single()}::") })
    }
}
