// WHY: 保护：AppleImageCodec.ingestImageFile 的尺寸回传与错误分类（缺失/空文件/非图片格式）
package com.niki914.zafiro.apple

import com.niki914.zafiro.chat.ImageFileIngestFailure
import com.niki914.zafiro.chat.ImageFileIngestResult
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.test.runTest
import platform.CoreFoundation.CFMutableDataRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithCString
import platform.CoreFoundation.kCFStringEncodingUTF8
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGBitmapContextCreateImage
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextFillRect
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGContextSetRGBFillColor
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSMutableData
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.ImageIO.CGImageDestinationAddImage
import platform.ImageIO.CGImageDestinationCreateWithData
import platform.ImageIO.CGImageDestinationFinalize
import platform.posix.memcpy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class AppleImageIngestFileTest {

    private lateinit var tempDir: String
    private lateinit var codec: AppleImageCodec

    @BeforeTest
    fun setUp() {
        tempDir = "${NSTemporaryDirectory().trimEnd('/')}/zafiro-ingest-${NSUUID().UUIDString}"
        NSFileManager.defaultManager.createDirectoryAtPath(tempDir, true, null, null)
        codec = AppleImageCodec("$tempDir/image_cache")
    }

    @AfterTest
    fun tearDown() {
        NSFileManager.defaultManager.removeItemAtPath(tempDir, null)
    }

    @Test
    fun ingestImageFileReturnsDimensionsAndClassifiesErrors() = runTest {
        val emptyPath = "$tempDir/empty.png"
        NSFileManager.defaultManager.createFileAtPath(emptyPath, null, null)
        val txtPath = "$tempDir/bad.txt"
        writeBytes(txtPath, "not an image".encodeToByteArray())
        val pngPath = "$tempDir/ok.png"
        writeBytes(pngPath, renderSolidPng(width = 32, height = 16))

        assertEquals(
            ImageFileIngestFailure.FILE_NOT_FOUND,
            (codec.ingestImageFile("$tempDir/missing.png") as ImageFileIngestResult.Failure).reason,
        )
        assertEquals(
            ImageFileIngestFailure.EMPTY_CONTENT,
            (codec.ingestImageFile(emptyPath) as ImageFileIngestResult.Failure).reason,
        )
        assertEquals(
            ImageFileIngestFailure.UNSUPPORTED_FORMAT,
            (codec.ingestImageFile(txtPath) as ImageFileIngestResult.Failure).reason,
        )

        val ok = codec.ingestImageFile(pngPath) as ImageFileIngestResult.Success
        assertEquals("image/jpeg", ok.image.mimeType)
        assertEquals(32, ok.image.width)
        assertEquals(16, ok.image.height)
        assertTrue(ok.image.bytes > 0L)
    }

    private fun renderSolidPng(width: Int, height: Int): ByteArray {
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
                CGContextSetRGBFillColor(ctx, 0.2, 0.4, 0.8, 1.0)
                CGContextFillRect(ctx, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()))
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
                        val out = ByteArray(output.length.toInt())
                        val src = output.bytes ?: error("Null NSData bytes")
                        out.usePinned { pinned -> memcpy(pinned.addressOf(0), src, output.length) }
                        return out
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

    private fun writeBytes(path: String, bytes: ByteArray) {
        val data = bytes.usePinned { pinned ->
            NSData.create(bytes = pinned.addressOf(0), length = bytes.size.convert())
        }
        assertTrue(data.writeToFile(path, atomically = true))
    }
}
