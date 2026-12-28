// WHY: 保护：AppleImageCodec 的 alpha 铺白、EXIF 方向变换与超限分辨率等比压缩、内容寻址去重、data URL 解析、非法输入/非 file URI 拒绝与回读上限
package com.niki914.zafiro.apple

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.COpaquePointerVar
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
import kotlinx.coroutines.test.runTest
import platform.CoreFoundation.CFDictionaryCreate
import platform.CoreFoundation.CFDictionaryGetValue
import platform.CoreFoundation.CFMutableDataRef
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFNumberGetValue
import platform.CoreFoundation.CFNumberRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.kCFAllocatorDefault
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextClearRect
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSMutableData
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.base64EncodedStringWithOptions
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.ImageIO.CGImageDestinationAddImage
import platform.ImageIO.CGImageDestinationCreateWithData
import platform.ImageIO.CGImageDestinationFinalize
import platform.ImageIO.CGImageSourceCopyPropertiesAtIndex
import platform.ImageIO.CGImageSourceCreateImageAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImagePropertyOrientation
import platform.ImageIO.kCGImagePropertyPixelHeight
import platform.ImageIO.kCGImagePropertyPixelWidth
import platform.posix.memcpy
import kotlin.math.max
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class AppleImageCodecTest {

    private lateinit var tempDir: String
    private lateinit var cacheDir: String
    private lateinit var codec: AppleImageCodec

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-img-${NSUUID().UUIDString}"
        cacheDir = "$tempDir/image_cache"
        NSFileManager.defaultManager.createDirectoryAtPath(tempDir, true, null, null)
        codec = AppleImageCodec(cacheDir)
    }

    @AfterTest
    fun tearDown() {
        NSFileManager.defaultManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun ingestsTransparentPngAsWhiteFlattenedJpegInCache() = runTest {
        val pngBytes = renderPng(width = 24, height = 24, transparent = true)
        val inputPath = "$tempDir/alpha.png"
        writeBytes(inputPath, pngBytes)

        val ingested = codec.ingestUserImage("file://$inputPath")
        assertNotNull(ingested)
        val fileName = ingested.path.substringAfterLast('/')
        assertTrue(Regex("^[0-9a-f]{8}\\.jpg$").matches(fileName), "unexpected filename: $fileName")
        assertEquals(cacheDir, ingested.path.substringBeforeLast('/'))

        val loaded = codec.loadImage(ingested.path)
        assertNotNull(loaded)
        val rgb = sampleCenterRgb(loaded)
        assertTrue(rgb.first >= 245 && rgb.second >= 245 && rgb.third >= 245, "expected white background, got $rgb")
    }

    @Test
    fun downsamplesOversizedImageWithinEdgeAndPixelLimits() = runTest {
        val pngBytes = renderPng(width = 2400, height = 1800, transparent = false)
        val inputPath = "$tempDir/large.png"
        writeBytes(inputPath, pngBytes)

        val ingested = codec.ingestUserImage(inputPath)
        assertNotNull(ingested)

        val loaded = codec.loadImage(ingested.path)
        assertNotNull(loaded)
        val (w, h) = readDimensions(loaded)
        assertTrue(max(w, h) <= AppleImageCodec.MAX_LONG_EDGE, "long edge exceeded: ${w}x$h")
        assertTrue(w.toLong() * h.toLong() <= AppleImageCodec.MAX_PIXELS, "pixels exceeded: ${w}x$h")
    }

    @Test
    fun appliesExifOrientationAndDownsamplesOversizedImage() = runTest {
        val jpegBytes = renderJpegWithOrientation(width = 2400, height = 1200, orientation = 6)
        val inputPath = "$tempDir/rotated.jpg"
        writeBytes(inputPath, jpegBytes)

        val ingested = codec.ingestUserImage(inputPath)
        assertNotNull(ingested)

        val loaded = codec.loadImage(ingested.path)
        assertNotNull(loaded)
        val (w, h) = readDimensions(loaded)
        assertEquals(800, w)
        assertEquals(1600, h)
        assertEquals(1, readOrientation(loaded) ?: 1)
    }

    @Test
    fun rejectsInvalidBytesMissingFileAndNonFileUri() = runTest {
        val textPath = "$tempDir/not-image.txt"
        writeBytes(textPath, "hello world".encodeToByteArray())

        assertNull(codec.ingestUserImage(textPath))
        assertNull(codec.ingestUserImage("$tempDir/missing.png"))
        assertNull(codec.ingestUserImage("https://example.com/photo.png"))
        assertNull(codec.loadImage("$tempDir/missing.jpg"))
    }

    @Test
    fun saveImageBase64StripsDataUrlPrefixAndDeduplicatesByContent() = runTest {
        val pngBytes = renderPng(width = 16, height = 16, transparent = false)
        val b64 = pngBytes.toNSData().base64EncodedStringWithOptions(0u)
        val dataUrl = "data:image/png;base64,$b64"

        val firstPath = codec.saveImageBase64(dataUrl)
        val secondPath = codec.saveImageBase64(b64)

        assertNotNull(firstPath)
        assertEquals(firstPath, secondPath)
    }

    private fun renderPng(width: Int, height: Int, transparent: Boolean): ByteArray {
        val colorSpace = CGColorSpaceCreateDeviceRGB() ?: error("No color space")
        try {
            val ctx = CGBitmapContextCreate(
                data = null,
                width = width.convert(),
                height = height.convert(),
                bitsPerComponent = 8u,
                bytesPerRow = (width * 4).convert(),
                space = colorSpace,
                bitmapInfo = CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value,
            ) ?: error("No bitmap context")
            try {
                val rect = CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble())
                if (transparent) {
                    CGContextClearRect(ctx, rect)
                } else {
                    CGContextSetRGBFillColor(ctx, 0.2, 0.4, 0.8, 1.0)
                    CGContextFillRect(ctx, rect)
                }
                val cgImage = CGBitmapContextCreateImage(ctx) ?: error("No CGImage")
                try {
                    val output = NSMutableData()
                    val cfOutput = CFBridgingRetain(output) ?: error("No CFMutableData")
                    try {
                        val pngType = CFStringCreateWithCString(null, "public.png", kCFStringEncodingUTF8)
                            ?: error("No PNG UTI")
                        try {
                            @Suppress("UNCHECKED_CAST")
                            val dest = CGImageDestinationCreateWithData(
                                cfOutput as CFMutableDataRef,
                                pngType,
                                1u,
                                null,
                            ) ?: error("No image destination")
                            try {
                                CGImageDestinationAddImage(dest, cgImage, null)
                                assertTrue(CGImageDestinationFinalize(dest))
                            } finally {
                                CFRelease(dest)
                            }
                        } finally {
                            CFRelease(pngType)
                        }
                        return output.toByteArray()
                    } finally {
                        CFRelease(cfOutput)
                    }
                } finally {
                    CGImageRelease(cgImage)
                }
            } finally {
                CGContextRelease(ctx)
            }
        } finally {
            CGColorSpaceRelease(colorSpace)
        }
    }

    private fun renderJpegWithOrientation(width: Int, height: Int, orientation: Int): ByteArray {
        val colorSpace = CGColorSpaceCreateDeviceRGB() ?: error("No color space")
        try {
            val ctx = CGBitmapContextCreate(
                data = null,
                width = width.convert(),
                height = height.convert(),
                bitsPerComponent = 8u,
                bytesPerRow = (width * 4).convert(),
                space = colorSpace,
                bitmapInfo = CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value,
            ) ?: error("No bitmap context")
            try {
                val rect = CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble())
                CGContextSetRGBFillColor(ctx, 0.1, 0.6, 0.3, 1.0)
                CGContextFillRect(ctx, rect)
                val cgImage = CGBitmapContextCreateImage(ctx) ?: error("No CGImage")
                try {
                    val output = NSMutableData()
                    val cfOutput = CFBridgingRetain(output) ?: error("No CFMutableData")
                    try {
                        val jpegType = CFStringCreateWithCString(null, "public.jpeg", kCFStringEncodingUTF8)
                            ?: error("No JPEG UTI")
                        try {
                            @Suppress("UNCHECKED_CAST")
                            val dest = CGImageDestinationCreateWithData(
                                cfOutput as CFMutableDataRef,
                                jpegType,
                                1u,
                                null,
                            ) ?: error("No image destination")
                            try {
                                memScoped {
                                    val orientationVar = alloc<IntVar>()
                                    orientationVar.value = orientation
                                    val cfOrientation = CFNumberCreate(
                                        kCFAllocatorDefault,
                                        kCFNumberIntType,
                                        orientationVar.ptr,
                                    ) ?: error("No CFNumber")
                                    try {
                                        val keys = allocArray<COpaquePointerVar>(1)
                                        keys[0] = kCGImagePropertyOrientation
                                        val values = allocArray<COpaquePointerVar>(1)
                                        values[0] = cfOrientation
                                        val props = CFDictionaryCreate(
                                            allocator = kCFAllocatorDefault,
                                            keys = keys,
                                            values = values,
                                            numValues = 1,
                                            keyCallBacks = kCFTypeDictionaryKeyCallBacks.ptr,
                                            valueCallBacks = kCFTypeDictionaryValueCallBacks.ptr,
                                        ) ?: error("No CFDictionary")
                                        try {
                                            CGImageDestinationAddImage(dest, cgImage, props)
                                        } finally {
                                            CFRelease(props)
                                        }
                                    } finally {
                                        CFRelease(cfOrientation)
                                    }
                                }
                                assertTrue(CGImageDestinationFinalize(dest))
                            } finally {
                                CFRelease(dest)
                            }
                        } finally {
                            CFRelease(jpegType)
                        }
                        return output.toByteArray()
                    } finally {
                        CFRelease(cfOutput)
                    }
                } finally {
                    CGImageRelease(cgImage)
                }
            } finally {
                CGContextRelease(ctx)
            }
        } finally {
            CGColorSpaceRelease(colorSpace)
        }
    }

    private fun readOrientation(bytes: ByteArray): Int? {
        val cfData = CFBridgingRetain(bytes.toNSData()) ?: error("No CFData")
        try {
            @Suppress("UNCHECKED_CAST")
            val source = CGImageSourceCreateWithData(
                cfData as platform.CoreFoundation.CFDataRef,
                null,
            ) ?: error("No image source")
            try {
                val props = CGImageSourceCopyPropertiesAtIndex(source, 0u, null)
                    ?: return null
                try {
                    val ptr = CFDictionaryGetValue(props, kCGImagePropertyOrientation) ?: return null
                    @Suppress("UNCHECKED_CAST")
                    return readInt(ptr as CFNumberRef)
                } finally {
                    CFRelease(props)
                }
            } finally {
                CFRelease(source)
            }
        } finally {
            CFRelease(cfData)
        }
    }

    private fun readDimensions(bytes: ByteArray): Pair<Int, Int> {
        val cfData = CFBridgingRetain(bytes.toNSData()) ?: error("No CFData")
        try {
            @Suppress("UNCHECKED_CAST")
            val source = CGImageSourceCreateWithData(
                cfData as platform.CoreFoundation.CFDataRef,
                null,
            ) ?: error("No image source")
            try {
                val props = CGImageSourceCopyPropertiesAtIndex(source, 0u, null)
                    ?: error("No image properties")
                try {
                    val wPtr = CFDictionaryGetValue(props, kCGImagePropertyPixelWidth)
                    val hPtr = CFDictionaryGetValue(props, kCGImagePropertyPixelHeight)
                    @Suppress("UNCHECKED_CAST")
                    val w = readInt(wPtr as CFNumberRef)
                    @Suppress("UNCHECKED_CAST")
                    val h = readInt(hPtr as CFNumberRef)
                    return w to h
                } finally {
                    CFRelease(props)
                }
            } finally {
                CFRelease(source)
            }
        } finally {
            CFRelease(cfData)
        }
    }

    private fun sampleCenterRgb(bytes: ByteArray): Triple<Int, Int, Int> {
        val cfData = CFBridgingRetain(bytes.toNSData()) ?: error("No CFData")
        try {
            @Suppress("UNCHECKED_CAST")
            val source = CGImageSourceCreateWithData(
                cfData as platform.CoreFoundation.CFDataRef,
                null,
            ) ?: error("No image source")
            try {
                val cgImage = CGImageSourceCreateImageAtIndex(source, 0u, null)
                    ?: error("No CGImage")
                try {
                    val w = CGImageGetWidth(cgImage).toInt()
                    val h = CGImageGetHeight(cgImage).toInt()
                    val pixels = ByteArray(w * h * 4)
                    val colorSpace = CGColorSpaceCreateDeviceRGB() ?: error("No color space")
                    try {
                        pixels.usePinned { pinned ->
                            val ctx = CGBitmapContextCreate(
                                data = pinned.addressOf(0),
                                width = w.convert(),
                                height = h.convert(),
                                bitsPerComponent = 8u,
                                bytesPerRow = (w * 4).convert(),
                                space = colorSpace,
                                bitmapInfo = CGImageAlphaInfo.kCGImageAlphaNoneSkipLast.value,
                            ) ?: error("No bitmap context")
                            try {
                                CGContextDrawImage(ctx, CGRectMake(0.0, 0.0, w.toDouble(), h.toDouble()), cgImage)
                            } finally {
                                CGContextRelease(ctx)
                            }
                        }
                    } finally {
                        CGColorSpaceRelease(colorSpace)
                    }
                    val offset = ((h / 2) * w + (w / 2)) * 4
                    return Triple(
                        pixels[offset].toInt() and 0xFF,
                        pixels[offset + 1].toInt() and 0xFF,
                        pixels[offset + 2].toInt() and 0xFF,
                    )
                } finally {
                    CGImageRelease(cgImage)
                }
            } finally {
                CFRelease(source)
            }
        } finally {
            CFRelease(cfData)
        }
    }

    private fun readInt(ref: CFNumberRef): Int = memScoped {
        val out = alloc<kotlinx.cinterop.IntVar>()
        assertTrue(CFNumberGetValue(ref, kCFNumberIntType, out.ptr))
        out.value
    }

    private fun writeBytes(path: String, bytes: ByteArray) {
        assertTrue(bytes.toNSData().writeToFile(path, atomically = true))
    }

    private fun ByteArray.toNSData(): NSData = usePinned { pinned ->
        NSData.create(bytes = pinned.addressOf(0), length = size.convert())
    }

    private fun NSData.toByteArray(): ByteArray {
        val size = length.toInt()
        val out = ByteArray(size)
        val src = bytes ?: error("Null NSData bytes")
        out.usePinned { pinned ->
            memcpy(pinned.addressOf(0), src, length)
        }
        return out
    }
}
