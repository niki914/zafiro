package com.niki914.xposed.runtime.dynamic

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
}
