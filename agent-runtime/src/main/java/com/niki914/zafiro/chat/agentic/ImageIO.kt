package com.niki914.zafiro.chat.agentic

import com.niki914.okia.ImageLoader
import com.niki914.xposed.api.util.ContextProvider
import com.niki914.zafiro.chat.agentic.buildin.BuiltinToolResult
import com.niki914.zafiro.chat.agentic.image.ImageCodec
import com.niki914.zafiro.chat.agentic.image.ImageFormat
import com.niki914.zafiro.chat.agentic.image.IngestError
import com.niki914.zafiro.chat.agentic.image.IngestResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

// WHY: caps reads at 12MB (ImageFormat.MAX_IMAGE_BYTES) as defense-in-depth for legacy paths.
class AndroidImageLoader(
    private val maxBytes: Int = ImageFormat.MAX_IMAGE_BYTES,
) : ImageLoader {
    override suspend fun load(path: String): ByteArray? = withContext(Dispatchers.IO) {
        try {
            val file = File(path)
            if (!file.exists() || !file.isFile) return@withContext null
            if (file.length() > maxBytes.toLong()) return@withContext null
            file.readBytes()
        } catch (e: Exception) {
            null
        }
    }
}

// WHY: ImageCodec always outputs image/jpeg, so mimeType is omitted here.
data class IngestedImage(val path: String)

internal object SharedImageCodec {
    @Volatile
    private var codec: ImageCodec? = null

    suspend fun get(): ImageCodec? {
        codec?.let { return it }
        val context = try {
            ContextProvider.await().applicationContext
        } catch (e: Exception) {
            return null
        } ?: return null
        return ImageCodec(context).also { codec = it }
    }

    internal fun clearForTest() {
        codec = null
    }
}

internal fun IngestResult.Ok.toImageToolResult(message: String): BuiltinToolResult =
    BuiltinToolResult.success(
        message = message,
        data = JsonObject(
            mapOf(
                "image" to JsonObject(
                    mapOf(
                        "path" to JsonPrimitive(image.path),
                        "mime_type" to JsonPrimitive(image.mimeType),
                        "width" to JsonPrimitive(image.width),
                        "height" to JsonPrimitive(image.height),
                        "bytes" to JsonPrimitive(image.bytes),
                    )
                )
            )
        )
    )

internal fun IngestError.toToolError(): Pair<String, String> = when (this) {
    IngestError.FileNotFound -> "FILE_NOT_FOUND" to "Image file not found or is not a readable file."
    IngestError.EmptyContent -> "EMPTY_CONTENT" to "Image file is empty."
    is IngestError.TooLarge -> "IMAGE_TOO_LARGE" to "Image exceeds size limit (${bytes / 1024 / 1024}MB)."
    IngestError.UnsupportedFormat -> "UNSUPPORTED_FORMAT" to "Image format is not supported."
    is IngestError.DecodeFailed -> "DECODE_FAILED" to "Failed to decode image: ${cause?.message ?: "unknown"}"
    is IngestError.IoFailed -> "IO_FAILED" to "Failed to read image: ${cause?.message ?: "unknown"}"
    is IngestError.SvgRenderFailed -> "SVG_RENDER_FAILED" to "Failed to render SVG: ${cause?.message ?: "unknown"}"
}
