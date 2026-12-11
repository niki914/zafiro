package com.niki914.zafiro.mod.dynamic

import android.content.Context
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.niki914.xposed.runtime.dynamic.ContentProviderHookTransport
import com.niki914.xposed.runtime.dynamic.HookEvent
import com.niki914.xposed.runtime.dynamic.HookEventType
import com.niki914.xposed.runtime.dynamic.HookTransportContract
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HookProviderTest {

    private lateinit var context: Context
    private lateinit var store: HookStore

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "dynamic_hooks").deleteRecursively()
        store = HookStore(File(context.filesDir, "dynamic_hooks"))
        Robolectric.buildContentProvider(HookProvider::class.java)
            .create("${context.packageName}.hookprovider")
    }

    @Test
    fun pullBundlesAndReportEvents_roundTripsViaContentResolver() {
        val targetPkg = "com.example.target"
        shadowOf(context.packageManager).setPackagesForUid(10555, targetPkg)
        ShadowBinder.setCallingUid(10555)

        val dex = byteArrayOf(0x64, 0x65, 0x78, 0x0A)
        store.createSuite(
            name = "toast_hook",
            targets = listOf(TargetRule(targetPkg)),
            stage = HookStage.DRAFT,
            enabled = true,
            nowMs = 1L
        )
        File(store.srcDir("toast_hook"), "ToastHook.java").writeText("class ToastHook {}")
        store.saveBuild(
            name = "toast_hook",
            buildState = HookBuildState(
                sourceHash = store.computeSourceHash("toast_hook", "test-toolchain")!!,
                toolchainFingerprint = "test-toolchain",
                entryClass = "com.example.ToastHook",
                compiledAtMs = 1L,
                dexSizeBytes = dex.size
            ),
            dexBytes = dex
        )

        val transport = ContentProviderHookTransport(
            modulePackage = context.packageName,
            batchDelayMs = 10L
        )
        val pulled = transport.pullActiveBundles(context, targetPkg, targetPkg)
        assertEquals(1, pulled.size)
        assertEquals("toast_hook", pulled[0].bundleId)
        assertEquals("com.example.ToastHook", pulled[0].entryClass)
        assertArrayEquals(dex, pulled[0].dexBytes)

        transport.emit(
            context,
            HookEvent(
                bundleId = "toast_hook",
                packageName = targetPkg,
                processName = targetPkg,
                pid = 100,
                generation = 1L,
                timestampMs = 200L,
                type = HookEventType.BOOT,
                tag = "boot",
                message = "loaded"
            )
        )
        transport.flush(context)

        // WHY: BOOT 由 executor 异步刷盘，上面的 flush 可能抢不到这批；有界等待，超时仍红
        var events = store.readEvents(targetPkg)
        val deadlineMs = System.currentTimeMillis() + 2_000L
        while (events.isEmpty() && System.currentTimeMillis() < deadlineMs) {
            Thread.sleep(20L)
            events = store.readEvents(targetPkg)
        }
        assertEquals(1, events.size)
        assertEquals(HookEventType.BOOT, events[0].type)
        assertTrue(store.getCrashLoopStates().isEmpty())
    }

    @Test
    fun call_rejectsSpoofedPackageFromForeignUid() {
        shadowOf(context.packageManager).setPackagesForUid(10999, "com.foreign.app")
        ShadowBinder.setCallingUid(10999)

        val reply = context.contentResolver.call(
            HookTransportContract.authorityUri(context.packageName),
            HookTransportContract.METHOD_PULL_BUNDLES,
            null,
            Bundle().apply {
                putString(HookTransportContract.KEY_PACKAGE, "com.victim.app")
                putString(HookTransportContract.KEY_PROCESS, "com.victim.app")
            }
        )
        assertNotNull(reply)
        assertFalse(reply!!.getBoolean(HookTransportContract.KEY_OK, true))
        assertTrue(reply.getString(HookTransportContract.KEY_ERROR)?.contains("does not own") == true)
    }
}
