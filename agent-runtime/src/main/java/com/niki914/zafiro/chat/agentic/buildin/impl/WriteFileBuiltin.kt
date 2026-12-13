package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.zafiro.chat.agentic.ToolExecutionPreflight
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.TextResultBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

class WriteFileBuiltin(
    var anchorDir: File? = FileOperationSupport.defaultAnchorDir(),
    private val preflight: ToolExecutionPreflight = ToolExecutionPreflight(),
) : TextResultBuiltinTool() {

    override val name: String = "write"

    override val description: String =
        "Write content to a file. Creates the file if it doesn't exist, overwrites if it does. " +
            "Automatically creates parent directories.\n\n" +
            "Use write only for new files or complete rewrites. For targeted changes to an existing file, use edit instead — " +
            "rewriting the whole file to change a few lines wastes output and risks unintended changes.\n\n" +
            "Path may be absolute or relative. Relative paths resolve against the app files directory; " +
            "prefer absolute paths for external storage (e.g. /sdcard/...)."

    override val defaultEnabled: Boolean = true

    override val inputSchemaJson: String? get() = SCHEMA

    override suspend fun invokeText(request: BuiltinToolRequest): TextToolResult {
        val obj = try {
            Json.parseToJsonElement(request.argumentsJson.ifBlank { "{}" })
        } catch (e: SerializationException) {
            return invalidJson(e.message)
        } catch (e: IllegalArgumentException) {
            return invalidJson(e.message)
        }
        if (obj !is JsonObject) return invalidJson("argumentsJson must be a JSON object.")

        val path = obj.stringField("path")?.takeIf { it.isNotBlank() }
            ?: return TextToolResult.failure(code = "MISSING_PATH", message = "Field 'path' is required.")
        val content = obj.stringField("content")
            ?: return TextToolResult.failure(code = "MISSING_CONTENT", message = "Field 'content' is required.")

        val anchor = anchorDir ?: FileOperationSupport.defaultAnchorDir()?.also { anchorDir = it }
        if (!File(path).isAbsolute && anchor == null) {
            return TextToolResult.failure(
                code = "CONTEXT_UNAVAILABLE",
                message = "write is not available because the app files directory is unavailable.",
            )
        }
        val target = FileOperationSupport.resolveToAnchor(path, anchor)
        if (target.isDirectory) {
            return TextToolResult.failure(code = "IS_DIRECTORY", message = "'$path' is a directory.")
        }

        val decision = preflight.evaluate(target.absolutePath, toolName = name)
        if (!decision.allowed) {
            return TextToolResult.failure(
                code = "COMMAND_BLOCKED",
                message = decision.reason.ifBlank { "Write blocked by execution rule." },
            )
        }
        preflight.ensurePathAccess(target.absolutePath)

        return try {
            FileOperationSupport.withFileLock(target) {
                FileOperationSupport.ensureFileOpActive()
                target.parentFile?.mkdirs()
                FileOperationSupport.ensureFileOpActive()
                target.writeText(content, Charsets.UTF_8)
                FileOperationSupport.ensureFileOpActive()
            }
            TextToolResult.success("Successfully wrote to $path")
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            TextToolResult.failure(
                code = "IO_ERROR",
                message = "Failed to write '$path': ${t.message ?: t::class.java.simpleName}",
            )
        }
    }

    private fun invalidJson(message: String?): TextToolResult = TextToolResult.failure(
        code = "INVALID_ARGUMENTS_JSON",
        message = "write arguments must be a JSON object with path and content fields. (${message ?: "Invalid JSON."})",
    )

    private companion object {
        const val SCHEMA = """
{
  "type": "object",
  "properties": {
    "path": { "type": "string", "description": "Path to the file to write (relative or absolute)" },
    "content": { "type": "string", "description": "Content to write to the file" },
    "ui_intent": { "type": "string" }
  },
  "required": ["path", "content"]
}
        """
    }
}
