package com.niki914.dexcompiler

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class EcjDiagnosticParserTest {
    @Test
    fun parsesEmacsFormatWithRelativeFileLineAndColumn() {
        val root = File("/tmp/job-1/src")
        val raw = buildString {
            appendLine("/tmp/job-1/src/com/demo/MainHook.java:14: error: cannot find symbol")
            appendLine("        api.missingMethod();")
            appendLine("            ^^^^^^^^^^^^^")
            appendLine("1 problem (1 error)")
        }

        val diagnostics = EcjDiagnosticParser.parse(raw, root)
        assertEquals(1, diagnostics.size)
        val diag = diagnostics.single()
        assertEquals("com/demo/MainHook.java", diag.file)
        assertEquals(14, diag.line)
        assertEquals(13, diag.column)
        assertEquals(CompileDiagnostic.Severity.ERROR, diag.severity)
        assertEquals("cannot find symbol", diag.message)
    }

    @Test
    fun parsesNumberedFormat() {
        val root = File("/tmp/job-2/src")
        val raw = buildString {
            appendLine("----------")
            appendLine("1. ERROR in /tmp/job-2/src/Helper.java (at line 7)")
            appendLine("    int x = \"bad\";")
            appendLine("            ^^^^^")
            appendLine("Type mismatch: cannot convert from String to int")
            appendLine("----------")
        }

        val diagnostics = EcjDiagnosticParser.parse(raw, root)
        assertEquals(1, diagnostics.size)
        val diag = diagnostics.single()
        assertEquals("Helper.java", diag.file)
        assertEquals(7, diag.line)
        assertEquals(13, diag.column)
        assertEquals(CompileDiagnostic.Severity.ERROR, diag.severity)
        assertEquals("Type mismatch: cannot convert from String to int", diag.message)
    }
}
