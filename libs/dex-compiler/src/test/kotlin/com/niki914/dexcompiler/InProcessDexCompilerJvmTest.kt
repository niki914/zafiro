// WHY: 保护：stubs.jar Java 8 契约编译、ecj->d8 多文件打包、入口类校验与错误行号诊断
package com.niki914.dexcompiler

import java.io.DataInputStream
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import java.util.zip.ZipFile
import kotlinx.coroutines.test.runTest
import org.eclipse.jdt.internal.compiler.batch.Main
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InProcessDexCompilerJvmTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var stubsJar: File
    private lateinit var d8Jar: File
    private lateinit var compiler: InProcessDexCompiler

    @Before
    fun setUp() {
        val stubsPath = System.getProperty("dexcompiler.stubsJar")
        val d8Path = System.getProperty("dexcompiler.d8Jar")
        assumeNotNull("dexcompiler.stubsJar system property is required", stubsPath)
        assumeNotNull("dexcompiler.d8Jar system property is required", d8Path)
        stubsJar = File(requireNotNull(stubsPath))
        d8Jar = File(requireNotNull(d8Path))
        compiler = InProcessDexCompiler(
            runtime = JvmToolchainRuntime(stubsJar, d8Jar),
            workRoot = tempFolder.newFolder("work")
        )
    }

    @Test
    fun stubsJarContainsJava8DynamicHookClassfile() {
        ZipFile(stubsJar).use { zip ->
            val entry = zip.getEntry("com/niki914/xposed/api/dynamic/DynamicHook.class")
            assertTrue("DynamicHook.class missing in stubs.jar", entry != null)
            DataInputStream(zip.getInputStream(entry)).use { input ->
                assertEquals(0xCAFEBABE.toInt(), input.readInt())
                input.readUnsignedShort()
                val majorVersion = input.readUnsignedShort()
                assertEquals(52, majorVersion)
            }
            assertTrue(
                "LambdaMetafactory.class missing in stubs.jar",
                zip.getEntry("java/lang/invoke/LambdaMetafactory.class") != null
            )
        }
    }

    @Test
    fun compilesMultiFileJava8WithLambdasAndInnerClasses() = runTest {
        val sources = mapOf(
            "com/demo/Helper.java" to """
                package com.demo;

                import org.json.JSONObject;

                final class Helper {
                    static final class Payload {
                        final String label;
                        Payload(String label) { this.label = label; }
                    }

                    static String format(String pkg, Payload p) {
                        try {
                            return new JSONObject().put("pkg", pkg).put("label", p.label).toString();
                        } catch (Exception e) {
                            return "{}";
                        }
                    }
                }
            """.trimIndent(),
            "com/demo/MainHook.java" to """
                package com.demo;

                import com.niki914.xposed.api.dynamic.DynamicHook;
                import com.niki914.xposed.api.dynamic.DynamicHookApi;

                public class MainHook implements DynamicHook {
                    @Override
                    public void onLoad(DynamicHookApi api) {
                        Helper.Payload p = new Helper.Payload("boot");
                        api.emit("demo", Helper.format(api.packageName(), p));
                        api.hookBefore("android.app.Activity", "onResume", new Object[0], ctx -> {
                            api.log("resumed: " + ctx.thisObject());
                        });
                    }
                }
            """.trimIndent()
        )

        val result = compiler.compile(sources)
        assertTrue("Expected success, got $result", result is CompileResult.Success)
        val success = result as CompileResult.Success
        assertEquals("com.demo.MainHook", success.entryClass)
        assertValidDexMagic(success.dexBytes)
    }

    @Test
    fun resolvesTransitiveSubclassEntryClass() = runTest {
        val sources = mapOf(
            "BaseHook.java" to """
                import com.niki914.xposed.api.dynamic.DynamicHook;

                abstract class BaseHook implements DynamicHook {}
            """.trimIndent(),
            "ConcreteHook.java" to """
                import com.niki914.xposed.api.dynamic.DynamicHookApi;

                public class ConcreteHook extends BaseHook {
                    @Override
                    public void onLoad(DynamicHookApi api) {
                        api.log("ok");
                    }
                }
            """.trimIndent()
        )

        val result = compiler.compile(sources)
        assertTrue("Expected success, got $result", result is CompileResult.Success)
        assertEquals("ConcreteHook", (result as CompileResult.Success).entryClass)
    }

    @Test
    fun failsWhenZeroOrMultipleEntryClassesExist() = runTest {
        val noEntry = compiler.compile(
            "Plain.java",
            "public class Plain { public int x() { return 1; } }"
        )
        assertTrue(noEntry is CompileResult.Failure)

        val twoEntries = compiler.compile(
            mapOf(
                "A.java" to """
                    import com.niki914.xposed.api.dynamic.DynamicHook;
                    import com.niki914.xposed.api.dynamic.DynamicHookApi;
                    public class A implements DynamicHook { public void onLoad(DynamicHookApi api) {} }
                """.trimIndent(),
                "B.java" to """
                    import com.niki914.xposed.api.dynamic.DynamicHook;
                    import com.niki914.xposed.api.dynamic.DynamicHookApi;
                    public class B implements DynamicHook { public void onLoad(DynamicHookApi api) {} }
                """.trimIndent()
            )
        )
        assertTrue(twoEntries is CompileResult.Failure)
        val msg = (twoEntries as CompileResult.Failure).diagnostics.first().message
        assertTrue(msg.contains("A") && msg.contains("B"))
    }

    @Test
    fun reportsExactFileAndLineOnSyntaxOrTypeError() = runTest {
        val result = compiler.compile(
            mapOf(
                "MainHook.java" to """
                    import com.niki914.xposed.api.dynamic.DynamicHook;
                    import com.niki914.xposed.api.dynamic.DynamicHookApi;
                    public class MainHook implements DynamicHook {
                        @Override
                        public void onLoad(DynamicHookApi api) {
                            int broken = "not_an_int";
                        }
                    }
                """.trimIndent()
            )
        )
        assertTrue(result is CompileResult.Failure)
        val diag = (result as CompileResult.Failure).diagnostics.first()
        assertEquals("MainHook.java", diag.file)
        assertEquals(6, diag.line)
    }

    @Test
    fun rejectsDirectRobvXposedImports() = runTest {
        val result = compiler.compile(
            "BadHook.java",
            """
                import de.robv.android.xposed.XposedBridge;
                import com.niki914.xposed.api.dynamic.DynamicHook;
                import com.niki914.xposed.api.dynamic.DynamicHookApi;
                public class BadHook implements DynamicHook {
                    @Override
                    public void onLoad(DynamicHookApi api) {
                        XposedBridge.log("forbidden");
                    }
                }
            """.trimIndent()
        )
        assertTrue(result is CompileResult.Failure)
    }

    @Test
    fun compilesNineHundredLineMultiFileBundle() = runTest {
        val sources = buildNineHundredLineSources()
        val result = compiler.compile(sources)
        assertTrue("Expected 900 LOC compile success, got $result", result is CompileResult.Success)
        val success = result as CompileResult.Success
        assertEquals("com.bench.BenchMainHook", success.entryClass)
        assertTrue(success.metrics.totalLines >= 900)
        assertValidDexMagic(success.dexBytes)
    }

    @Test
    fun compilesJava8PatchUsingNewClassLoaderAndMemberApis() = runTest {
        val sources = mapOf(
            "com/demo/AdvancedHook.java" to """
                package com.demo;

                import com.niki914.xposed.api.dynamic.DynamicHook;
                import com.niki914.xposed.api.dynamic.DynamicHookApi;
                import com.niki914.xposed.api.dynamic.HookCallback;
                import com.niki914.xposed.api.dynamic.HookContext;
                import java.lang.reflect.Member;
                import java.lang.reflect.Method;

                public class AdvancedHook implements DynamicHook {
                    @Override
                    public void onLoad(DynamicHookApi api) {
                        DynamicHookApi scoped = api.withClassLoader(api.classLoader());
                        scoped.hookAllConstructors("java.lang.StringBuilder", new HookCallback() {
                            @Override
                            public void after(HookContext ctx) {
                                Member m = ctx.method();
                                scoped.log("ctor=" + (m != null ? m.getName() : "null"));
                            }
                        });
                        try {
                            Method toString = Object.class.getDeclaredMethod("toString");
                            scoped.hookMember(toString, new HookCallback() {
                                @Override
                                public void before(HookContext ctx) {
                                    api.log("member=" + ctx.method().getName());
                                }
                            });
                        } catch (NoSuchMethodException ignored) {
                        }
                    }
                }
            """.trimIndent()
        )

        val result = compiler.compile(sources)
        assertTrue("Expected success, got $result", result is CompileResult.Success)
        assertEquals("com.demo.AdvancedHook", (result as CompileResult.Success).entryClass)
        assertValidDexMagic(result.dexBytes)
    }

    private fun assertValidDexMagic(bytes: ByteArray) {
        assertTrue("DEX too small: ${bytes.size}", bytes.size > 32)
        val header = String(bytes, 0, 4, Charsets.US_ASCII)
        assertEquals("dex\n", header)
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

    private class JvmToolchainRuntime(
        private val stubs: File,
        private val d8Jar: File
    ) : ToolchainRuntime {
        private var d8Loader: URLClassLoader? = null

        override val isWarmedUp: Boolean
            get() = d8Loader != null

        override fun warmUp() {
            if (d8Loader == null) {
                d8Loader = URLClassLoader(arrayOf(d8Jar.toURI().toURL()), javaClass.classLoader)
            }
        }

        override fun stubsJar(): File = stubs

        override fun runEcj(args: Array<String>): EcjInvocationResult {
            val out = StringWriter()
            val err = StringWriter()
            val ok = Main.compile(args, PrintWriter(out), PrintWriter(err), null)
            val combined = buildString {
                if (err.buffer.isNotEmpty()) append(err.toString())
                if (out.buffer.isNotEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append(out.toString())
                }
            }
            return EcjInvocationResult(ok, combined)
        }

        override fun runD8(args: Array<String>): D8InvocationResult {
            warmUp()
            val loader = requireNotNull(d8Loader)
            return try {
                val d8Class = loader.loadClass("com.android.tools.r8.D8")
                val d8CommandClass = loader.loadClass("com.android.tools.r8.D8Command")
                val originClass = loader.loadClass("com.android.tools.r8.origin.Origin")
                val origin = originClass.getMethod("unknown").invoke(null)
                val builder = d8CommandClass.getMethod("parse", Array<String>::class.java, originClass)
                    .invoke(null, args, origin)
                val command = builder.javaClass.getMethod("build").invoke(builder)
                d8Class.getMethod("run", d8CommandClass).invoke(null, command)
                D8InvocationResult(true)
            } catch (e: InvocationTargetException) {
                val cause = e.cause ?: e
                D8InvocationResult(false, cause.message ?: cause.toString())
            } catch (e: ReflectiveOperationException) {
                D8InvocationResult(false, e.message ?: e.toString())
            }
        }

        override fun release() {
            d8Loader?.close()
            d8Loader = null
        }
    }
}
