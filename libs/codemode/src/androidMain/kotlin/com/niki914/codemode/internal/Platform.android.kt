package com.niki914.codemode.internal

import android.icu.text.BreakIterator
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
        if (iterator.ruleStatus != BreakIterator.WORD_NONE) {
            val token = text.substring(start, end).trim()
            if (token.isNotEmpty()) words.add(token)
        }
        start = end
        end = iterator.next()
    }
    return words
}

internal actual fun platformNanoTime(): Long = System.nanoTime()

internal actual class ThreadSafeQueue<T> {
    private val delegate = ConcurrentLinkedQueue<T>()

    actual fun add(item: T) {
        delegate.add(item)
    }

    actual fun toList(): List<T> = delegate.toList()
}
