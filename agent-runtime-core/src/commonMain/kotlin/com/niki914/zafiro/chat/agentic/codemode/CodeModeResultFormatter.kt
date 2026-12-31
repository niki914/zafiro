package com.niki914.zafiro.chat.agentic.codemode

import com.niki914.codemode.CodeModeErrorKind
import com.niki914.codemode.CodeModeOutputItem
import com.niki914.codemode.CodeModeResult
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.util.TextTruncation
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

internal object CodeModeResultFormatter {

    private const val CHARS_PER_TOKEN = 4
    private const val MIN_OUTPUT_BYTES = 256

    fun format(
        result: CodeModeResult,
        maxOutputTokens: Int?,
        outputExporter: CodeModeOutputExporter? = null,
    ): TextToolResult {
        if (result.output.any { it is CodeModeOutputItem.Image }) {
            return TextToolResult.failure(
                code = "IMAGE_NOT_SUPPORTED",
                message = "Image output via image() is not supported inside codemode. " +
                    "Call 'view_image' or 'screenshot' directly instead.",
            )
        }

        val rawBody = buildBody(result)
        val maxBytes = resolveMaxBytes(maxOutputTokens)
        val truncated = TextTruncation.formatTruncatedTail(
            fullContent = rawBody,
            maxBytes = maxBytes,
            exportFullOutput = outputExporter,
        )

        return when (result) {
            is CodeModeResult.Success -> TextToolResult.success(truncated)
            is CodeModeResult.Failure -> {
                val code = when (result.error.kind) {
                    CodeModeErrorKind.TIMEOUT -> "TIMEOUT"
                    CodeModeErrorKind.ABORTED -> "ABORTED"
                    CodeModeErrorKind.SCRIPT -> "SCRIPT_ERROR"
                    CodeModeErrorKind.SANDBOX -> "SANDBOX_ERROR"
                }
                TextToolResult.failure(code = code, message = truncated)
            }
        }
    }

    private fun resolveMaxBytes(maxOutputTokens: Int?): Int {
        if (maxOutputTokens == null) return TextTruncation.DEFAULT_MAX_BYTES
        val bytesLong = maxOutputTokens.toLong() * CHARS_PER_TOKEN.toLong()
        return bytesLong.coerceIn(MIN_OUTPUT_BYTES.toLong(), Int.MAX_VALUE.toLong()).toInt()
    }

    private fun buildBody(result: CodeModeResult): String {
        val textItems = result.output.filterIsInstance<CodeModeOutputItem.Text>()
        val directOutputs = textItems.filter { !it.isConsole }.map { it.text }
        val consoleOutputs = textItems.filter { it.isConsole }.map { it.text }

        return buildString {
            when (result) {
                is CodeModeResult.Success -> {
                    val valueText = formatValue(result.value)
                    if (directOutputs.isNotEmpty()) {
                        append(directOutputs.joinToString("\n"))
                    }
                    if (valueText != null) {
                        if (isNotEmpty()) append("\n\n")
                        append(valueText)
                    }
                    if (consoleOutputs.isNotEmpty()) {
                        if (isNotEmpty()) append("\n\n")
                        appendLine("<console_output>")
                        appendLine(consoleOutputs.joinToString("\n"))
                        append("</console_output>")
                    }
                    if (isEmpty()) {
                        append("(no output)")
                    }
                }

                is CodeModeResult.Failure -> {
                    val header = "${result.error.name ?: result.error.kind.name}: ${result.error.message}"
                    val stack = result.error.stack?.trim()
                    when {
                        stack.isNullOrEmpty() -> append(header)
                        stack.startsWith(header) || stack.startsWith(result.error.message) -> append(stack)
                        else -> {
                            append(header)
                            append("\n")
                            append(stack)
                        }
                    }
                    if (directOutputs.isNotEmpty()) {
                        append("\n\n")
                        append(directOutputs.joinToString("\n"))
                    }
                    if (consoleOutputs.isNotEmpty()) {
                        append("\n\n")
                        appendLine("<console_output>")
                        appendLine(consoleOutputs.joinToString("\n"))
                        append("</console_output>")
                    }
                }
            }
        }
    }

    private fun formatValue(value: JsonElement?): String? {
        if (value == null || value is JsonNull) return null
        if (value is JsonPrimitive && value.isString) return value.content
        return value.toString()
    }
}
