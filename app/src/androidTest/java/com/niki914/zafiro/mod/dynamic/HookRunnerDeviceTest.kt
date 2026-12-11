// WHY: 真实编译落盘链路只有真机能暴露，假 dex 的单测拦不住签名或路径改坏
package com.niki914.zafiro.mod.dynamic

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.niki914.logging.Logger
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HookRunnerDeviceTest {

    @Test
    fun mockRun_compilesMultiFileHookAndPersistsBundle() = runBlocking {
        // WHY: targetContext 的 filesDir 才是 Provider 能读到的目录，用 ApplicationProvider bundle 会随测试 APK 消失
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val runner = HookRunner(context)
        try {
            val result = runner.run(TARGET_PKG, sources())
            assertTrue("expected Success, got $result", result is BuildSuiteResult.Success)

            val store = HookStore(File(context.filesDir, "dynamic_hooks"))
            val buildState = store.getBuildState("mock_hook")
            val dexBytes = store.readDexBytes("mock_hook")
            assertNotNull(buildState)
            assertEquals(2, store.readSources("mock_hook").size)
            assertTrue(dexBytes != null && dexBytes.isNotEmpty())

            Logger.i(
                TAG,
                "mock suite persisted name=mock_hook " +
                    "entry=${buildState!!.entryClass} bytes=${dexBytes!!.size} target=$TARGET_PKG"
            )
        } finally {
            runner.release()
        }
    }

    private fun sources(): Map<String, String> = mapOf(
        "com/mock/MockHelper.java" to """
            package com.mock;
            final class MockHelper {
                static String tag(String pkg) { return "mock-ok:" + pkg; }
            }
        """.trimIndent(),
        "com/mock/MockHook.java" to """
            package com.mock;
            import android.os.Handler;
            import android.os.Looper;
            import android.widget.Toast;
            import com.niki914.xposed.api.dynamic.DynamicHook;
            import com.niki914.xposed.api.dynamic.DynamicHookApi;

            public class MockHook implements DynamicHook {
                @Override
                public void onLoad(DynamicHookApi api) {
                    api.log(MockHelper.tag(api.packageName()));
                    api.hookAfter("android.app.Activity", "onResume", new Object[0], ctx -> {
                        api.log(MockHelper.tag(api.packageName()));
                        api.emit("mock_resume", "{\"ok\":true}");
                        try {
                            new Handler(Looper.getMainLooper()).post(() ->
                                Toast.makeText(api.appContext(), MockHelper.tag(api.packageName()), Toast.LENGTH_SHORT).show());
                        } catch (Throwable ignored) {
                        }
                    });
                    api.log("MockHook registered");
                }
            }
        """.trimIndent()
    )

    private companion object {
        const val TAG = "niki914_zafiro_HookRunnerDeviceTest"
        const val TARGET_PKG = "tv.danmaku.bili"
    }
}
