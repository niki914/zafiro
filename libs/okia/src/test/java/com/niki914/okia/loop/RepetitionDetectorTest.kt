package com.niki914.okia.loop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepetitionDetectorTest {

    @Test
    fun normalTextDoesNotTrigger() {
        val detector = RepetitionDetector()

        assertFalse(detector.feed("The quick brown fox jumps over the lazy dog."))
        assertFalse(detector.feed(" Another sentence follows here."))
    }

    @Test
    fun repeatedUnitTriggersAtThreshold() {
        val detector = RepetitionDetector(minUnit = 4, maxRepeats = 10)

        assertFalse(detector.feed("abcd".repeat(9)))
        assertTrue(detector.feed("abcd"))
    }

    @Test
    fun shortUnitRepeatingTriggers() {
        val detector = RepetitionDetector(minUnit = 4, maxRepeats = 10)

        assertTrue(detector.feed("Let me ".repeat(10)))
    }

    @Test
    fun resetClearsHistory() {
        val detector = RepetitionDetector(minUnit = 4, maxRepeats = 10)

        assertFalse(detector.feed("abcd".repeat(9)))
        detector.reset()
        assertFalse(detector.feed("abcd".repeat(9)))
    }

    @Test
    fun detectionWorksAcrossChunks() {
        val detector = RepetitionDetector(minUnit = 4, maxRepeats = 10)

        var triggered = false
        repeat(10) { if (detector.feed("abcd")) triggered = true }
        assertTrue(triggered)
    }

    @Test
    fun windowKeepsOldTextFromTriggeringAgain() {
        val detector = RepetitionDetector(minUnit = 4, maxRepeats = 10, windowSize = 40)

        assertTrue(detector.feed("abcd".repeat(10)))
        assertFalse(detector.feed("x".repeat(60) + "tail"))
    }

    @Test
    fun singleCharacterRepeatTriggersAtThreshold() {
        val detector = RepetitionDetector(minUnit = 4, maxRepeats = 10)

        assertFalse(detector.feed("哈".repeat(39)))
        assertTrue(detector.feed("哈"))
    }

    @Test
    fun normalMarkdownElementsDoNotTrigger() {
        val detector = RepetitionDetector()
        val samples = listOf(
            "---",
            "***",
            "--------------------",
            "|---|---|",
            "...",
        )
        for (sample in samples) {
            assertFalse("should not trigger: <$sample>", detector.feed(sample))
            detector.reset()
        }
    }

    @Test
    fun unreachableThresholdNeverTriggers() {
        val detector = RepetitionDetector(
            RepetitionConfig(minUnit = Int.MAX_VALUE, maxRepeats = Int.MAX_VALUE)
        )

        assertFalse(detector.feed("abcd".repeat(1000)))
    }

    @Test
    fun higherThresholdsTolerateWhatLowerAborts() {
        val payload = "abcdefgh".repeat(12)

        val relaxed = RepetitionDetector(RepetitionConfig(minUnit = 8, maxRepeats = 24))
        val strict = RepetitionDetector(RepetitionConfig(minUnit = 4, maxRepeats = 10))

        assertFalse(relaxed.feed(payload))
        assertTrue(strict.feed(payload))
    }

    // WHY: relaxed thresholds must scale the window so long units are not missed when tail.length / maxRepeats < unit.
    @Test
    fun adaptiveWindowDetectsLongerUnitsAtRelaxedThreshold() {
        val detector = RepetitionDetector(RepetitionConfig(minUnit = 8, maxRepeats = 24))
        val unit = "123456789012"
        assertTrue(detector.feed(unit.repeat(24)))
    }
}
