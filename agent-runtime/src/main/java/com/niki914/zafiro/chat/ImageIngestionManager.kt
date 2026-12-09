package com.niki914.zafiro.chat

import android.net.Uri
import com.niki914.okia.ImageSaver
import com.niki914.xposed.api.util.ContextProvider
import com.niki914.zafiro.chat.agentic.AndroidImageLoader
import com.niki914.zafiro.chat.agentic.IngestedImage
import com.niki914.zafiro.chat.agentic.image.ImageCodec
import com.niki914.zafiro.chat.agentic.image.IngestResult
import com.niki914.zafiro.util.ToolOutputTruncator
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

internal class ImageIngestionManager {

    val imageLoader: AndroidImageLoader? = try {
        AndroidImageLoader()
    } catch (e: Exception) {
        null
    }

    private var imageCodec: ImageCodec? = null

    private suspend fun ensureImageCodec(): ImageCodec? {
        imageCodec?.let { return it }
        return withTimeoutOrNull(2_000) { ContextProvider.await().applicationContext }?.let {
            ImageCodec(it).also { codec -> imageCodec = codec }
        }
    }

    suspend fun sandboxPaths(): Set<String> {
        val context = try {
            withTimeoutOrNull(2_000) { ContextProvider.await().applicationContext }
        } catch (e: Exception) {
            null
        } ?: return emptySet()
        return setOf(
            File(context.filesDir, "image_cache").absolutePath,
            File(context.filesDir, "downloads").absolutePath,
            File(context.filesDir, ToolOutputTruncator.EXPORT_DIR_NAME).absolutePath,
        )
    }

    suspend fun ensureImageSaver(): ImageSaver? {
        val codec = ensureImageCodec() ?: return null
        return ImageSaver { base64 ->
            when (val result = codec.ingestBase64(base64)) {
                is IngestResult.Ok -> result.image.path
                is IngestResult.Err -> null
            }
        }
    }

    suspend fun ingestUserImage(uriString: String): IngestedImage? {
        val codec = ensureImageCodec() ?: return null
        val result = codec.ingestUri(Uri.parse(uriString))
        return when (result) {
            is IngestResult.Ok -> IngestedImage(result.image.path)
            is IngestResult.Err -> null
        }
    }
}
