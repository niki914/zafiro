package com.niki914.zafiro.chat.agentic.image

import com.niki914.zafiro.chat.agentic.image.ImageFormat.MAX_LONG_EDGE
import com.niki914.zafiro.chat.agentic.image.ImageFormat.MAX_PIXELS
import kotlin.math.max
import kotlin.math.sqrt

// WHY: pure JVM image format/dimension logic kept separate from Android Bitmap/IO for unit testing.
internal object ImageFormat {

    const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
    const val MAX_LONG_EDGE = 1600
    const val MAX_PIXELS = 1_500_000L

    fun hasImageMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return true
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) return true
        if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte()
        ) return true
        if (bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) return true
        if (bytes.size >= 12 &&
            bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
        ) {
            val brand = String(bytes, 8, 4, Charsets.US_ASCII)
            if (brand in setOf(
                    "heic",
                    "heix",
                    "hevc",
                    "hevx",
                    "mif1",
                    "msf1",
                    "avif",
                    "avis"
                )
            ) return true
        }
        return false
    }

    fun stripDataUrlPrefix(value: String): String {
        val trimmed = value.trim()
        if (!trimmed.startsWith("data:", ignoreCase = true)) return value
        val comma = trimmed.indexOf(',')
        if (comma <= 0) return value
        val header = trimmed.substring(0, comma)
        if (!header.endsWith(";base64", ignoreCase = true)) return value
        return trimmed.substring(comma + 1)
    }

    fun extractMimeFromDataUrl(value: String): String? {
        val trimmed = value.trim()
        if (!trimmed.startsWith("data:", ignoreCase = true)) return null
        val comma = trimmed.indexOf(',')
        val header = if (comma > 0) trimmed.substring(0, comma) else trimmed
        // WHY: slices constant 5-char "data:" prefix after ignoreCase check to handle mixed-case headers.
        val afterData = header.substring(5)
        return afterData.substringBefore(';').takeIf { it.startsWith("image/", ignoreCase = true) }
            ?.lowercase()
    }

    fun normalizeMime(mime: String): String {
        val base = mime.substringBefore(';').trim().lowercase()
        if (base.isEmpty() || base == "image/*") return "image/jpeg"
        if (!base.startsWith("image/")) return "image/jpeg"
        return base
    }

    fun targetSize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return width to height
        val longEdge = max(width, height)
        var scale = if (longEdge > MAX_LONG_EDGE) MAX_LONG_EDGE.toDouble() / longEdge else 1.0
        val scaledPixels = width.toDouble() * height * scale * scale
        if (scaledPixels > MAX_PIXELS) {
            scale *= sqrt(MAX_PIXELS / scaledPixels)
        }
        val w = (width * scale).toInt().coerceIn(1, width)
        val h = (height * scale).toInt().coerceIn(1, height)
        return w to h
    }

    fun sampleSize(width: Int, height: Int, targetWidth: Int, targetHeight: Int): Int {
        var sample = 1
        while (sample <= 64) {
            val next = sample * 2
            val nextWidth = width.toDouble() / next
            val nextHeight = height.toDouble() / next
            if (nextWidth < targetWidth * 0.9 || nextHeight < targetHeight * 0.9) break
            sample = next
        }
        return sample
    }
}

internal sealed interface IngestError {
    data object FileNotFound : IngestError
    data object EmptyContent : IngestError
    data class TooLarge(val bytes: Int) : IngestError
    data object UnsupportedFormat : IngestError
    data class DecodeFailed(val cause: Throwable?) : IngestError
    data class IoFailed(val cause: Throwable?) : IngestError
    data class SvgRenderFailed(val cause: Throwable?) : IngestError
}
