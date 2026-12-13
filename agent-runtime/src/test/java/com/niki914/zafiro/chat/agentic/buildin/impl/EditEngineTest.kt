package com.niki914.zafiro.chat.agentic.buildin.impl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EditEngineTest {

    @Test
    fun exactReplacement_applies() {
        val applied = EditEngine.apply(
            "hello\nworld\n",
            listOf(EditEngine.Edit("world", "there")),
            "a.txt",
        )
        assertEquals("hello\nthere\n", applied.newContent)
    }

    @Test
    fun multipleEdits_matchAgainstOriginalNotIncrementally() {
        val applied = EditEngine.apply(
            "one\ntwo\nthree\n",
            listOf(
                EditEngine.Edit("one", "1\n1b"),
                EditEngine.Edit("three", "3"),
            ),
            "a.txt",
        )
        assertEquals("1\n1b\ntwo\n3\n", applied.newContent)
    }

    @Test
    fun notFound_throws() {
        val error = assertThrows(EditEngine.EditFailure::class.java) {
            EditEngine.apply("hello\n", listOf(EditEngine.Edit("absent", "x")), "a.txt")
        }
        assertEquals("EDIT_NOT_FOUND", error.code)
    }

    @Test
    fun duplicateOccurrences_throwsInsteadOfReplacingFirst() {
        val error = assertThrows(EditEngine.EditFailure::class.java) {
            EditEngine.apply("same\nsame\n", listOf(EditEngine.Edit("same", "x")), "a.txt")
        }
        assertEquals("EDIT_DUPLICATE", error.code)
    }

    @Test
    fun overlappingEdits_throws() {
        val error = assertThrows(EditEngine.EditFailure::class.java) {
            EditEngine.apply(
                "abcdef\n",
                listOf(EditEngine.Edit("abc", "x"), EditEngine.Edit("bcd", "y")),
                "a.txt",
            )
        }
        assertEquals("EDIT_OVERLAP", error.code)
    }

    @Test
    fun fuzzyMatch_smartQuoteInFile_matchesAsciiOldText() {
        val applied = EditEngine.apply(
            "it\u2019s fine\n",
            listOf(EditEngine.Edit("it's fine", "it is fine")),
            "a.txt",
        )
        assertTrue(applied.newContent.contains("it is fine"))
    }

    @Test
    fun noChange_throws() {
        val error = assertThrows(EditEngine.EditFailure::class.java) {
            EditEngine.apply("hello\n", listOf(EditEngine.Edit("hello", "hello")), "a.txt")
        }
        assertEquals("EDIT_NO_CHANGE", error.code)
    }

    @Test
    fun emptyOldText_throws() {
        val error = assertThrows(EditEngine.EditFailure::class.java) {
            EditEngine.apply("hello\n", listOf(EditEngine.Edit("", "x")), "a.txt")
        }
        assertEquals("EDIT_EMPTY_OLD_TEXT", error.code)
    }

    @Test
    fun normalizeToLF_convertsCrlfAndLoneCr() {
        assertEquals("a\nb\nc\n", EditEngine.normalizeToLF("a\r\nb\rc\n"))
    }

    @Test
    fun displayDiff_containsRemovedAndAddedLines() {
        val applied = EditEngine.apply(
            "keep\nold line\nkeep2\n",
            listOf(EditEngine.Edit("old line", "new line")),
            "a.txt",
        )
        val diff = EditEngine.displayDiff(applied)
        assertTrue(diff.contains("-2 old line"))
        assertTrue(diff.contains("+2 new line"))
    }

    @Test
    fun displayDiff_showsTailContextLines() {
        val applied = EditEngine.apply(
            "keep\nold line\nkeep2\n",
            listOf(EditEngine.Edit("old line", "new line")),
            "a.txt",
        )
        assertTrue(EditEngine.displayDiff(applied).contains(" 3 keep2"))
    }

    @Test
    fun displayDiff_pureDeletion_hasNoAddedLines() {
        val applied = EditEngine.apply(
            "a\nold\nb\n",
            listOf(EditEngine.Edit("old\n", "")),
            "a.txt",
        )
        val diff = EditEngine.displayDiff(applied)
        assertTrue(diff.contains("-2 old"))
        assertFalse(diff.lines().any { it.startsWith("+") })
    }

    @Test
    fun crlfContent_appliesAndNormalizesToLF() {
        val applied = EditEngine.apply(
            EditEngine.normalizeToLF("a\r\nb\r\n"),
            listOf(EditEngine.Edit("b", "x")),
            "a.txt",
        )
        assertEquals("a\nx\n", applied.newContent)
    }
}
