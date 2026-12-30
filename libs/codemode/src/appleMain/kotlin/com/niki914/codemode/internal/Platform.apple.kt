package com.niki914.codemode.internal

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSLock
import platform.Foundation.NSMakeRange
import platform.Foundation.NSString
import platform.Foundation.NSStringEnumerationByWords
import platform.Foundation.create
import platform.Foundation.enumerateSubstringsInRange
import platform.Foundation.precomposedStringWithCanonicalMapping
import platform.posix.CLOCK_MONOTONIC
import platform.posix.clock_gettime_nsec_np

@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
internal actual fun platformNormalizeNfc(text: String): String {
    return NSString.create(string = text).precomposedStringWithCanonicalMapping
}

@OptIn(BetaInteropApi::class, ExperimentalForeignApi::class)
internal actual fun platformSegmentWords(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val nsText = NSString.create(string = text)
    val words = mutableListOf<String>()
    nsText.enumerateSubstringsInRange(
        range = NSMakeRange(0u, nsText.length),
        options = NSStringEnumerationByWords,
    ) { substring, _, _, _ ->
        val token = substring?.trim().orEmpty()
        if (token.isNotEmpty() && token.any { it.isLetterOrDigit() }) {
            appendSplitCjkTokens(token, words)
        }
    }
    return words
}

private fun appendSplitCjkTokens(token: String, out: MutableList<String>) {
    val nonCjk = StringBuilder()
    var i = 0
    while (i < token.length) {
        val ch = token[i]
        if (ch.isHighSurrogate() && i + 1 < token.length && token[i + 1].isLowSurrogate()) {
            val low = token[i + 1]
            val codePoint = 0x10000 + ((ch.code - 0xD800) shl 10) + (low.code - 0xDC00)
            if (isHanCodePoint(codePoint)) {
                if (nonCjk.isNotEmpty()) {
                    out.add(nonCjk.toString())
                    nonCjk.clear()
                }
                out.add(token.substring(i, i + 2))
            } else {
                nonCjk.append(ch).append(low)
            }
            i += 2
        } else {
            if (isHanCodePoint(ch.code)) {
                if (nonCjk.isNotEmpty()) {
                    out.add(nonCjk.toString())
                    nonCjk.clear()
                }
                out.add(ch.toString())
            } else {
                nonCjk.append(ch)
            }
            i++
        }
    }
    if (nonCjk.isNotEmpty()) {
        out.add(nonCjk.toString())
    }
}

private fun isHanCodePoint(codePoint: Int): Boolean {
    return codePoint in 0x3400..0x4DBF ||
        codePoint in 0x4E00..0x9FFF ||
        codePoint in 0xF900..0xFAFF ||
        codePoint in 0x20000..0x2CEAF ||
        codePoint in 0x2CEB0..0x2EBEF ||
        codePoint in 0x30000..0x323AF
}

internal actual fun platformNanoTime(): Long {
    return clock_gettime_nsec_np(CLOCK_MONOTONIC.toUInt()).toLong()
}

internal actual fun rethrowIfInterrupted(throwable: Throwable) = Unit

internal actual class ThreadSafeQueue<T> {
    private val lock = NSLock()
    private val items = mutableListOf<T>()

    actual fun add(item: T) {
        lock.lock()
        try {
            items.add(item)
        } finally {
            lock.unlock()
        }
    }

    actual fun toList(): List<T> {
        lock.lock()
        try {
            return items.toList()
        } finally {
            lock.unlock()
        }
    }
}
