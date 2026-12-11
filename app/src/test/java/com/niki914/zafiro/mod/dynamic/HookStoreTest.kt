package com.niki914.zafiro.mod.dynamic

import com.niki914.xposed.runtime.dynamic.HookEvent
import com.niki914.xposed.runtime.dynamic.HookEventType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HookStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newStore(): HookStore = HookStore(
        rootDir = tempFolder.newFolder("dynamic_hooks"),
        crashWindowMs = 60_000L,
        maxCrashAttempts = 2
    )

    private fun sampleMeta(
        bundleId: String = "bundle_1",
        targets: List<TargetRule> = listOf(TargetRule("com.example.target")),
        stage: HookStage = HookStage.DRAFT,
        enabled: Boolean = true
    ) = HookBundleMeta(
        bundleId = bundleId,
        name = bundleId,
        entryClass = "com.example.HookMain",
        targets = targets,
        stage = stage,
        enabled = enabled,
        createdAtMs = 100L,
        updatedAtMs = 100L
    )

    @Test
    fun saveReadAndDeleteBundle_persistsMultiFileSourcesAndDex() {
        val store = newStore()
        val sources = mapOf("MainHook.java" to "class MainHook {}", "Helper.java" to "class Helper {}")
        val dex = byteArrayOf(1, 2, 3, 4)

        store.saveBundle(sampleMeta(), sources, dex)

        val loaded = store.getBundle("bundle_1")
        assertNotNull(loaded)
        assertEquals(sources, loaded!!.sources)
        assertArrayEquals(dex, loaded.dexBytes)

        assertTrue(store.setStage("bundle_1", HookStage.INSTALLED, nowMs = 200L))
        assertEquals(1, store.listBundles(HookStage.INSTALLED).size)
        assertEquals(0, store.listBundles(HookStage.DRAFT).size)

        assertTrue(store.deleteBundle("bundle_1"))
        assertNull(store.getBundle("bundle_1"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun saveBundle_rejectsBlacklistedPackage() {
        val store = newStore()
        store.saveBundle(
            sampleMeta(targets = listOf(TargetRule("com.android.systemui"))),
            mapOf("A.java" to "class A {}"),
            byteArrayOf(1)
        )
    }

    @Test
    fun queryActiveBundles_respectsIncludeSubProcessesAndMultiTarget() {
        val store = newStore()
        store.saveBundle(
            sampleMeta(
                bundleId = "multi",
                targets = listOf(
                    TargetRule("com.pkg.a", includeSubProcesses = false),
                    TargetRule("com.pkg.b", includeSubProcesses = true)
                )
            ),
            mapOf("A.java" to "class A {}"),
            byteArrayOf(9, 8)
        )

        assertEquals(1, store.queryActiveBundlesForPull("com.pkg.a", "com.pkg.a", 1000L).size)
        assertEquals(0, store.queryActiveBundlesForPull("com.pkg.a", "com.pkg.a:remote", 1000L).size)
        assertEquals(1, store.queryActiveBundlesForPull("com.pkg.b", "com.pkg.b:push", 1000L).size)
    }

    @Test
    fun crashLoop_tripsAfterTwoPullsWithoutBootAndResetsOnBoot() {
        val store = newStore()
        store.saveBundle(sampleMeta(), mapOf("A.java" to "class A {}"), byteArrayOf(1, 2))

        assertEquals(1, store.queryActiveBundlesForPull("com.example.target", "com.example.target", 1000L).size)
        assertEquals(1, store.queryActiveBundlesForPull("com.example.target", "com.example.target", 2000L).size)
        assertEquals(0, store.queryActiveBundlesForPull("com.example.target", "com.example.target", 3000L).size)
        assertTrue(store.getCrashLoopStates()["bundle_1::com.example.target::com.example.target"]?.tripped == true)

        store.resetTrip("bundle_1", "com.example.target")
        assertEquals(1, store.queryActiveBundlesForPull("com.example.target", "com.example.target", 4000L).size)

        store.recordEvents(
            "com.example.target",
            listOf(
                HookEvent(
                    bundleId = "bundle_1",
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
        assertFalse(store.getCrashLoopStates().containsKey("bundle_1::com.example.target::com.example.target"))
        assertEquals(1, store.readEvents("com.example.target").size)
    }

    @Test
    fun crashLoop_isCountedPerProcess_bootClearsOnlyItsOwnProcess() {
        val store = newStore()
        store.saveBundle(
            sampleMeta(targets = listOf(TargetRule("com.example.target", includeSubProcesses = true))),
            mapOf("A.java" to "class A {}"),
            byteArrayOf(1, 2)
        )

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
                    bundleId = "bundle_1",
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
        assertFalse(states.containsKey("bundle_1::com.example.target::com.example.target:push"))
        assertTrue(states["bundle_1::com.example.target::com.example.target"]?.tripped == true)
    }
}
