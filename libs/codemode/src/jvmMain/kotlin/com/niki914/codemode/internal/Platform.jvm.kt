package com.niki914.codemode.internal

import java.text.BreakIterator
import java.text.Normalizer
import java.util.concurrent.ConcurrentLinkedQueue

internal actual fun platformNormalizeNfc(text: String): String {
    return Normalizer.normalize(text, Normalizer.Form.NFC)
}

internal actual fun platformSegmentWords(text: String): List<String> {
    val iterator = BreakIterator.getWordInstance()
    iterator.setText(text)
    val words = mutableListOf<String>()
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        val token = text.substring(start, end).trim()
        if (token.isNotEmpty() && token.any { it.isLetterOrDigit() }) {
            appendSplitCjkTokens(token, words)
        }
        start = end
        end = iterator.next()
    }
    return words
}

private fun appendSplitCjkTokens(token: String, out: MutableList<String>) {
    val nonCjk = StringBuilder()
    for (ch in token) {
        if (Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN) {
            if (nonCjk.isNotEmpty()) {
                out.add(nonCjk.toString())
                nonCjk.clear()
            }
            out.add(ch.toString())
        } else {
            nonCjk.append(ch)
        }
    }
    if (nonCjk.isNotEmpty()) {
        out.add(nonCjk.toString())
    }
}

internal actual fun platformNanoTime(): Long = System.nanoTime()

internal actual class ThreadSafeQueue<T> {
    private val delegate = ConcurrentLinkedQueue<T>()

    actual fun add(item: T) {
        delegate.add(item)
    }

    actual fun toList(): List<T> = delegate.toList()
}
