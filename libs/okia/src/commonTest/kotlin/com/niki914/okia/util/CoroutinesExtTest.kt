// githooks:ignore-file bare-catch 单测：在此断言异常抛出与捕获
package com.niki914.okia.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class CoroutinesExtTest {

    @Test
    fun runCatchingCancellable_rethrowsCancellationException() {
        val expected = CancellationException("coroutine cancelled")
        try {
            runCatchingCancellable {
                throw expected
            }
            fail("Expected CancellationException was not thrown")
        } catch (e: Throwable) {
            assertEquals(expected, e)
        }
    }

    @Test
    fun runCatchingCancellable_rethrowsTimeoutCancellationException() {
        try {
            runBlocking {
                runCatchingCancellable {
                    withTimeout(1) {
                        delay(50)
                    }
                }
            }
            fail("Expected TimeoutCancellationException was not thrown")
        } catch (e: Throwable) {
            assertTrue(e is TimeoutCancellationException)
        }
    }

    @Test
    fun runCatchingCancellable_catchesNormalExceptionAsFailure() {
        val exception = IllegalStateException("network failed")
        val result = runCatchingCancellable {
            throw exception
        }
        assertTrue(result.isFailure)
        assertEquals(exception, result.exceptionOrNull())
    }

    @Test
    fun runCatchingCancellable_returnsSuccessOnNormalValue() {
        val result = runCatchingCancellable { "okia" }
        assertEquals(Result.success("okia"), result)
    }

    @Test
    fun tryOrNull_rethrowsCancellationException() {
        try {
            tryOrNull {
                throw CancellationException("cancelled")
            }
            fail("Expected CancellationException was not thrown")
        } catch (e: Throwable) {
            assertTrue(e is CancellationException)
        }
    }

    @Test
    fun tryOrNull_returnsNullOnNormalException() {
        val result = tryOrNull {
            throw IllegalStateException("something wrong")
        }
        assertNull(result)
    }

    @Test
    fun tryOrDefault_rethrowsCancellationException() {
        try {
            tryOrDefault("fallback") {
                throw CancellationException("cancelled")
            }
            fail("Expected CancellationException was not thrown")
        } catch (e: Throwable) {
            assertTrue(e is CancellationException)
        }
    }

    @Test
    fun tryOrDefault_returnsDefaultOnNormalException() {
        val result = tryOrDefault("fallback") {
            throw IllegalStateException("something wrong")
        }
        assertEquals("fallback", result)
    }

    @Test
    fun tryIgnore_rethrowsCancellationException() {
        try {
            tryIgnore {
                throw CancellationException("cancelled")
            }
            fail("Expected CancellationException was not thrown")
        } catch (e: Throwable) {
            assertTrue(e is CancellationException)
        }
    }

    @Test
    fun tryIgnore_swallowsNormalException() {
        var executed = false
        tryIgnore {
            executed = true
            throw IllegalStateException("ignored")
        }
        assertTrue(executed)
    }

    @Test
    fun mapCatchingCancellable_transformsSuccessValue() {
        val original = Result.success(10)
        val transformed = original.mapCatchingCancellable { it * 2 }
        assertEquals(Result.success(20), transformed)
    }

    @Test
    fun mapCatchingCancellable_rethrowsCancellationException() {
        val original = Result.success("ok")
        try {
            original.mapCatchingCancellable {
                throw CancellationException("cancelled inside map")
            }
            fail("Expected CancellationException was not thrown")
        } catch (e: Throwable) {
            assertTrue(e is CancellationException)
        }
    }
}
