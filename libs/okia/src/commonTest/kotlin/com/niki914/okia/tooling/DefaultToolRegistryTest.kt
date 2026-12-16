package com.niki914.okia.tooling

import com.niki914.okia.fake.RecordingToolExecutor
import com.niki914.okia.fake.localTool
import org.junit.Assert.assertEquals
import org.junit.Test

// WHY: snapshot order determines the prompt prefix tools array; unstable order silently breaks prompt prefix caching on re-registration.
class DefaultToolRegistryTest {

    private val executor = RecordingToolExecutor()

    private fun names(registry: ToolRegistry): List<String> =
        registry.snapshot().map { it.descriptor.wireName }

    @Test
    fun snapshotOrderIsIndependentOfRegistrationOrder() {
        val forward = DefaultToolRegistry().apply {
            listOf("b_tool", "a_tool", "c_tool").forEach { register(localTool(it), executor) }
        }
        val reverse = DefaultToolRegistry().apply {
            listOf("c_tool", "a_tool", "b_tool").forEach { register(localTool(it), executor) }
        }

        assertEquals(listOf("a_tool", "b_tool", "c_tool"), names(forward))
        assertEquals(names(forward), names(reverse))
    }

    @Test
    fun reRegistrationKeepsSnapshotOrder() {
        // WHY: syncLocalTools and registerAll remove and re-add tools; without sorting, LinkedHashMap moves them to the tail.
        val registry = DefaultToolRegistry().apply {
            register(localTool("local_tool"), executor)
            register(localTool("mcp__srv__remote"), executor)
        }
        val before = names(registry)

        registry.remove("local_tool")
        registry.register(localTool("local_tool"), executor)

        assertEquals(before, names(registry))
    }
}
