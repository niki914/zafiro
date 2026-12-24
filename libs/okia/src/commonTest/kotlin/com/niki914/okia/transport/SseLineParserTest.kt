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

class SseLineParserTest {

    private val parser = SseLineParser()

    private suspend fun parse(vararg chunks: String): List<SseLine> =
        parser.parse(chunks.toList().asFlow()).toList()

    private fun chunks(vararg chunks: String): Flow<String> = chunks.toList().asFlow()

    @Test
    fun splitsOnLf() = runTest {
        assertEquals(listOf(SseLine("a"), SseLine("b")), parse("a\nb\n"))
    }

    @Test
    fun splitsOnCrlf() = runTest {
        assertEquals(listOf(SseLine("a"), SseLine("b")), parse("a\r\nb\r\n"))
    }

    @Test
    fun splitsOnCr() = runTest {
        assertEquals(listOf(SseLine("a"), SseLine("b")), parse("a\rb\r"))
    }

    @Test
    fun mixedDelimiters() = runTest {
        assertEquals(listOf(SseLine("a"), SseLine("b"), SseLine("c")), parse("a\rb\nc\r\n"))
    }

    @Test
    fun crlfInSameBlockIsOneDelimiter() = runTest {
        assertEquals(listOf(SseLine("a"), SseLine("")), parse("a\r\n\r\n"))
    }

    @Test
    fun blockBoundaryAtLf() = runTest {
        assertEquals(listOf(SseLine("ab"), SseLine("cd")), parse("ab", "\ncd\n"))
    }

    @Test
    fun blockBoundaryAtCr() = runTest {
        assertEquals(listOf(SseLine("ab"), SseLine("cd")), parse("ab", "\rcd\r"))
    }

    @Test
    fun blockBoundaryInMiddleOfLine() = runTest {
        assertEquals(listOf(SseLine("abcd"), SseLine("ef")), parse("ab", "cd", "\nef\n"))
    }

    @Test
    fun crlfAcrossBlocks() = runTest {
        assertEquals(listOf(SseLine("ab"), SseLine("cd")), parse("ab\r", "\ncd\n"))
    }

    @Test
    fun crAtBlockEndNotFollowedByLf() = runTest {
        assertEquals(listOf(SseLine("ab"), SseLine("cd")), parse("ab\r", "cd\n"))
    }

    @Test
    fun oneCharPerBlock() = runTest {
        assertEquals(
            listOf(SseLine("abc"), SseLine("def")),
            parse("a", "b", "c", "\n", "d", "e", "f", "\n")
        )
    }

    @Test
    fun trailingCrAtEofDoesNotCreatePendingLine() = runTest {
        assertEquals(listOf(SseLine("ab")), parse("ab\r"))
    }

    @Test
    fun flushLastLineWithoutTrailingNewline() = runTest {
        assertEquals(listOf(SseLine("a"), SseLine("b")), parse("a\nb"))
    }

    @Test
    fun trailingNewlineProducesNoExtraLine() = runTest {
        assertEquals(listOf(SseLine("a")), parse("a\n"))
    }

    @Test
    fun trailingCrlfProducesNoExtraLine() = runTest {
        assertEquals(listOf(SseLine("a")), parse("a\r\n"))
    }

    @Test
    fun commentLineIsNull() = runTest {
        assertEquals(listOf(SseLine(null), SseLine("data: x")), parse(": keep-alive\ndata: x\n"))
    }

    @Test
    fun emptyLineIsEmptyString() = runTest {
        assertEquals(listOf(SseLine("")), parse("\n"))
    }

    @Test
    fun ordinaryLineKeepsOriginalText() = runTest {
        assertEquals(listOf(SseLine("data: a:b")), parse("data: a:b\n"))
    }

    @Test
    fun bomAtStreamStartRemoved() = runTest {
        assertEquals(listOf(SseLine("data: x")), parse("\uFEFFdata: x\n"))
    }

    @Test
    fun bomInLaterBlockPreserved() = runTest {
        assertEquals(
            listOf(SseLine("data: a"), SseLine("\uFEFFdata: b")),
            parse("data: a\n", "\uFEFFdata: b\n")
        )
    }

    @Test
    fun emptyInputProducesNoLines() = runTest {
        assertEquals(emptyList<SseLine>(), parse())
    }

    @Test
    fun emptyChunkProducesNothing() = runTest {
        assertEquals(listOf(SseLine("a")), parse("", "a", "", "\n", ""))
    }

    @Test
    fun longLineNotTruncated() = runTest {
        val long = "data: " + "x".repeat(100_000)
        assertEquals(listOf(SseLine(long)), parse(long + "\n"))
    }

    @Test
    fun coldFlowIsolation() = runTest {
        val stream = parser.parse(chunks("a\nb\n"))
        assertEquals(listOf(SseLine("a"), SseLine("b")), stream.toList())
        assertEquals(listOf(SseLine("a"), SseLine("b")), stream.toList())
    }

    @Test
    fun upstreamExceptionPropagates() = runTest {
        val boom = RuntimeException("boom")
        val upstream = flow<String> {
            emit("a\n")
            throw boom
        }
        val caught = runCatchingCancellable { parser.parse(upstream).toList() }.exceptionOrNull()
        assertTrue(caught === boom)
    }

    @Test
    fun cancellationPropagates() = runTest {
        val stream = parser.parse(flow { emit("a"); kotlinx.coroutines.delay(10_000) })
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
