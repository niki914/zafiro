package com.niki914.okia.tooling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolWireNameTest {

    @Test
    fun forLocalKeepsDashAndUnderscoreAndReplacesOthers() {
        assertEquals("admin_tools_list", ToolWireName.forLocal("admin.tools.list"))
        assertEquals("list-files", ToolWireName.forLocal("list-files"))
        assertEquals("get_user_info", ToolWireName.forLocal("get user info"))
        assertTrue(ToolWireName.forLocal("!!").startsWith("tool_"))
    }

    @Test
    fun forLocalTruncatesTo64() {
        val long = "t".repeat(200)
        val name = ToolWireName.forLocal(long)
        assertEquals(64, name.length)
        assertEquals("t".repeat(64), name)
    }

    @Test
    fun forMcpSanitizesServerAndToolSegments() {
        assertEquals(
            "mcp__my_server__admin_tools_list",
            ToolWireName.forMcp("my server", "admin.tools.list")
        )
        assertEquals("mcp__srv-a__get-sum", ToolWireName.forMcp("srv-a", "get-sum"))
    }

    @Test
    fun forMcpUsesHashForPureNonAsciiServerNamesAndAvoidsUnderscoreExplosion() {
        val name = ToolWireName.forMcp("高德地图", "maps_weather")
        assertTrue("应以 mcp__s_ 开头：$name", name.startsWith("mcp__s_"))
        assertTrue("应以 __maps_weather 结尾：$name", name.endsWith("__maps_weather"))
        assertTrue("不应包含多余连续下划线：$name", !name.contains("____"))
        assertEquals(name, ToolWireName.forMcp("高德地图", "maps_weather"))
    }

    @Test
    fun forMcpCollapsesConsecutiveUnderscoresInMixedNames() {
        assertEquals(
            "mcp__amap__maps_weather",
            ToolWireName.forMcp("高德_amap", "maps_weather")
        )
    }

    @Test
    fun forMcpTotalLengthAtMost64ForLongInputs() {
        val server = "s".repeat(80)
        val tool = "t".repeat(80)
        val name = ToolWireName.forMcp(server, tool)
        assertTrue("应 ≤ 64：$name", name.length <= 64)
        assertTrue(name.startsWith("mcp__"))
        assertTrue(name.contains("__"))
    }

    @Test
    fun disambiguateAppendsHashSuffixOnCollisionAndStaysDeterministic() {
        val used = mutableSetOf<String>()
        val first = ToolWireName.disambiguate("mcp__docs__a_b", "docs\u0000a.b", used)
        used += first
        val second = ToolWireName.disambiguate("mcp__docs__a_b", "docs\u0000a_b", used)
        assertTrue(second != first)
        assertTrue("应带哈希后缀：$second", second.startsWith("mcp__docs__a_b_"))
        assertTrue("线缆名 ≤ 64：$second", second.length <= 64)
        val again = ToolWireName.disambiguate("mcp__docs__a_b", "docs\u0000a_b", used)
        assertEquals(second, again)
    }

    @Test
    fun disambiguateIteratesAttemptsUntilUnique() {
        val used = mutableSetOf<String>()
        val names = mutableListOf<String>()
        repeat(5) { i ->
            val n = ToolWireName.disambiguate("mcp__s__x", "s\u0000tool$i", used)
            assertTrue("应唯一：$n 未重复", names.none { it == n })
            names += n
            used += n
            assertTrue(n.length <= 64)
        }
        assertEquals(5, names.toSet().size)
    }

    @Test
    fun disambiguateStaysWithinLengthBudgetAfterCollision() {
        val base = ToolWireName.forMcp("s".repeat(32), "t".repeat(30))
        assertTrue(base.length <= 64)
        val used = mutableSetOf(base)
        val collided = ToolWireName.disambiguate(base, "s\u0000different", used)
        assertTrue("碰撞后仍 ≤ 64：$collided", collided.length <= 64)
        assertTrue(collided != base)
    }
}
