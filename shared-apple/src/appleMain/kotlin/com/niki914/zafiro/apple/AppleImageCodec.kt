package com.niki914.zafiro.apple

import com.niki914.zafiro.chat.ImageFileIngestFailure
import com.niki914.zafiro.chat.ImageFileIngestResult
import com.niki914.zafiro.chat.StoredImageFile
import com.niki914.zafiro.chat.agentic.IngestedImage
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.Foundation.NSData
import platform.Foundation.NSDataBase64DecodingIgnoreUnknownCharacters
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import kotlin.math.max
import kotlin.math.sqrt

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class AppleImageCodec(
    private val imageCacheDir: String,
) {
    suspend fun ingestUserImage(uriString: String): IngestedImage? = withContext(Dispatchers.IO) {
        val path = resolveLocalPath(uriString) ?: return@withContext null
        val bytes = readBoundedFileBytes(path) ?: return@withContext null
        val stored = persistNormalizedJpegDetailed(bytes) as? ImageFileIngestResult.Success
            ?: return@withContext null
        IngestedImage(path = stored.image.path)
    }

    suspend fun ingestImageFile(path: String): ImageFileIngestResult = withContext(Dispatchers.IO) {
        val resolved = resolveLocalPath(path)
            ?: return@withContext ImageFileIngestResult.Failure(ImageFileIngestFailure.FILE_NOT_FOUND)
        val bytes = when (val read = readFileBytesDetailed(resolved)) {
            is FileReadResult.Ok -> read.bytes
            is FileReadResult.Err -> return@withContext read.failure
        }
        persistNormalizedJpegDetailed(bytes)
    }

    suspend fun saveImageBase64(raw: String): String? = withContext(Dispatchers.IO) {
        val stripped = stripDataUrlPrefix(raw)
        if (stripped.isBlank()) return@withContext null
        val bytes = autoreleasepool {
            val decoded = NSData.create(
                base64EncodedString = stripped,
                options = NSDataBase64DecodingIgnoreUnknownCharacters,
            ) ?: return@autoreleasepool null
            decoded.toByteArrayBounded(MAX_IMAGE_BYTES)
        } ?: return@withContext null
        saveImageBytes(bytes, "image/jpeg")
    }

    suspend fun saveImageBytes(
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): String? = withContext(Dispatchers.IO) {
        (persistNormalizedJpegDetailed(bytes) as? ImageFileIngestResult.Success)?.image?.path
    }

    suspend fun loadImage(path: String): ByteArray? = withContext(Dispatchers.IO) {
        val resolved = resolveLocalPath(path) ?: return@withContext null
        readBoundedFileBytes(resolved)
    }

    private fun resolveLocalPath(uriOrPath: String): String? {
        val trimmed = uriOrPath.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("file://", ignoreCase = true)) {
            val url = NSURL.URLWithString(trimmed)
                ?: NSURL.fileURLWithPath(trimmed.drop("file://".length))
            url.path?.takeIf(String::isNotBlank)
        } else if (trimmed.contains("://")) {
            null
        } else {
            trimmed
        }
    }

    private fun readBoundedFileBytes(path: String): ByteArray? =
        (readFileBytesDetailed(path) as? FileReadResult.Ok)?.bytes

    private fun readFileBytesDetailed(path: String): FileReadResult = autoreleasepool {
        val fileManager = NSFileManager.defaultManager
        val attrs = fileManager.attributesOfItemAtPath(path, null)
            ?: return@autoreleasepool FileReadResult.Err(
                ImageFileIngestResult.Failure(ImageFileIngestFailure.FILE_NOT_FOUND)
            )
        val fileType = attrs[NSFileType] as? String
        if (fileType != null && fileType != NSFileTypeRegular) {
            return@autoreleasepool FileReadResult.Err(
                ImageFileIngestResult.Failure(ImageFileIngestFailure.FILE_NOT_FOUND)
            )
        }
        val fileSize = (attrs[NSFileSize] as? NSNumber)?.longLongValue
            ?: return@autoreleasepool FileReadResult.Err(
                ImageFileIngestResult.Failure(ImageFileIngestFailure.IO_FAILED, "Missing file size")
            )
        if (fileSize <= 0L) {
            return@autoreleasepool FileReadResult.Err(
                ImageFileIngestResult.Failure(ImageFileIngestFailure.EMPTY_CONTENT)
            )
        }
        if (fileSize > MAX_IMAGE_BYTES.toLong()) {
            return@autoreleasepool FileReadResult.Err(
                ImageFileIngestResult.Failure(
                    ImageFileIngestFailure.IMAGE_TOO_LARGE,
                    "Image exceeds size limit (${fileSize / 1024 / 1024}MB).",
                )
            )
        }
        val data = NSData.dataWithContentsOfFile(path)
            ?: return@autoreleasepool FileReadResult.Err(
                ImageFileIngestResult.Failure(ImageFileIngestFailure.IO_FAILED, "Unable to read file")
            )
        val bytes = data.toByteArrayBounded(MAX_IMAGE_BYTES)
            ?: return@autoreleasepool FileReadResult.Err(
                ImageFileIngestResult.Failure(ImageFileIngestFailure.IO_FAILED, "Unable to read bytes")
            )
        FileReadResult.Ok(bytes)
    }

    private fun persistNormalizedJpegDetailed(bytes: ByteArray): ImageFileIngestResult {
        if (bytes.isEmpty()) {
            return ImageFileIngestResult.Failure(ImageFileIngestFailure.EMPTY_CONTENT)
        }
        if (bytes.size > MAX_IMAGE_BYTES) {
            return ImageFileIngestResult.Failure(
                ImageFileIngestFailure.IMAGE_TOO_LARGE,
                "Image exceeds size limit (${bytes.size / 1024 / 1024}MB).",
            )
        }
        if (!hasImageMagic(bytes)) {
            return ImageFileIngestResult.Failure(ImageFileIngestFailure.UNSUPPORTED_FORMAT)
        }
        return autoreleasepool {
            val transcoded = AppleImageTranscoder.transcodeToNormalizedJpeg(bytes)
                ?: return@autoreleasepool ImageFileIngestResult.Failure(
                    ImageFileIngestFailure.DECODE_FAILED,
                    "unknown",
                )
            val hash = sha256HexPrefix(transcoded.bytes, HASH_PREFIX_LENGTH)
            val normalizedDir = imageCacheDir.trimEnd('/')
            val fileManager = NSFileManager.defaultManager
            fileManager.createDirectoryAtPath(normalizedDir, true, null, null)
            val targetPath = "$normalizedDir/$hash.jpg"
            if (!fileManager.fileExistsAtPath(targetPath)) {
                val nsData = transcoded.bytes.toNSData()
                    ?: return@autoreleasepool ImageFileIngestResult.Failure(
                        ImageFileIngestFailure.IO_FAILED,
                        "Unable to encode image data",
                    )
                if (!nsData.writeToFile(targetPath, atomically = true)) {
                    return@autoreleasepool ImageFileIngestResult.Failure(
                        ImageFileIngestFailure.IO_FAILED,
                        "Failed to write image cache",
                    )
                }
            }
            ImageFileIngestResult.Success(
                StoredImageFile(
                    path = targetPath,
                    mimeType = "image/jpeg",
                    width = transcoded.width,
                    height = transcoded.height,
                    bytes = transcoded.bytes.size.toLong(),
                )
            )
        }
    }

    private sealed interface FileReadResult {
        data class Ok(val bytes: ByteArray) : FileReadResult
        data class Err(val failure: ImageFileIngestResult.Failure) : FileReadResult
    }

    private fun sha256HexPrefix(bytes: ByteArray, chars: Int): String {
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        bytes.usePinned { src ->
            digest.usePinned { dst ->
                CC_SHA256(src.addressOf(0), bytes.size.convert(), dst.addressOf(0))
            }
        }
        val sb = StringBuilder(chars)
        var i = 0
        while (sb.length < chars && i < digest.size) {
            val value = digest[i].toInt()
            sb.append(HEX_DIGITS[(value ushr 4) and 0x0F])
            if (sb.length < chars) {
                sb.append(HEX_DIGITS[value and 0x0F])
            }
            i++
        }
        return sb.toString()
    }

    internal companion object {
        const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
        const val MAX_LONG_EDGE = 1600
        const val MAX_PIXELS = 1_500_000L
        const val JPEG_QUALITY = 0.80
        private const val HASH_PREFIX_LENGTH = 8
        private const val HEX_DIGITS = "0123456789abcdef"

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
                val brand = buildString(4) {
                    for (i in 8..11) append(bytes[i].toInt().and(0xFF).toChar())
                }
                if (brand in HEIF_AVIF_BRANDS) return true
            }
            return false
        }

        private val HEIF_AVIF_BRANDS = setOf(
            "heic",
            "heix",
            "hevc",
            "hevx",
            "mif1",
            "msf1",
            "avif",
            "avis",
        )

        fun stripDataUrlPrefix(value: String): String {
            val trimmed = value.trim()
            if (!trimmed.startsWith("data:", ignoreCase = true)) return value
            val comma = trimmed.indexOf(',')
            if (comma <= 0) return value
            val header = trimmed.substring(0, comma)
            if (!header.endsWith(";base64", ignoreCase = true)) return value
            return trimmed.substring(comma + 1)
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
    }
}
