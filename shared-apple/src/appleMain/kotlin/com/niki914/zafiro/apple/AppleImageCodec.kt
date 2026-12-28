package com.niki914.zafiro.apple

import com.niki914.zafiro.chat.agentic.IngestedImage
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.autoreleasepool
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import platform.CoreCrypto.CC_SHA256
import platform.CoreCrypto.CC_SHA256_DIGEST_LENGTH
import platform.CoreFoundation.CFDataRef
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFGetTypeID
import platform.CoreFoundation.CFMutableDataRef
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberGetTypeID
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberDoubleType
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetInterpolationQuality
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGInterpolationHigh
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSDataBase64DecodingIgnoreUnknownCharacters
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSMutableData
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.ImageIO.CGImageDestinationAddImage
import platform.ImageIO.CGImageDestinationCreateWithData
import platform.ImageIO.CGImageDestinationFinalize
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.CGImageSourceRef
import platform.ImageIO.kCGImageDestinationLossyCompressionQuality
import platform.ImageIO.kCGImagePropertyOrientation
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceCreateThumbnailWithTransform
import platform.ImageIO.kCGImageSourceShouldCacheImmediately
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize
import platform.posix.memcpy
import kotlin.math.max
import kotlin.math.sqrt

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class AppleImageCodec(
    private val imageCacheDir: String,
) {
    suspend fun ingestUserImage(uriString: String): IngestedImage? = withContext(Dispatchers.IO) {
        val path = resolveLocalPath(uriString) ?: return@withContext null
        val bytes = readBoundedFileBytes(path) ?: return@withContext null
        val storedPath = persistNormalizedJpeg(bytes) ?: return@withContext null
        IngestedImage(path = storedPath)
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
        persistNormalizedJpeg(bytes)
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

    private fun readBoundedFileBytes(path: String): ByteArray? = autoreleasepool {
        val fileManager = NSFileManager.defaultManager
        val attrs = fileManager.attributesOfItemAtPath(path, null) ?: return@autoreleasepool null
        val fileType = attrs[NSFileType] as? String
        if (fileType != null && fileType != NSFileTypeRegular) return@autoreleasepool null
        val fileSize = (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: return@autoreleasepool null
        if (fileSize <= 0L || fileSize > MAX_IMAGE_BYTES.toLong()) return@autoreleasepool null
        val data = NSData.dataWithContentsOfFile(path) ?: return@autoreleasepool null
        data.toByteArrayBounded(MAX_IMAGE_BYTES)
    }

    private fun persistNormalizedJpeg(bytes: ByteArray): String? {
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
        if (!hasImageMagic(bytes)) return null
        return autoreleasepool {
            val jpegBytes = transcodeToNormalizedJpeg(bytes) ?: return@autoreleasepool null
            val hash = sha256HexPrefix(jpegBytes, HASH_PREFIX_LENGTH)
            val normalizedDir = imageCacheDir.trimEnd('/')
            val fileManager = NSFileManager.defaultManager
            fileManager.createDirectoryAtPath(normalizedDir, true, null, null)
            val targetPath = "$normalizedDir/$hash.jpg"
            if (!fileManager.fileExistsAtPath(targetPath)) {
                val nsData = jpegBytes.toNSData() ?: return@autoreleasepool null
                if (!nsData.writeToFile(targetPath, atomically = true)) {
                    return@autoreleasepool null
                }
            }
            targetPath
        }
    }

    private fun transcodeToNormalizedJpeg(bytes: ByteArray): ByteArray? {
        val cfData = bytes.toNSData()?.let { CFBridgingRetain(it) } ?: return null
        try {
            val source = CGImageSourceCreateWithData(
                @Suppress("UNCHECKED_CAST")
                (cfData as CFDataRef),
                null,
            ) ?: return null
            try {
                val maxPixelSize = computeMaxPixelSize(source) ?: return null
                val thumbnail = createThumbnail(source, maxPixelSize) ?: return null
                try {
                    val decodedW = CGImageGetWidth(thumbnail).toInt()
                    val decodedH = CGImageGetHeight(thumbnail).toInt()
                    if (decodedW <= 0 || decodedH <= 0) return null
                    val (outW, outH) = targetSize(decodedW, decodedH)

                    val flattened = flattenOntoWhite(thumbnail, outW, outH) ?: return null
                    try {
                        return encodeJpeg(flattened, JPEG_QUALITY)
                    } finally {
                        CGImageRelease(flattened)
                    }
                } finally {
                    CGImageRelease(thumbnail)
                }
            } finally {
                CFRelease(source)
            }
        } finally {
            CFRelease(cfData)
        }
    }

    private fun computeMaxPixelSize(source: CGImageSourceRef): Int? {
        val props = CGImageSourceCopyPropertiesAtIndex(source, 0u, null) ?: return MAX_LONG_EDGE
        try {
            val rawW = readIntProperty(props, kCGImagePropertyPixelWidth) ?: return null
            val rawH = readIntProperty(props, kCGImagePropertyPixelHeight) ?: return null
            if (rawW <= 0 || rawH <= 0) return null
            val orientation = readIntProperty(props, kCGImagePropertyOrientation) ?: 1
            val (displayW, displayH) = if (orientation in 5..8) rawH to rawW else rawW to rawH
            val (targetW, targetH) = targetSize(displayW, displayH)
            return max(targetW, targetH)
        } finally {
            CFRelease(props)
        }
    }

    private fun createThumbnail(source: CGImageSourceRef, maxPixelSize: Int): CGImageRef? = memScoped {
        // WHY: build CFDictionary directly because KMapAsNSDictionary misses CPointer-boxed CFStringRef keys.
        val sizeVar = alloc<IntVar>().apply { value = maxPixelSize }
        val cfMaxPixelSize = CFNumberCreate(kCFAllocatorDefault, kCFNumberIntType, sizeVar.ptr)
            ?: return@memScoped null
        try {
            withCFDictionary(
                arrayOf(
                    kCGImageSourceCreateThumbnailFromImageAlways to kCFBooleanTrue,
                    kCGImageSourceCreateThumbnailWithTransform to kCFBooleanTrue,
                    kCGImageSourceShouldCacheImmediately to kCFBooleanTrue,
                    kCGImageSourceThumbnailMaxPixelSize to cfMaxPixelSize,
                ),
            ) { options ->
                CGImageSourceCreateThumbnailAtIndex(source, 0u, options)
            }
        } finally {
            CFRelease(cfMaxPixelSize)
        }
    }

    private inline fun <T> withCFDictionary(
        entries: Array<Pair<COpaquePointer?, COpaquePointer?>>,
        block: (CFDictionaryRef) -> T,
    ): T? = memScoped {
        val keys = allocArray<COpaquePointerVar>(entries.size)
        val values = allocArray<COpaquePointerVar>(entries.size)
        for (i in entries.indices) {
            keys[i] = entries[i].first
            values[i] = entries[i].second
        }
        val dict = CFDictionaryCreate(
            kCFAllocatorDefault,
            keys,
            values,
            entries.size.convert(),
            kCFTypeDictionaryKeyCallBacks.ptr,
            kCFTypeDictionaryValueCallBacks.ptr,
        ) ?: return@memScoped null
        try {
            block(dict)
        } finally {
            CFRelease(dict)
        }
    }

    private fun readIntProperty(props: CFDictionaryRef, key: CFStringRef?): Int? {
        if (key == null) return null
        val valuePtr = CFDictionaryGetValue(props, key) ?: return null
        if (CFGetTypeID(valuePtr) != CFNumberGetTypeID()) return null
        @Suppress("UNCHECKED_CAST")
        val numberRef = valuePtr as CFNumberRef
        return memScoped {
            val out = alloc<IntVar>()
            if (CFNumberGetValue(numberRef, kCFNumberIntType, out.ptr)) out.value else null
        }
    }

    private fun flattenOntoWhite(image: CGImageRef, width: Int, height: Int): CGImageRef? {
        val colorSpace = CGColorSpaceCreateDeviceRGB() ?: return null
        try {
            val context = CGBitmapContextCreate(
                data = null,
                width = width.convert(),
                height = height.convert(),
                bitsPerComponent = 8u,
                bytesPerRow = (width * 4).convert(),
                space = colorSpace,
                bitmapInfo = CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value,
            ) ?: return null
            try {
                val rect = CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble())
                CGContextSetRGBFillColor(context, 1.0, 1.0, 1.0, 1.0)
                CGContextFillRect(context, rect)
                CGContextSetInterpolationQuality(context, kCGInterpolationHigh)
                CGContextDrawImage(context, rect, image)
                return CGBitmapContextCreateImage(context)
            } finally {
                CGContextRelease(context)
            }
        } finally {
            CGColorSpaceRelease(colorSpace)
        }
    }

    private fun encodeJpeg(image: CGImageRef, quality: Double): ByteArray? {
        val output = NSMutableData()
        val cfOutput = CFBridgingRetain(output) ?: return null
        try {
            val jpegType = CFStringCreateWithCString(null, JPEG_UTI, kCFStringEncodingUTF8)
                ?: return null
            try {
                @Suppress("UNCHECKED_CAST")
                val destination = CGImageDestinationCreateWithData(
                    cfOutput as CFMutableDataRef,
                    jpegType,
                    1u,
                    null,
                ) ?: return null
                try {
                    memScoped {
                        val qualityVar = alloc<DoubleVar>().apply { value = quality }
                        val cfQuality = CFNumberCreate(kCFAllocatorDefault, kCFNumberDoubleType, qualityVar.ptr)
                            ?: return null
                        try {
                            withCFDictionary(
                                arrayOf(kCGImageDestinationLossyCompressionQuality to cfQuality),
                            ) { options ->
                                CGImageDestinationAddImage(destination, image, options)
                            } ?: return null
                        } finally {
                            CFRelease(cfQuality)
                        }
                    }
                    if (!CGImageDestinationFinalize(destination)) return null
                } finally {
                    CFRelease(destination)
                }
            } finally {
                CFRelease(jpegType)
            }
            return output.toByteArrayBounded(Int.MAX_VALUE)
        } finally {
            CFRelease(cfOutput)
        }
    }

    private fun NSData.toByteArrayBounded(maxBytes: Int): ByteArray? {
        val sizeLong = length.toLong()
        if (sizeLong <= 0L || sizeLong > maxBytes.toLong()) return null
        val size = sizeLong.toInt()
        val src = bytes ?: return null
        val out = ByteArray(size)
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, length)
        }
        return out
    }

    private fun ByteArray.toNSData(): NSData? {
        if (isEmpty()) return null
        return usePinned { pinned ->
            NSData.create(
                bytes = pinned.addressOf(0),
                length = size.convert(),
            )
        }
    }

    private fun sha256HexPrefix(bytes: ByteArray, chars: Int): String {
        val digest = UByteArray(CC_SHA256_DIGEST_LENGTH)
        bytes.usePinned { src ->
            digest.usePinned { dst ->
                CC_SHA256(
                    src.addressOf(0),
                    bytes.size.convert(),
                    dst.addressOf(0),
                )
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
        private const val JPEG_UTI = "public.jpeg"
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
