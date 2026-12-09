package com.niki914.zafiro.chat.agentic.buildin

import com.niki914.zafiro.chat.agentic.buildin.TextToolResult.Status
import com.niki914.zafiro.chat.agentic.buildin.TextToolResultCodec.MAX_HEADER_BYTES
import java.nio.charset.StandardCharsets

object TextToolResultCodec {

    const val CODE_MALFORMED = "MALFORMED_TOOL_RESULT"
    private const val MAX_HEADER_LINES = 16
    private const val MAX_HEADER_BYTES = 4096

    fun encode(result: TextToolResult): String {
        return encodeHeader(result) + "\n\n" + result.payload
    }

    fun decode(raw: String): TextToolResult? {
        val firstNewline = raw.indexOf('\n')
        if (firstNewline == -1) return null
        val sentinel = raw.substring(0, firstNewline)
        if (sentinel != "#!tool-result") return null

        val rest = raw.substring(firstNewline + 1)

        val sepIndex = rest.indexOf("\n\n")
        if (sepIndex == -1) {
            return malformed(raw, "Missing blank line separator between header and payload")
        }

        val headerSection = rest.substring(0, sepIndex)
        val payload = rest.substring(sepIndex + 2)

        val headerLines = headerSection.split("\n")
        if (headerLines.size > MAX_HEADER_LINES) {
            return malformed(raw, "Header exceeds $MAX_HEADER_LINES lines")
        }
        if (headerSection.toByteArray(StandardCharsets.UTF_8).size > MAX_HEADER_BYTES) {
            return malformed(raw, "Header exceeds $MAX_HEADER_BYTES bytes")
        }

        val parseResult = parseHeader(headerLines)
        if (parseResult == null) {
            return malformed(raw, "Invalid header format")
        }

        val fields = parseResult

        val statusStr = fields["status"]
            ?: return malformed(raw, "Missing status field")
        val status = when (statusStr.lowercase()) {
            "success" -> Status.Success
            "failure" -> Status.Failure
            else -> return malformed(raw, "Invalid status value: $statusStr")
        }

        val code = fields["code"]
        val message = fields["message"]

        return TextToolResult(status, payload, code, message)
    }

    private fun encodeHeader(result: TextToolResult): String {
        val lines = mutableListOf(
            "#!tool-result",
            "#!status: ${result.status.name.lowercase()}",
        )
        if (result.status == Status.Failure) {
            if (!result.code.isNullOrEmpty()) {
                lines.add("#!code: ${result.code}")
            }
            if (!result.message.isNullOrEmpty()) {
                val folded = result.message!!
                    .replace("\r\n", " ")
                    .replace('\r', ' ')
                    .replace('\n', ' ')
                    .replace('\t', ' ')
                lines.add(truncateMessage(lines, folded))
            }
        }
        return lines.joinToString("\n")
    }

    internal fun truncateMessage(prefixLines: List<String>, message: String): String {
        val ellipsis = "…"

        val fullLine = "#!message: $message"
        val testLines = prefixLines + fullLine
        if (testLines.joinToString("\n")
                .toByteArray(StandardCharsets.UTF_8).size <= MAX_HEADER_BYTES
        ) {
            return fullLine
        }

        // WHY: loop always terminates because empty truncated + "…" (3 UTF-8 bytes) plus prefix fits well under MAX_HEADER_BYTES.
        var truncated = message
        while (true) {
            truncated = truncated.substring(0, truncated.length - 1)
            val displayMsg = "$truncated$ellipsis"
            val line = "#!message: $displayMsg"
            val test = prefixLines + line
            if (test.joinToString("\n")
                    .toByteArray(StandardCharsets.UTF_8).size <= MAX_HEADER_BYTES
            ) {
                return line
            }
        }
    }

    private fun parseHeader(lines: List<String>): Map<String, String>? {
        val fields = mutableMapOf<String, String>()
        for (line in lines) {
            if (!line.startsWith("#!")) return null
            val content = line.removePrefix("#!")
            val sep = content.indexOf(": ")
            if (sep == -1) return null
            val key = content.substring(0, sep).trim()
            val value = content.substring(sep + 2).trim()
            if (key.isEmpty() || fields.containsKey(key)) return null
            fields[key] = value
        }
        return fields
    }

    private fun malformed(raw: String, reason: String): TextToolResult {
        return TextToolResult(Status.Failure, raw, CODE_MALFORMED, reason)
    }
}
