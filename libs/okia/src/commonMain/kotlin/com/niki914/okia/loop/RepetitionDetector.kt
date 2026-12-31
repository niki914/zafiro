package com.niki914.okia.loop

internal class RepetitionDetector(
    private val minUnit: Int = DEFAULT_MIN_UNIT,
    private val maxRepeats: Int = DEFAULT_MAX_REPEATS,
    private val windowSize: Int = adaptiveWindowSize(maxRepeats),
) {

    constructor(config: RepetitionConfig) : this(
        minUnit = config.minUnit,
        maxRepeats = config.maxRepeats,
    )

    private val tail = StringBuilder()

    fun reset() {
        tail.clear()
    }

    fun feed(chunk: String): Boolean {
        if (chunk.isEmpty()) return false
        tail.append(chunk)
        if (tail.length > windowSize) {
            tail.deleteRange(0, tail.length - windowSize)
        }
        return detects()
    }

    private fun detects(): Boolean {
        for (unit in minUnit..(tail.length / maxRepeats)) {
            if (repeatsOf(unit) >= maxRepeats) return true
        }
        return false
    }

    private fun repeatsOf(unit: Int): Int {
        val end = tail.length
        val start = end - unit
        var count = 1
        var cursor = start
        while (cursor - unit >= 0) {
            if (!regionEquals(cursor - unit, cursor, unit)) return count
            count++
            cursor -= unit
        }
        return count
    }

    private fun regionEquals(aStart: Int, bStart: Int, length: Int): Boolean {
        for (offset in 0 until length) {
            if (tail[aStart + offset] != tail[bStart + offset]) return false
        }
        return true
    }

    internal companion object {
        const val DEFAULT_MIN_UNIT = 4
        const val DEFAULT_MAX_REPEATS = 10
        const val DEFAULT_WINDOW_SIZE = 200
        private const val MAX_UNIT_ESTIMATE = 30

        internal fun adaptiveWindowSize(maxRepeats: Int): Int {
            // WHY: cap window to DEFAULT_WINDOW_SIZE when maxRepeats >= 1000 (disabled threshold) to avoid huge allocations.
            if (maxRepeats >= 1000) return DEFAULT_WINDOW_SIZE
            return maxOf(DEFAULT_WINDOW_SIZE, maxRepeats * MAX_UNIT_ESTIMATE)
        }
    }
}

data class RepetitionConfig(
    val minUnit: Int,
    val maxRepeats: Int,
)
