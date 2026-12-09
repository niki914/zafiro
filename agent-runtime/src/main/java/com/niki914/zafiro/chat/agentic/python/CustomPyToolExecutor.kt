package com.niki914.zafiro.chat.agentic.python

import com.niki914.zafiro.chat.LocalTool
import com.niki914.zafiro.chat.agentic.ToolExecutionPreflight
import com.niki914.zafiro.util.ToolOutputTruncator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

// WHY: re-evaluates preflight rules and path permissions at execution time because rules may be added after save or paths may come from runtime args.
class CustomPyToolExecutor(
    private val exec: suspend (code: String, timeoutMs: Long) -> PyExecOutput = PyRuntime::exec,
    private val preflight: ToolExecutionPreflight = ToolExecutionPreflight(),
    private val exportDir: File? = ToolOutputTruncator.defaultExportDir(),
) {
    suspend fun execute(tool: LocalTool.Py, argumentsJson: String): String {
        val args = parseArguments(argumentsJson)
        val decision = preflight.evaluate(tool.code + "\n" + argumentsJson, toolName = tool.name)
        if (!decision.allowed) {
            return failureJson(
                tool.name,
                "COMMAND_BLOCKED",
                decision.reason.ifBlank { "Code blocked by execution rule." },
            )
        }
        preflight.ensurePathAccess(tool.code + "\n" + argumentsJson)
        return try {
            val result = exec(CustomPyToolHarness.buildRunner(tool.code, args), tool.timeoutMs)
            JsonObject(
                mapOf(
                    "ok" to JsonPrimitive(true),
                    "tool" to JsonPrimitive(tool.name),
                    "stdout" to JsonPrimitive(
                        ToolOutputTruncator.filterForAgent(
                            fullContent = result.output,
                            existingFile = result.file,
                            exportDir = exportDir,
                        )
                    ),
                )
            ).toString()
        } catch (e: TimeoutCancellationException) {
            failureJson(
                tool.name,
                "TIMEOUT",
                "Execution timed out after ${tool.timeoutMs / 1000}s."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            failureJson(tool.name, "PYTHON_ERROR", t.message ?: "Python execution failed.")
        }
    }

    private fun parseArguments(argumentsJson: String): String {
        if (argumentsJson.isBlank()) return "{}"
        val element = try {
            Json.parseToJsonElement(argumentsJson)
        } catch (_: Exception) {
            return "{}"
        }
        return if (element is JsonObject) argumentsJson else "{}"
    }

    private fun failureJson(name: String, code: String, message: String): String {
        return JsonObject(
            mapOf(
                "ok" to JsonPrimitive(false),
                "tool" to JsonPrimitive(name),
                "code" to JsonPrimitive(code),
                "message" to JsonPrimitive(message),
            )
        ).toString()
    }
}
