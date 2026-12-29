package com.niki914.zafiro.chat.agentic.buildin.impl

import com.niki914.zafiro.chat.ImageFileIngestFailure
import com.niki914.zafiro.chat.ImageFileIngestResult
import com.niki914.zafiro.chat.agentic.buildin.BuiltinTool
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolRequest
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.chat.currentRuntimePlatformHooks
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

class ViewImageBuiltin : BuiltinTool() {
    override val name: String = "view_image"
    override val description: String = """
Read an image file from disk so the model can see it.
Use when you need to view an image that the user shared, downloaded from the web, or saved by a tool.
Accepts an absolute file path (e.g. a path returned by py_download_file). Paths inside app private storage (see Environment) are always readable; external paths may fail without storage permission.
Returns the normalized file path if the image was ingested successfully, or an error code if it was deleted, unreadable, too large, or in an unsupported format.
    """.trimIndent()
    override val defaultEnabled: Boolean = true
    override val inputSchemaJson: String? = SCHEMA

    override suspend fun invoke(request: BuiltinToolRequest): BuiltinToolResult {
        val args = request.argumentsJson
        val path = try {
            val obj = Json.parseToJsonElement(args).jsonObject
            (obj["path"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        } catch (e: Exception) {
            return BuiltinToolResult.failure(
                code = "INVALID_ARGUMENTS",
                message = "Failed to parse arguments: ${e.message}",
            )
        }

        if (path.isBlank()) {
            return BuiltinToolResult.failure(
                code = "MISSING_PATH",
                message = "Field 'path' is required and must be a non-empty string.",
            )
        }

        val result = currentRuntimePlatformHooks().ingestImageFile(path)
            ?: return BuiltinToolResult.failure(
                code = "CODEC_UNAVAILABLE",
                message = "Image codec is not available.",
                hint = "Application context is not initialized yet. Retry later.",
            )

        return when (result) {
            is ImageFileIngestResult.Success -> BuiltinToolResult.success(
                message = "Image ingested: ${result.image.path}",
                data = JsonObject(
                    mapOf(
                        "image" to JsonObject(
                            mapOf(
                                "path" to JsonPrimitive(result.image.path),
                                "mime_type" to JsonPrimitive(result.image.mimeType),
                                "width" to JsonPrimitive(result.image.width),
                                "height" to JsonPrimitive(result.image.height),
                                "bytes" to JsonPrimitive(result.image.bytes),
                            )
                        )
                    )
                ),
            )

            is ImageFileIngestResult.Failure -> failureResult(result)
        }
    }

    private fun failureResult(result: ImageFileIngestResult.Failure): BuiltinToolResult {
        val (code, message, hint) = when (result.reason) {
            ImageFileIngestFailure.FILE_NOT_FOUND -> Triple(
                "FILE_NOT_FOUND",
                "Image file not found or is not a readable file.",
                "The file may have been deleted. If the path is outside app private " +
                    "storage (e.g. /sdcard), reading it may require storage permission " +
                    "the app does not have - copy the file into app private storage " +
                    "first (e.g. with a root shell), or ask the user to grant storage " +
                    "permission, or download it again into a private directory.",
            )

            ImageFileIngestFailure.EMPTY_CONTENT -> Triple(
                "EMPTY_CONTENT",
                "Image file is empty.",
                "The file is empty. Check the source and re-download it.",
            )

            ImageFileIngestFailure.IMAGE_TOO_LARGE -> Triple(
                "IMAGE_TOO_LARGE",
                result.detail.ifBlank { "Image exceeds size limit." },
                "Try a smaller image or compress it first.",
            )

            ImageFileIngestFailure.UNSUPPORTED_FORMAT -> Triple(
                "UNSUPPORTED_FORMAT",
                "Image format is not supported.",
                "Convert the image to JPEG or PNG first.",
            )

            ImageFileIngestFailure.DECODE_FAILED -> Triple(
                "DECODE_FAILED",
                "Failed to decode image: ${result.detail.ifBlank { "unknown" }}",
                "The file exists but is not a decodable image. Verify the file is complete and is an actual image.",
            )

            ImageFileIngestFailure.IO_FAILED -> Triple(
                "IO_FAILED",
                "Failed to read image: ${result.detail.ifBlank { "unknown" }}",
                "The file could not be read. Check permissions and retry.",
            )
        }
        return BuiltinToolResult.failure(code = code, message = message, hint = hint)
    }

    companion object {
        private val SCHEMA = """
{
  "type": "object",
  "properties": {
    "path": {
      "type": "string",
      "description": "Absolute path to the image file (e.g. a path returned by py_download_file)."
    }
  },
  "required": ["path"]
}
        """.trimIndent()
    }
}
