package com.niki914.zafiro.apple

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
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
import platform.Foundation.NSMutableData
import platform.Foundation.create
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

internal class TranscodedJpeg(val bytes: ByteArray, val width: Int, val height: Int)

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal object AppleImageTranscoder {
    private const val JPEG_UTI = "public.jpeg"

    fun transcodeToNormalizedJpeg(bytes: ByteArray): TranscodedJpeg? {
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
                    val (outW, outH) = AppleImageCodec.targetSize(decodedW, decodedH)

                    val flattened = flattenOntoWhite(thumbnail, outW, outH) ?: return null
                    try {
                        val jpegBytes = encodeJpeg(flattened, AppleImageCodec.JPEG_QUALITY)
                            ?: return null
                        return TranscodedJpeg(jpegBytes, outW, outH)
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
        val props = CGImageSourceCopyPropertiesAtIndex(source, 0u, null)
            ?: return AppleImageCodec.MAX_LONG_EDGE
        try {
            val rawW = readIntProperty(props, kCGImagePropertyPixelWidth) ?: return null
            val rawH = readIntProperty(props, kCGImagePropertyPixelHeight) ?: return null
            if (rawW <= 0 || rawH <= 0) return null
            val orientation = readIntProperty(props, kCGImagePropertyOrientation) ?: 1
            val (displayW, displayH) = if (orientation in 5..8) rawH to rawW else rawW to rawH
            val (targetW, targetH) = AppleImageCodec.targetSize(displayW, displayH)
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
}

@OptIn(ExperimentalForeignApi::class)
internal fun NSData.toByteArrayBounded(maxBytes: Int): ByteArray? {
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

@OptIn(ExperimentalForeignApi::class)
internal fun ByteArray.toNSData(): NSData? {
    if (isEmpty()) return null
    return usePinned { pinned ->
        NSData.create(
            bytes = pinned.addressOf(0),
            length = size.convert(),
        )
    }
}
