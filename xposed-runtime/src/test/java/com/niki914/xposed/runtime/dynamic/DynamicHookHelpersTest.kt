// WHY: 保护：参数类型双查与缺失标记、ClassLoader 链截断/防环、对象图 dump 边界与限流窗口
package com.niki914.xposed.runtime.dynamic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicHookHelpersTest {

    @Test
    fun resolveParamTypes_supportsClassesPrimitivesAndArrays() {
        val res = DynamicHookHelpers.resolveParamTypes(
            arrayOf(
                String::class.java,
                "int",
                "boolean",
                "[B",
                "[Ljava.lang.String;",
                "java.lang.Integer[]"
            ),
            this::class.java.classLoader!!
        )
        assertTrue(res is ParamTypeResolution.Success)
        val classes = (res as ParamTypeResolution.Success).classes
        assertArrayEquals(
            arrayOf<Class<*>>(
                String::class.java,
                Int::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                ByteArray::class.java,
                Array<String>::class.java,
                Array<Integer>::class.java
            ),
            classes
        )
    }

    @Test
    fun resolveParamTypes_reportsExactIndexAndRawValueOnFailure() {
        val missing = DynamicHookHelpers.resolveParamTypes(
            arrayOf("int", "com.nonexistent.FooBar"),
            this::class.java.classLoader!!
        )
        assertTrue(missing is ParamTypeResolution.Failure)
        val fail = missing as ParamTypeResolution.Failure
        assertEquals(1, fail.index)
        assertEquals("com.nonexistent.FooBar", fail.rawValue)

        val nullElement = DynamicHookHelpers.resolveParamTypes(
            arrayOf(String::class.java, null),
            this::class.java.classLoader!!
        )
        assertTrue(nullElement is ParamTypeResolution.Failure)
        assertEquals(1, (nullElement as ParamTypeResolution.Failure).index)
        assertEquals("null", nullElement.rawValue)
    }

    @Test
    fun renderDump_handlesCyclesAndDepthLimit() {
        class Node(val name: String) {
            var next: Node? = null
        }
        val a = Node("A")
        val b = Node("B")
        a.next = b
        b.next = a

        val dump = DynamicHookHelpers.renderDump(a, maxDepth = 4)
        assertTrue(dump.contains("name=\"A\""))
        assertTrue(dump.contains("name=\"B\""))
        assertTrue(dump.contains("<cycle@"))

        val shallow = DynamicHookHelpers.renderDump(a, maxDepth = 0)
        assertTrue(shallow.contains("Node@"))
    }

    @Test
    fun rateLimiter_throttlesOncePerWindowAndResetsNextWindow() {
        val limiter = EventRateLimiter(maxEventsPerWindow = 2, windowMs = 1000L)
        assertEquals(EventRateLimiter.Decision.ALLOW, limiter.tryAcquire(1000L))
        assertEquals(EventRateLimiter.Decision.ALLOW, limiter.tryAcquire(1100L))
        assertEquals(EventRateLimiter.Decision.NOTIFY_THROTTLED, limiter.tryAcquire(1200L))
        assertEquals(EventRateLimiter.Decision.DROP, limiter.tryAcquire(1300L))
        assertEquals(EventRateLimiter.Decision.ALLOW, limiter.tryAcquire(2005L))
    }

    @Test
    fun resolveParamTypes_fallsBackToSecondaryClassLoaderAndMarksClassNotFound() {
        val isolated = object : ClassLoader(null) {
            override fun loadClass(name: String?, resolve: Boolean): Class<*> {
                throw ClassNotFoundException(name)
            }
        }
        val appLoader = this::class.java.classLoader!!

        val resolved = DynamicHookHelpers.resolveParamTypes(
            arrayOf("java.lang.String", "java.lang.Runnable[]"),
            classLoader = isolated,
            fallbackClassLoader = appLoader
        )
        assertTrue(resolved is ParamTypeResolution.Success)
        assertArrayEquals(
            arrayOf<Class<*>>(String::class.java, Array<Runnable>::class.java),
            (resolved as ParamTypeResolution.Success).classes
        )

        val missing = DynamicHookHelpers.resolveParamTypes(
            arrayOf("com.nonexistent.PluginType"),
            classLoader = isolated,
            fallbackClassLoader = appLoader
        ) as ParamTypeResolution.Failure
        assertTrue(missing.isClassNotFound)

        val nullElem = DynamicHookHelpers.resolveParamTypes(
            arrayOf<Any?>(null),
            classLoader = appLoader
        ) as ParamTypeResolution.Failure
        assertFalse(nullElem.isClassNotFound)
    }

    @Test
    fun describeClassLoaderChain_truncatesDeepHierarchyAndAnnotatesDifferentLoaders() {
        class NamedLoader(private val label: String, parent: ClassLoader?) : ClassLoader(parent) {
            override fun toString(): String = label
        }

        var leaf: ClassLoader = NamedLoader("L0", null)
        for (i in 1..8) {
            leaf = NamedLoader("L$i", leaf)
        }
        val fallback = NamedLoader("FallbackLoader", null)
        val appLoader = NamedLoader("AppLoader", null)

        val desc = DynamicHookHelpers.describeClassLoaderChain(
            primary = leaf,
            fallback = fallback,
            appLoader = appLoader
        )
        assertTrue(desc.startsWith("L8 -> L7 -> L6 -> L5 -> L4 -> L3 -> ..."))
        assertTrue(desc.contains("fallback=FallbackLoader"))
        assertTrue(desc.contains("appContext.classLoader=AppLoader"))
    }
}
