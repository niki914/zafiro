package com.niki914.okia.transport

import kotlinx.coroutines.CancellationException
import com.niki914.okia.util.runCatchingCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SseEventParserTest {

    private val parser = SseEventParser()

    private fun line(text: String) = SseLine(text)
    private fun comment() = SseLine(null)
    private fun blank() = SseLine("")

    private fun lines(vararg text: SseLine): Flow<SseLine> = text.toList().asFlow()

    private suspend fun parse(vararg text: SseLine): List<SseEvent> =
        parser.parse(text.toList().asFlow()).toList()

    @Test
    fun singleEventSingleLine() = runTest {
        assertEquals(listOf(SseEvent("hello")), parse(line("data: hello"), blank()))
    }

    @Test
    fun multiLineDataJoinedWithNewline() = runTest {
        assertEquals(
            listOf(SseEvent("a\nb")),
            parse(line("data: a"), line("data: b"), blank())
        )
    }

    @Test
    fun twoEventsSeparatedByBlankLine() = runTest {
        assertEquals(
            listOf(SseEvent("a"), SseEvent("b")),
            parse(line("data: a"), blank(), line("data: b"), blank())
        )
    }

    @Test
    fun emptyDataEventDropped() = runTest {
        assertEquals(emptyList<SseEvent>(), parse(line("data:"), blank()))
    }

    @Test
    fun whitespaceDataKept() = runTest {
        // WHY: W3C SSE strips one leading space after ":" and retains non-empty whitespace values.
        assertEquals(listOf(SseEvent(" x")), parse(line("data:  x"), blank()))
        assertEquals(listOf(SseEvent(" ")), parse(line("data:  "), blank()))
    }

    @Test
    fun consecutiveBlankLinesDoNotProduceExtraEvents() = runTest {
        assertEquals(
            listOf(SseEvent("a")),
            parse(line("data: a"), blank(), blank(), blank())
        )
    }

    @Test
    fun commentLinesSkipped() = runTest {
        assertEquals(
            listOf(SseEvent("a")),
            parse(comment(), line(": keep-alive"), line("data: a"), blank())
        )
    }

    @Test
    fun commentBetweenDataAndBlankDoesNotSplitEvent() = runTest {
        assertEquals(
            listOf(SseEvent("a")),
            parse(line("data: a"), comment(), blank())
        )
    }

    @Test
    fun eofFlushPendingEvent() = runTest {
        assertEquals(listOf(SseEvent("a\nb")), parse(line("data: a"), line("data: b")))
    }

    @Test
    fun eofWithOnlyCommentProducesNothing() = runTest {
        assertEquals(emptyList<SseEvent>(), parse(comment()))
    }

    @Test
    fun eventFieldPassedThrough() = runTest {
        assertEquals(
            listOf(SseEvent("x", "message")),
            parse(line("event: message"), line("data: x"), blank())
        )
    }

    @Test
    fun eventWithoutDataDropped() = runTest {
        assertEquals(emptyList<SseEvent>(), parse(line("event: ping"), blank()))
    }

    @Test
    fun eventTypeResetBetweenEvents() = runTest {
        assertEquals(
            listOf(SseEvent("a", "x"), SseEvent("b", null)),
            parse(line("event: x"), line("data: a"), blank(), line("data: b"), blank())
        )
    }

    @Test
    fun fieldOrderIndependent() = runTest {
        assertEquals(
            listOf(SseEvent("a", "x")),
            parse(line("data: a"), line("event: x"), blank())
        )
    }

    @Test
    fun emptyEventValuePassedThrough() = runTest {
        assertEquals(
            listOf(SseEvent("a", "")),
            parse(line("event:"), line("data: a"), blank())
        )
    }

    @Test
    fun lineWithoutColonIgnored() = runTest {
        assertEquals(
            listOf(SseEvent("a")),
            parse(line("bare line"), line("data: a"), blank())
        )
    }

    @Test
    fun colonInsideValuePreserved() = runTest {
        assertEquals(listOf(SseEvent("a:b")), parse(line("data: a:b"), blank()))
    }

    @Test
    fun idAndRetryIgnored() = runTest {
        assertEquals(
            listOf(SseEvent("a")),
            parse(line("id: 1"), line("retry: 1000"), line("data: a"), blank())
        )
    }

    @Test
    fun dataValueWithTrailingBlankDataLine() = runTest {
        // WHY: W3C SSE appends "\n" before each data line, so a trailing "data:" preserves a trailing newline.
        assertEquals(
            listOf(SseEvent("a\n")),
            parse(line("data: a"), line("data:"), blank())
        )
    }

    @Test
    fun coldFlowIsolation() = runTest {
        val stream = parser.parse(lines(line("data: a"), blank()))
        assertEquals(listOf(SseEvent("a")), stream.toList())
        assertEquals(listOf(SseEvent("a")), stream.toList())
    }

    @Test
    fun upstreamExceptionPropagates() = runTest {
        val boom = RuntimeException("boom")
        val upstream = flow<SseLine> {
            emit(line("data: a"))
            throw boom
        }
        val caught = runCatchingCancellable { parser.parse(upstream).toList() }.exceptionOrNull()
        assertTrue(caught === boom)
    }

    @Test
    fun cancellationPropagates() = runTest {
        val stream = parser.parse(flow {
            emit(line("data: a"))
            kotlinx.coroutines.delay(10_000)
        })
        var caught: CancellationException? = null
        val job = launch {
            try {
                stream.toList()
            } catch (e: CancellationException) {
                caught = e
            }
        }
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(caught != null)
    }
}
