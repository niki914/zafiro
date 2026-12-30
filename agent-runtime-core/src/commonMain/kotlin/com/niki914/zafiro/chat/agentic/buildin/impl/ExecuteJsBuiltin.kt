package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.okia.transport.HttpEngine
import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.chat.agentic.ExecutionPreflightEvaluator
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.TextResultBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.chat.agentic.codemode.CodeModeOutputExporter
import com.niki914.zafiro.chat.agentic.js.JsExecutionResult
import com.niki914.zafiro.chat.agentic.js.JsSandboxFileSystem
import com.niki914.zafiro.chat.agentic.js.JsSandboxPaths
import com.niki914.zafiro.chat.agentic.js.JsSandboxRunner
import com.niki914.zafiro.util.TextTruncation
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

class ExecuteJsBuiltin(
    private val paths: JsSandboxPaths,
    private val fileSystem: JsSandboxFileSystem,
    private val httpEngineProvider: () -> HttpEngine,
    private val outputExporter: CodeModeOutputExporter? = null,
    private val preflight: ExecutionPreflightEvaluator = ExecutionPreflightEvaluator(),
) : TextResultBuiltinTool() {

    private val runner = JsSandboxRunner(
        paths = paths,
        fileSystem = fileSystem,
        httpEngineProvider = httpEngineProvider,
    )

    override val name: String = NAME

    override val description: String = """
Execute JavaScript (ES2023 async body) in an isolated QuickJS sandbox inside the app sandbox.
Top-level `await` and `return` are supported. Both `return` value and `console.*` output are captured.
State does not persist between calls: every run starts fresh. Persist intentionally through files when needed.

Globals:
- `env`: frozen paths `{ WORKSPACE, SANDBOX, CACHE, TOOL_OUTPUT, SKILLS, LOGS, DATA }`.
- `fs`: sandboxed file API (relative paths resolve against `env.WORKSPACE`; paths outside `SANDBOX` and `CACHE` are rejected):
  - `fs.cwd()`, `fs.ls(path?)`, `fs.stat(path)`, `fs.exists(path)`
  - `fs.glob(pattern, base?)`, `fs.grep(pattern, path?, { ignoreCase?, maxResults? })`
  - `fs.read(path, { offset?, limit? })` (`offset` is 1-based line number, `limit` is max lines; use to inspect `tool_output/*.log`)
  - `fs.readBase64(path)`, `fs.writeBase64(path, base64)`
  - `fs.write(path, content)`, `fs.append(path, content)`, `fs.edit(path, oldText, newText)`
  - `fs.mkdir(path)`, `fs.rm(path, { recursive? })`, `fs.mv(src, dst)`, `fs.cp(src, dst)`
- `fetch(url, { method?, headers?, body?, timeoutMs? })`: HTTP/HTTPS only (5 MiB response cap); resolves to `{ status, ok, headers, async text(), async json() }`.
- Helpers: `console.{log,info,warn,error,debug}`, `sleep(ms)`, `atob(str)`, `btoa(str)`, `URLSearchParams`.

Limits: timeout 30 s default, 120 s max, 48 MiB heap. Output over 2000 lines / 50 KB is truncated; full output is exported to a file whose path is included in the result.
    """.trimIndent()

    override val defaultEnabled: Boolean = true

    override val inputSchemaJson: String? get() = SCHEMA

    override suspend fun invokeText(request: BuiltinToolRequest): TextToolResult {
        return when (val args = parseArgs(request.argumentsJson)) {
            is ParseResult.Success -> execute(args.code, args.timeoutMs)
            is ParseResult.InvalidJson -> TextToolResult.failure(
                code = "INVALID_ARGUMENTS_JSON",
                message = args.message,
            )

            ParseResult.MissingCode -> TextToolResult.failure(
                code = "MISSING_CODE",
                message = "Field 'code' is required.",
            )
        }
    }

    private suspend fun execute(code: String, timeoutMs: Long): TextToolResult {
        val decision = preflight.evaluate(code, toolName = name)
        if (!decision.allowed) {
            return TextToolResult.failure(
                code = "COMMAND_BLOCKED",
                message = buildString {
                    append(decision.reason.ifBlank { "Code blocked by execution rule." })
                    decision.matchedRuleId?.let { append("\nmatched_rule_id: $it") }
                    decision.matchedRuleName?.let { append("\nmatched_rule_name: $it") }
                    decision.matchedPattern?.let { append("\nmatched_pattern: $it") }
                },
            )
        }

        val execution = runCatchingCancellable {
            runner.execute(code = code, timeoutMs = timeoutMs)
        }.getOrElse { error ->
            return TextToolResult.failure(
                code = "SANDBOX_ERROR",
                message = error.message ?: "JavaScript execution failed.",
            )
        }

        return formatResult(execution, timeoutMs)
    }

    private fun formatResult(
        result: JsExecutionResult,
        timeoutMs: Long,
    ): TextToolResult {
        return when (result) {
            is JsExecutionResult.Success -> {
                val rawBody = buildSuccessBody(result.returnValue, result.consoleLines)
                val truncated = TextTruncation.formatTruncatedTail(
                    fullContent = rawBody,
                    exportFullOutput = outputExporter,
                )
                TextToolResult.success(truncated)
            }

            is JsExecutionResult.Failure -> {
                when (result.kind) {
                    JsExecutionResult.ErrorKind.TIMEOUT -> {
                        val partial = if (result.consoleLines.isNotEmpty()) {
                            TextTruncation.formatTruncatedTail(
                                fullContent = buildConsoleBlock(result.consoleLines),
                                exportFullOutput = outputExporter,
                            )
                        } else {
                            "Execution timed out after ${timeoutMs}ms."
                        }
                        TextToolResult.failure(
                            code = "TIMEOUT",
                            message = "$partial\n\n[Execution timed out: partial output shown]",
                        )
                    }

                    JsExecutionResult.ErrorKind.SCRIPT,
                    JsExecutionResult.ErrorKind.SANDBOX,
                    -> {
                        val rawBody = buildFailureBody(result)
                        val truncated = TextTruncation.formatTruncatedTail(
                            fullContent = rawBody,
                            exportFullOutput = outputExporter,
                        )
                        val code = if (result.kind == JsExecutionResult.ErrorKind.SCRIPT) {
                            "SCRIPT_ERROR"
                        } else {
                            "SANDBOX_ERROR"
                        }
                        TextToolResult.failure(code = code, message = truncated)
                    }
                }
            }
        }
    }

    private fun buildSuccessBody(
        returnValue: JsonElement?,
        consoleLines: List<String>,
    ): String {
        val valueText = formatReturnValue(returnValue)
        return buildString {
            if (valueText != null) {
                append(valueText)
            }
            if (consoleLines.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append(buildConsoleBlock(consoleLines))
            }
            if (isEmpty()) {
                append("(no output)")
            }
        }
    }

    private fun buildFailureBody(failure: JsExecutionResult.Failure): String {
        return buildString {
            val header = "${failure.name ?: failure.kind.name}: ${failure.message}"
            val stack = failure.stack?.trim()
            when {
                stack.isNullOrEmpty() -> append(header)
                stack.startsWith(header) || stack.startsWith(failure.message) -> append(stack)
                else -> {
                    append(header)
                    append("\n")
                    append(stack)
                }
            }
            if (failure.consoleLines.isNotEmpty()) {
                append("\n\n")
                append(buildConsoleBlock(failure.consoleLines))
            }
        }
    }

    private fun buildConsoleBlock(consoleLines: List<String>): String {
        return buildString {
            appendLine("<console_output>")
            appendLine(consoleLines.joinToString("\n"))
            append("</console_output>")
        }
    }

    private fun formatReturnValue(value: JsonElement?): String? {
        if (value == null || value is JsonNull) return null
        if (value is JsonPrimitive && value.isString) return value.content
        return value.toString()
    }

    private fun parseArgs(argumentsJson: String): ParseResult {
        val obj = try {
            Json.parseToJsonElement(argumentsJson.ifBlank { "{}" })
        } catch (_: SerializationException) {
            return ParseResult.InvalidJson("argumentsJson is not valid JSON.")
        } catch (_: IllegalArgumentException) {
            return ParseResult.InvalidJson("argumentsJson is not valid JSON.")
        }
        if (obj !is JsonObject) {
            return ParseResult.InvalidJson("argumentsJson must be a JSON object.")
        }
        val code = (obj["code"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.takeIf { it.isNotBlank() }
            ?: return ParseResult.MissingCode
        val timeoutMs = (obj["timeout_ms"] as? JsonPrimitive)?.longOrNull
            ?.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS) ?: DEFAULT_TIMEOUT_MS
        return ParseResult.Success(code, timeoutMs)
    }

    private sealed interface ParseResult {
        data class Success(val code: String, val timeoutMs: Long) : ParseResult
        data class InvalidJson(val message: String) : ParseResult
        data object MissingCode : ParseResult
    }

    companion object {
        const val NAME = "execute_js"
        private const val DEFAULT_TIMEOUT_MS = 30_000L
        private const val MIN_TIMEOUT_MS = 1_000L
        private const val MAX_TIMEOUT_MS = 120_000L

        private const val SCHEMA = """
{
  "type": "object",
  "properties": {
    "code": {
      "type": "string",
      "description": "JavaScript (ES2023 async body) source code to execute."
    },
    "ui_intent": {
      "type": "string"
    },
    "timeout_ms": {
      "type": "integer",
      "minimum": 1000,
      "maximum": 120000,
      "description": "Max wait in milliseconds (default 30000)."
    }
  },
  "required": ["code"]
}
        """
    }
}
