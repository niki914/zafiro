package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.zafiro.business.files.FileProbe
import com.niki914.zafiro.business.files.FileReachability
import com.niki914.zafiro.chat.agentic.ToolExecutionPreflight
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.TextResultBuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.TextToolResult
import com.niki914.zafiro.util.ToolOutputTruncator
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

class EditFileBuiltin(
    var anchorDir: File? = FileOperationSupport.defaultAnchorDir(),
    private val preflight: ToolExecutionPreflight = ToolExecutionPreflight(),
) : TextResultBuiltinTool() {

    override val name: String = "edit"

    override val description: String =
        "Edit a single file using exact text replacement, including multiple disjoint edits in one call.\n\n" +
            "Use edit for targeted changes. Batch changes to one file in a single call. " +
            "Every edits[].oldText must exactly and uniquely match the original file (matched against the original, not incrementally) " +
            "and must not overlap with any other edits[].oldText in the same call. Keep matches short and non-overlapping; merge nearby " +
            "changes into one edit instead of emitting overlapping edits, and do not include large unchanged regions just to connect distant changes.\n\n" +
            "Path may be absolute or relative. Relative paths resolve against the app files directory; prefer absolute paths for external storage."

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
        val edits = parseEdits(obj) ?: return TextToolResult.failure(
            code = "INVALID_EDITS",
            message = "Field 'edits' must contain at least one {oldText, newText} replacement. " +
                "Send edits as an array of objects with exact oldText and newText strings.",
        )

        val anchor = anchorDir ?: FileOperationSupport.defaultAnchorDir()?.also { anchorDir = it }
        if (!File(path).isAbsolute && anchor == null) {
            return TextToolResult.failure(
                code = "CONTEXT_UNAVAILABLE",
                message = "edit is not available because the app files directory is unavailable.",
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
                message = decision.reason.ifBlank { "Edit blocked by execution rule." },
            )
        }
        preflight.ensurePathAccess(target.absolutePath)

        return try {
            FileOperationSupport.withFileLock(target) {
                FileOperationSupport.ensureFileOpActive()
                if (!target.exists()) {
                    val probed = FileProbe.probe(target.absolutePath)
                    return@withFileLock TextToolResult.failure(
                        code = "FILE_NOT_FOUND",
                        message = if (probed == FileReachability.PermissionDenied) {
                            "Could not edit file: $path. The file exists but is not accessible, or its parent directory is not accessible."
                        } else {
                            "Could not edit file: $path. File does not exist."
                        },
                    )
                }
                val snapshot = FileOperationSupport.snapshot(target)
                val rawText = try {
                    FileOperationSupport.readTextStrict(target)
                } catch (e: FileOperationSupport.BinaryFileException) {
                    return@withFileLock TextToolResult.failure(
                        code = "BINARY_FILE",
                        message = "Could not edit file: $path. The file is not valid UTF-8 text.",
                    )
                }
                FileOperationSupport.ensureFileOpActive()

                val hasBom = rawText.startsWith('\uFEFF')
                val body = if (hasBom) rawText.removePrefix("\uFEFF") else rawText
                val normalized = EditEngine.normalizeToLF(body)
                val applied = try {
                    EditEngine.apply(normalized, edits, path)
                } catch (e: EditEngine.EditFailure) {
                    return@withFileLock TextToolResult.failure(code = e.code, message = e.message ?: e.code)
                }

                // WHY: diff 在写入前生成，算不出来不能留下已改一半的文件。
                val diff = EditEngine.displayDiff(applied)
                val truncatedDiff = ToolOutputTruncator.truncateHead(diff)
                val diffText = if (truncatedDiff.truncated) {
                    truncatedDiff.content + "\n... [diff truncated]"
                } else {
                    diff
                }

                FileOperationSupport.ensureFileOpActive()
                if (!FileOperationSupport.snapshotUnchanged(target, snapshot)) {
                    return@withFileLock TextToolResult.failure(
                        code = "CONCURRENT_MODIFICATION",
                        message = "Could not edit file: $path. The file was modified externally while editing; read it again and retry.",
                    )
                }
                FileOperationSupport.ensureFileOpActive()
                target.writeText(
                    if (hasBom) "\uFEFF${applied.newContent}" else applied.newContent,
                    Charsets.UTF_8,
                )
                FileOperationSupport.ensureFileOpActive()

                TextToolResult.success(
                    "Successfully replaced ${edits.size} block(s) in $path.\n\n$diffText"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            TextToolResult.failure(
                code = "IO_ERROR",
                message = "Failed to edit '$path': ${t.message ?: t::class.java.simpleName}",
            )
        }
    }

    // WHY: 容忍模型畸形发送（edits 发成 JSON 字符串/单个对象、旧式顶层 oldText+newText），同 Pi prepareArguments。
    private fun parseEdits(obj: JsonObject): List<EditEngine.Edit>? {
        val result = mutableListOf<EditEngine.Edit>()

        fun addFromElement(element: JsonElement): Boolean {
            val item = element as? JsonObject ?: return false
            val oldText = item.stringField("oldText") ?: return false
            val newText = item.stringField("newText") ?: return false
            result += EditEngine.Edit(oldText, newText)
            return true
        }

        fun addFromParsed(parsed: JsonElement): Boolean = when (parsed) {
            is JsonArray -> parsed.all { addFromElement(it) }
            is JsonObject -> addFromElement(parsed)
            else -> false
        }

        when (val editsElement = obj["edits"]) {
            null -> Unit
            is JsonArray -> if (!addFromParsed(editsElement)) return null
            is JsonObject -> if (!addFromElement(editsElement)) return null
            is JsonPrimitive -> {
                if (!editsElement.isString) return null
                val parsed = try {
                    Json.parseToJsonElement(editsElement.content)
                } catch (e: SerializationException) {
                    return null
                } catch (e: IllegalArgumentException) {
                    return null
                }
                if (!addFromParsed(parsed)) return null
            }
            else -> return null
        }

        val legacyOldText = obj.stringField("oldText")
        val legacyNewText = obj.stringField("newText")
        if (legacyOldText != null || legacyNewText != null) {
            if (legacyOldText == null || legacyNewText == null) return null
            result += EditEngine.Edit(legacyOldText, legacyNewText)
        }

        return result.ifEmpty { null }
    }

    private fun invalidJson(message: String?): TextToolResult = TextToolResult.failure(
        code = "INVALID_ARGUMENTS_JSON",
        message = "edit arguments must be a JSON object with path and edits fields. (${message ?: "Invalid JSON."})",
    )

    private companion object {
        const val SCHEMA = """
{
  "type": "object",
  "properties": {
    "path": { "type": "string", "description": "Path to the file to edit (relative or absolute)" },
    "edits": {
      "type": "array",
      "description": "One or more targeted replacements. Each edit is matched against the original file, not incrementally. Do not include overlapping or nested edits.",
      "items": {
        "type": "object",
        "properties": {
          "oldText": { "type": "string", "description": "Exact text for one targeted replacement. It must be unique in the original file and must not overlap with any other edits[].oldText in the same call." },
          "newText": { "type": "string", "description": "Replacement text for this targeted edit." }
        },
        "required": ["oldText", "newText"]
      }
    },
    "ui_intent": { "type": "string" }
  },
  "required": ["path", "edits"]
}
        """
    }
}
