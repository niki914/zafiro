package com.niki914.dexcompiler

import java.io.File
import java.io.IOException

internal object EcjDiagnosticParser {
    private val emacsHeader = Regex("""^(.+?):(\d+):\s+(error|warning):\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val numberedHeader = Regex("""^\d+\.\s+(ERROR|WARNING)\s+in\s+(.+?)\s+\(at line (\d+)\)$""")
    private val caretLine = Regex("""^[\t ]*\^+[\t ]*$""")

    fun parse(rawOutput: String, sourceRoot: File): List<CompileDiagnostic> {
        if (rawOutput.isBlank()) return emptyList()
        val lines = rawOutput.lines()
        val rootPrefixes = buildRootPrefixes(sourceRoot)
        val diagnostics = mutableListOf<CompileDiagnostic>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val emacsMatch = emacsHeader.matchEntire(line)
            if (emacsMatch != null) {
                val rawFile = emacsMatch.groupValues[1]
                val lineNumber = emacsMatch.groupValues[2].toIntOrNull() ?: 0
                val severity = parseSeverity(emacsMatch.groupValues[3])
                val message = emacsMatch.groupValues[4].trim()
                val column = extractCaretColumn(lines, i + 1)
                diagnostics += CompileDiagnostic(
                    file = stripRoot(rawFile, rootPrefixes),
                    line = lineNumber,
                    column = column,
                    severity = severity,
                    message = message
                )
                i++
                continue
            }

            val numberedMatch = numberedHeader.matchEntire(line.trim())
            if (numberedMatch != null) {
                val severity = parseSeverity(numberedMatch.groupValues[1])
                val rawFile = numberedMatch.groupValues[2]
                val lineNumber = numberedMatch.groupValues[3].toIntOrNull() ?: 0
                val column = extractCaretColumn(lines, i + 1)
                val message = extractNumberedMessage(lines, i + 1)
                diagnostics += CompileDiagnostic(
                    file = stripRoot(rawFile, rootPrefixes),
                    line = lineNumber,
                    column = column,
                    severity = severity,
                    message = message
                )
                i++
                continue
            }
            i++
        }

        if (diagnostics.isEmpty()) {
            val fallback = lines.firstOrNull { it.isNotBlank() }?.trim() ?: rawOutput.trim()
            diagnostics += CompileDiagnostic(
                file = null,
                line = 0,
                column = 0,
                severity = CompileDiagnostic.Severity.ERROR,
                message = fallback
            )
        }
        return diagnostics
    }

    private fun extractCaretColumn(lines: List<String>, startIndex: Int): Int {
        val limit = minOf(lines.size, startIndex + 4)
        for (j in startIndex until limit) {
            val candidate = lines[j]
            if (caretLine.matches(candidate)) {
                val idx = candidate.indexOf('^')
                if (idx >= 0) return idx + 1
            }
        }
        return 0
    }

    private fun extractNumberedMessage(lines: List<String>, startIndex: Int): String {
        val limit = minOf(lines.size, startIndex + 6)
        var sawCaret = false
        for (j in startIndex until limit) {
            val candidate = lines[j]
            if (caretLine.matches(candidate)) {
                sawCaret = true
                continue
            }
            if (sawCaret && candidate.isNotBlank() && !candidate.startsWith("----------")) {
                return candidate.trim()
            }
        }
        return "Compilation error"
    }

    private fun parseSeverity(token: String): CompileDiagnostic.Severity =
        if (token.equals("warning", ignoreCase = true)) {
            CompileDiagnostic.Severity.WARNING
        } else {
            CompileDiagnostic.Severity.ERROR
        }

    private fun buildRootPrefixes(sourceRoot: File): List<String> {
        val prefixes = LinkedHashSet<String>(2)
        prefixes.add(normalizePath(sourceRoot.absolutePath).trimEnd('/') + "/")
        val canonical = try {
            sourceRoot.canonicalPath
        } catch (_: IOException) {
            null
        }
        if (canonical != null) {
            prefixes.add(normalizePath(canonical).trimEnd('/') + "/")
        }
        return prefixes.toList()
    }

    private fun stripRoot(rawFile: String, rootPrefixes: List<String>): String {
        val normalized = normalizePath(rawFile)
        for (prefix in rootPrefixes) {
            if (normalized.startsWith(prefix)) {
                return normalized.removePrefix(prefix)
            }
        }
        return normalized
    }

    private fun normalizePath(path: String): String = path.replace('\\', '/')
}
