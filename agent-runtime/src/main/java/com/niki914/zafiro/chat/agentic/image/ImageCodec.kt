package com.niki914.zafiro.chat.agentic.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.hashsequence.coilresvg.SvgRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

internal class ImageCodec(private val context: Context) {

    private val imagesDir: File
        get() = File(context.filesDir, "image_cache").apply {
            if (!exists()) mkdirs()
        }

    suspend fun ingestFile(path: String): IngestResult = withContext(Dispatchers.IO) {
        val file = File(path)
        if (!file.exists() || !file.isFile) return@withContext IngestResult.Err(IngestError.FileNotFound)
        if (file.length() == 0L) return@withContext IngestResult.Err(IngestError.EmptyContent)
        if (file.length() > ImageFormat.MAX_IMAGE_BYTES.toLong()) {
            return@withContext IngestResult.Err(
                IngestError.TooLarge(file.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            )
        }
        try {
            val bytes = file.readBytes()
            ingestBytes(bytes, ImageFormat.normalizeMime(mimeForExtension(file.extension)))
        } catch (e: Exception) {
            IngestResult.Err(IngestError.IoFailed(e))
        }
    }

    suspend fun ingestUri(uri: Uri): IngestResult = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            val mimeHint =
                resolver.getType(uri)?.let { ImageFormat.normalizeMime(it) } ?: "image/jpeg"
            val read = readBytesFromUri(uri)
            val bytes = when {
                read.tooLarge -> return@withContext IngestResult.Err(
                    IngestError.TooLarge(ImageFormat.MAX_IMAGE_BYTES)
                )

                read.bytes == null -> return@withContext IngestResult.Err(IngestError.FileNotFound)
                else -> read.bytes
            }
            if (bytes.isEmpty()) return@withContext IngestResult.Err(IngestError.EmptyContent)
            ingestBytes(bytes, mimeHint)
        } catch (e: Exception) {
            IngestResult.Err(IngestError.IoFailed(e))
        }
    }

    suspend fun ingestBase64(raw: String): IngestResult = withContext(Dispatchers.IO) {
        val encoded = ImageFormat.stripDataUrlPrefix(raw)
        val mimeHint =
            ImageFormat.extractMimeFromDataUrl(raw)?.let { ImageFormat.normalizeMime(it) }
                ?: "image/jpeg"
        val bytes = try {
            Base64.decode(encoded, Base64.DEFAULT)
        } catch (e: Exception) {
            return@withContext IngestResult.Err(IngestError.DecodeFailed(e))
        }
        if (bytes.isEmpty()) return@withContext IngestResult.Err(IngestError.EmptyContent)
        ingestBytes(bytes, mimeHint)
    }

    fun ingestBytes(bytes: ByteArray, mimeHint: String): IngestResult {
        if (bytes.size > ImageFormat.MAX_IMAGE_BYTES) {
            return IngestResult.Err(IngestError.TooLarge(bytes.size))
        }

        if (mimeHint == "image/svg+xml") return ingestSvg(bytes)
        if (!ImageFormat.hasImageMagic(bytes)) {
            return IngestResult.Err(IngestError.UnsupportedFormat)
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val srcWidth = bounds.outWidth
        val srcHeight = bounds.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) return IngestResult.Err(IngestError.DecodeFailed(null))

        val mime =
            bounds.outMimeType?.takeIf { it.isNotBlank() }?.let { ImageFormat.normalizeMime(it) }
                ?: mimeHint

        val (targetW, targetH) = ImageFormat.targetSize(srcWidth, srcHeight)
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = ImageFormat.sampleSize(srcWidth, srcHeight, targetW, targetH)
        }

        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: return IngestResult.Err(IngestError.DecodeFailed(null))

        // WHY: single work reference ensures intermediate bitmaps are recycled on any exception.
        var work: Bitmap = decoded
        var result: IngestResult
        try {
            if (work.width != targetW || work.height != targetH) {
                val scaled = Bitmap.createScaledBitmap(work, targetW, targetH, true)
                if (scaled !== work) work.recycle()
                work = scaled
            }

            // WHY: flatten alpha onto white before JPEG encoding because JPEG lacks alpha and defaults to black.
            if (work.hasAlpha()) {
                val flattened =
                    Bitmap.createBitmap(work.width, work.height, Bitmap.Config.ARGB_8888)
                        .also { out ->
                            Canvas(out).apply {
                                drawColor(Color.WHITE)
                                drawBitmap(work, 0f, 0f, null)
                            }
                        }
                work.recycle()
                work = flattened
            }
            val outBytes = ByteArrayOutputStream(
                minOf(
                    work.width * work.height / 4,
                    2 * 1024 * 1024
                ).coerceAtLeast(32 * 1024)
            ).use { bos ->
                work.compress(Bitmap.CompressFormat.JPEG, 80, bos)
                bos.toByteArray()
            }

            result = IngestResult.Ok(persistJpeg(outBytes, targetW, targetH))
        } catch (e: Exception) {
            result = IngestResult.Err(IngestError.DecodeFailed(e))
        } finally {
            if (!work.isRecycled) work.recycle()
        }
        return result
    }

    // WHY: derives missing explicit SVG dimensions from viewBox aspect ratio to avoid square distortion.
    private fun ingestSvg(raw: ByteArray): IngestResult {
        return try {
            SvgRenderer.fromData(raw).use { renderer ->
                val size = renderer.getSize()
                val aspect = if (size.height > 0f) size.width / size.height else 1f
                val srcW = size.width.takeIf { it > 0f }
                    ?: (if (aspect >= 1f) ImageFormat.MAX_LONG_EDGE.toFloat() else ImageFormat.MAX_LONG_EDGE * aspect)
                val srcH = size.height.takeIf { it > 0f }
                    ?: (if (aspect >= 1f) ImageFormat.MAX_LONG_EDGE / aspect else ImageFormat.MAX_LONG_EDGE.toFloat())
                val (targetW, targetH) = ImageFormat.targetSize(srcW.toInt(), srcH.toInt())

                val rendered = renderer.render(targetW.toUInt(), targetH.toUInt())
                val bitmap = rgbaToBitmap(rendered.pixels, targetW, targetH)
                try {
                    val outBytes = ByteArrayOutputStream(targetW * targetH / 4).use { bos ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, bos)
                        bos.toByteArray()
                    }
                    IngestResult.Ok(persistJpeg(outBytes, targetW, targetH))
                } finally {
                    bitmap.recycle()
                }
            }
        } catch (e: Exception) {
            IngestResult.Err(IngestError.SvgRenderFailed(e))
        }
    }

    // WHY: resvg emits non-premultiplied RGBA bytes, requiring isPremultiplied = false during setPixels.
    private fun rgbaToBitmap(rgba: ByteArray, width: Int, height: Int): Bitmap {
        val pixels = IntArray(width * height)
        for (i in pixels.indices) {
            val base = i * 4
            val r = rgba[base].toInt() and 0xFF
            val g = rgba[base + 1].toInt() and 0xFF
            val b = rgba[base + 2].toInt() and 0xFF
            val a = rgba[base + 3].toInt() and 0xFF
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.isPremultiplied = false
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
        bitmap.isPremultiplied = true
        return bitmap
    }

    // WHY: uses 8-char SHA-256 prefix for content-addressed dedup across forks while keeping cache filenames short.
    private fun persistJpeg(bytes: ByteArray, width: Int, height: Int): StoredImage {
        val hash = sha256(bytes).take(8)
        val file = File(imagesDir, "$hash.jpg")
        if (!file.exists()) {
            val tmp = File(imagesDir, "$hash.tmp")
            FileOutputStream(tmp).use { it.write(bytes) }
            if (!tmp.renameTo(file)) {
                file.writeBytes(bytes)
                tmp.delete()
            }
        }
        return StoredImage(file.absolutePath, "image/jpeg", width, height, bytes.size)
    }

    private class UriReadResult(val bytes: ByteArray?, val tooLarge: Boolean = false) {
        fun hasContent(): Boolean = bytes != null && bytes.isNotEmpty()
    }

    private fun readBytesFromUri(uri: Uri): UriReadResult {
        val resolver = context.contentResolver
        resolver.openInputStream(uri)?.use { input ->
            val read = input.readBytesLimited()
            if (read.tooLarge) return UriReadResult(null, tooLarge = true)
            if (read.hasContent()) return read
        }
        // WHY: fallback to openFileDescriptor because some ROMs fail openInputStream on content URIs.
        resolver.openFileDescriptor(uri, "r")?.use { pfd ->
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                val read = input.readBytesLimited()
                if (read.tooLarge) return UriReadResult(null, tooLarge = true)
                if (read.hasContent()) return read
            }
        }
        return UriReadResult(null)
    }

    private fun InputStream.readBytesLimited(): UriReadResult {
        return try {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = read(buffer)
                if (read < 0) break
                total += read
                if (total > ImageFormat.MAX_IMAGE_BYTES) return UriReadResult(null, tooLarge = true)
                output.write(buffer, 0, read)
            }
            UriReadResult(output.toByteArray())
        } catch (e: Exception) {
            UriReadResult(null)
        }
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun mimeForExtension(ext: String): String = when (ext.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "heic", "heif" -> "image/heic"
        "avif" -> "image/avif"
        else -> "image/jpeg"
    }
}

internal data class StoredImage(
    val path: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val bytes: Int,
)

internal sealed interface IngestResult {
    data class Ok(val image: StoredImage) : IngestResult
    data class Err(val error: IngestError) : IngestResult
}
