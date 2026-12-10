package com.niki914.codemode.internal

internal expect fun platformNormalizeNfc(text: String): String

internal expect fun platformSegmentWords(text: String): List<String>

internal expect fun platformNanoTime(): Long

internal expect class ThreadSafeQueue<T>() {
    fun add(item: T)
    fun toList(): List<T>
}
