// WHY: 保护：级别/scope/release 三道门控任一写反，日志会泄漏进 release 或整体丢失
// githooks:ignore-file log-tag scope 门控用例需任意 TAG 字面量
package com.niki914.logging

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class CaptureBackend : Backend {
    val events = mutableListOf<Triple<Level, String, String>>()

    override fun emit(level: Level, tag: String, msg: String, throwable: Throwable?) {
        events.add(Triple(level, tag, msg))
    }
}

class LoggerTest {

    private val capture = CaptureBackend()

    @BeforeTest
    fun setUp() {
        capture.events.clear()
        Logger.install(capture)
        Logger.level = Level.VERBOSE
        Logger.clearScopes()
        Logger.setDebugProvider { true }
    }

    @AfterTest
    fun tearDown() {
        Logger.clearScopes()
        Logger.level = Level.DEBUG
        Logger.setDebugProvider { true }
        Logger.install(defaultBackend)
    }

    @Test
    fun levelGateKeepsOnlyAtOrAboveThreshold() {
        Logger.level = Level.WARN
        Logger.d("T", "debug")
        Logger.i("T", "info")
        Logger.w("T", "warn")
        Logger.e("T", "error")
        assertEquals(
            listOf(Level.WARN, Level.ERROR),
            capture.events.map { it.first },
        )
    }

    @Test
    fun scopeAllowsExactAndWildcardPrefixOnly() {
        Logger.enableScope("LLMController")
        Logger.enableScope("nexus.*")
        Logger.d("LLMController", "exact")
        Logger.d("nexus.http", "prefix")
        Logger.d("Other", "other")
        Logger.d("nexusx", "nearMiss")
        assertEquals(
            listOf("exact", "prefix"),
            capture.events.map { it.third },
        )
    }

    @Test
    fun clearScopesRestoresAllowAll() {
        Logger.enableScope("OnlyThis")
        Logger.clearScopes()
        Logger.i("Other", "any")
        assertEquals(listOf("any"), capture.events.map { it.third })
    }

    @Test
    fun releaseGateDropsDebugLogsUnlessLogInRelease() {
        Logger.setDebugProvider { false }
        Logger.d("T", "debug")
        Logger.d("T", "release", logInRelease = true)
        Logger.v("T", "verbose")
        Logger.e("T", "error")
        assertEquals(
            listOf("release", "error"),
            capture.events.map { it.third },
        )
    }

    @Test
    fun teeBackendForwardsToEveryBackend() {
        val first = CaptureBackend()
        val second = CaptureBackend()
        TeeBackend(first, second).emit(Level.INFO, "T", "msg", null)
        val expected = listOf(Triple(Level.INFO, "T", "msg"))
        assertEquals(expected, first.events)
        assertTrue(second.events == expected)
    }
}
