package com.niki914.dexcompiler

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.niki914.logging.Logger
import com.niki914.xposed.api.dynamic.DynamicHook
import com.niki914.xposed.api.dynamic.DynamicHookApi
import com.niki914.xposed.api.dynamic.HookCallback
import dalvik.system.InMemoryDexClassLoader
import java.lang.reflect.Member
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DexCompilerDeviceTest {
    @Test
    fun compilesMultiFileLambdaAndExecutesInMemoryOnArt() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val compiler = InProcessDexCompiler(context)
        val sources = mapOf(
            "com/device/Helper.java" to """
                package com.device;
                final class Helper {
                    static String tag(String pkg) { return "hello:" + pkg; }
                }
            """.trimIndent(),
            "com/device/DeviceHook.java" to """
                package com.device;
                import com.niki914.xposed.api.dynamic.DynamicHook;
                import com.niki914.xposed.api.dynamic.DynamicHookApi;

                public class DeviceHook implements DynamicHook {
                    @Override
                    public void onLoad(DynamicHookApi api) {
                        api.log(Helper.tag(api.packageName()));
                        api.hookBefore("android.app.Activity", "onResume", new Object[0], ctx -> {
                            api.emit("resume", "{\"ok\":true}");
                        });
                    }
                }
            """.trimIndent()
        )

        val result = compiler.compile(sources)
        assertTrue("Expected success on ART, got $result", result is CompileResult.Success)
        val success = result as CompileResult.Success
        assertEquals("com.device.DeviceHook", success.entryClass)

        val fakeApi = RecordingDynamicHookApi()
        val loader = InMemoryDexClassLoader(
            ByteBuffer.wrap(success.dexBytes),
            DynamicHook::class.java.classLoader
        )
        val hook = loader.loadClass(success.entryClass).getDeclaredConstructor().newInstance() as DynamicHook
        hook.onLoad(fakeApi)

        assertEquals(listOf("hello:com.test.target"), fakeApi.logs)
        assertEquals(1, fakeApi.hookedMethods.size)
        assertEquals("android.app.Activity#onResume", fakeApi.hookedMethods.single())
    }

    @Test
    fun compilesOverIsolatedCompilerProcessAndBenchmarks900Loc() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val compiler = AndroidDexCompiler(context, idleTimeoutMs = 5_000L)
        val sources = buildNineHundredLineSources()

        try {
            val cold = compiler.compile(sources)
            assertTrue("Cold 900 LOC compile failed: $cold", cold is CompileResult.Success)
            val coldSuccess = cold as CompileResult.Success

            val warm = compiler.compile(sources)
            assertTrue("Warm 900 LOC compile failed: $warm", warm is CompileResult.Success)
            val warmSuccess = warm as CompileResult.Success

            Logger.i(
                TAG,
                "900 LOC cold=${coldSuccess.metrics.totalMs}ms (ecj=${coldSuccess.metrics.ecjMs}ms, d8=${coldSuccess.metrics.d8Ms}ms) " +
                    "warm=${warmSuccess.metrics.totalMs}ms (ecj=${warmSuccess.metrics.ecjMs}ms, d8=${warmSuccess.metrics.d8Ms}ms) " +
                    "dex=${warmSuccess.dexBytes.size}B lines=${warmSuccess.metrics.totalLines}"
            )

            val fakeApi = RecordingDynamicHookApi()
            val loader = InMemoryDexClassLoader(
                ByteBuffer.wrap(warmSuccess.dexBytes),
                DynamicHook::class.java.classLoader
            )
            val hook = loader.loadClass(warmSuccess.entryClass)
                .getDeclaredConstructor()
                .newInstance() as DynamicHook
            hook.onLoad(fakeApi)
            assertTrue(fakeApi.logs.any { it.startsWith("bench=") })
        } finally {
            compiler.release()
        }
    }

    private fun buildNineHundredLineSources(): Map<String, String> {
        val rulesBuilder = StringBuilder()
        rulesBuilder.appendLine("package com.bench;")
        rulesBuilder.appendLine("import java.util.HashMap;")
        rulesBuilder.appendLine("import java.util.Map;")
        rulesBuilder.appendLine("final class RuleTable {")
        rulesBuilder.appendLine("    static Map<String, String> build() {")
        rulesBuilder.appendLine("        Map<String, String> m = new HashMap<>();")
        for (i in 1..420) {
            rulesBuilder.appendLine("        m.put(\"k_$i\", \"v_${i * 3}\");")
        }
        rulesBuilder.appendLine("        return m;")
        rulesBuilder.appendLine("    }")
        rulesBuilder.appendLine("}")

        val analyzerBuilder = StringBuilder()
        analyzerBuilder.appendLine("package com.bench;")
        analyzerBuilder.appendLine("import java.util.Map;")
        analyzerBuilder.appendLine("final class PayloadAnalyzer {")
        for (i in 1..75) {
            analyzerBuilder.appendLine("    static int score$i(String s) {")
            analyzerBuilder.appendLine("        if (s == null) return 0;")
            analyzerBuilder.appendLine("        int h = s.length() + $i;")
            analyzerBuilder.appendLine("        return (h & 0xFF) ^ ($i * 7);")
            analyzerBuilder.appendLine("    }")
        }
        analyzerBuilder.appendLine("    static int summarize(Map<String, String> m) {")
        analyzerBuilder.appendLine("        int sum = 0;")
        for (i in 1..75) {
            analyzerBuilder.appendLine("        sum += score$i(m.get(\"k_$i\"));")
        }
        analyzerBuilder.appendLine("        return sum;")
        analyzerBuilder.appendLine("    }")
        analyzerBuilder.appendLine("}")

        val mainHook = """
            package com.bench;
            import com.niki914.xposed.api.dynamic.DynamicHook;
            import com.niki914.xposed.api.dynamic.DynamicHookApi;
            import java.util.Map;

            public class BenchMainHook implements DynamicHook {
                @Override
                public void onLoad(DynamicHookApi api) {
                    Map<String, String> table = RuleTable.build();
                    int total = PayloadAnalyzer.summarize(table);
                    api.log("bench=" + total);
                    api.hookBefore("android.app.Activity", "onResume", new Object[0], ctx -> {
                        api.emit("bench", "{\"total\":" + total + "}");
                    });
                }
            }
        """.trimIndent()

        return mapOf(
            "com/bench/RuleTable.java" to rulesBuilder.toString(),
            "com/bench/PayloadAnalyzer.java" to analyzerBuilder.toString(),
            "com/bench/BenchMainHook.java" to mainHook
        )
    }

    private class RecordingDynamicHookApi : DynamicHookApi {
        val logs = mutableListOf<String>()
        val hookedMethods = mutableListOf<String>()

        override fun hookMethod(
            className: String?,
            methodName: String?,
            paramTypes: Array<Any?>?,
            callback: HookCallback?
        ): Runnable {
            hookedMethods.add("$className#$methodName")
            return Runnable {}
        }

        override fun hookAllMethods(className: String?, methodName: String?, callback: HookCallback?): Runnable =
            Runnable {}

        override fun hookConstructor(className: String?, paramTypes: Array<Any?>?, callback: HookCallback?): Runnable =
            Runnable {}

        override fun hookAllConstructors(className: String?, callback: HookCallback?): Runnable =
            Runnable {}

        override fun hookMember(member: Member?, callback: HookCallback?): Runnable =
            Runnable {}

        override fun findClass(className: String): Class<*>? = null
        override fun callMethod(target: Any?, methodName: String, vararg args: Any?): Any? = null
        override fun callStaticMethod(className: String, methodName: String, vararg args: Any?): Any? = null
        override fun newInstance(className: String, vararg args: Any?): Any? = null
        override fun getField(target: Any?, fieldName: String): Any? = null
        override fun setField(target: Any?, fieldName: String, value: Any?) = Unit
        override fun getStaticField(className: String, fieldName: String): Any? = null
        override fun setStaticField(className: String, fieldName: String, value: Any?) = Unit
        override fun appContext(): Context? = null
        override fun packageName(): String = "com.test.target"
        override fun processName(): String = "com.test.target"
        override fun classLoader(): ClassLoader = javaClass.classLoader!!
        override fun withClassLoader(classLoader: ClassLoader?): DynamicHookApi = this
        override fun log(message: String) {
            logs.add(message)
        }
        override fun emit(tag: String, json: String) = Unit
        override fun dump(obj: Any?, maxDepth: Int): String = obj.toString()
    }

    companion object {
        private const val TAG = "niki914_zafiro_DexCompilerDeviceTest"
    }
}
