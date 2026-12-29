// WHY: 保护：ViewImageBuiltin 的 JSON 输出契约（供 LocalToolExecutor.extractImagesFromResult 消费）及各错误码映射
package com.niki914.zafiro.chat.agentic.buildin

import com.niki914.zafiro.chat.ImageFileIngestFailure
import com.niki914.zafiro.chat.ImageFileIngestResult
import com.niki914.zafiro.chat.RuntimePlatformHooks
import com.niki914.zafiro.chat.StoredImageFile
import com.niki914.zafiro.chat.agentic.buildin.impl.ViewImageBuiltin
import com.niki914.zafiro.service.ServiceRegistry
import com.niki914.zafiro.service.installService
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ViewImageBuiltinTest {

    @AfterTest
    fun tearDown() {
        ServiceRegistry.clearForTest()
    }

    @Test
    fun returnsExpectedImageJsonShapeOnSuccess() = runTest {
        installService<RuntimePlatformHooks>(object : RuntimePlatformHooks {
            override suspend fun ingestImageFile(path: String): ImageFileIngestResult {
                return ImageFileIngestResult.Success(
                    StoredImageFile(
                        path = "/cache/abcd1234.jpg",
                        mimeType = "image/jpeg",
                        width = 800,
                        height = 600,
                        bytes = 12345L,
                    )
                )
            }
        })

        val result = ViewImageBuiltin().invoke(
            BuiltinToolRequest(name = "view_image", argumentsJson = """{"path":"/tmp/pic.png"}""")
        )
        val json = Json.parseToJsonElement(result.toJsonString()).jsonObject
        val image = json["data"]!!.jsonObject["image"]!!.jsonObject

        assertTrue(json["ok"]!!.jsonPrimitive.boolean)
        assertEquals("OK", json["code"]!!.jsonPrimitive.content)
        assertEquals("/cache/abcd1234.jpg", image["path"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", image["mime_type"]!!.jsonPrimitive.content)
        assertEquals(800, image["width"]!!.jsonPrimitive.int)
        assertEquals(600, image["height"]!!.jsonPrimitive.int)
        assertEquals(12345L, image["bytes"]!!.jsonPrimitive.long)
    }

    @Test
    fun mapsUnavailableCodecAndMissingPath() = runTest {
        val missing = ViewImageBuiltin().invoke(
            BuiltinToolRequest(name = "view_image", argumentsJson = """{"path":"   "}""")
        )
        assertFalse(missing.ok)
        assertEquals("MISSING_PATH", missing.code)

        val unavailable = ViewImageBuiltin().invoke(
            BuiltinToolRequest(name = "view_image", argumentsJson = """{"path":"/tmp/pic.png"}""")
        )
        assertFalse(unavailable.ok)
        assertEquals("CODEC_UNAVAILABLE", unavailable.code)
    }

    @Test
    fun mapsIngestFailuresToExpectedErrorCodes() = runTest {
        val expected = listOf(
            ImageFileIngestFailure.FILE_NOT_FOUND to "FILE_NOT_FOUND",
            ImageFileIngestFailure.EMPTY_CONTENT to "EMPTY_CONTENT",
            ImageFileIngestFailure.IMAGE_TOO_LARGE to "IMAGE_TOO_LARGE",
            ImageFileIngestFailure.UNSUPPORTED_FORMAT to "UNSUPPORTED_FORMAT",
            ImageFileIngestFailure.DECODE_FAILED to "DECODE_FAILED",
            ImageFileIngestFailure.IO_FAILED to "IO_FAILED",
        )
        for ((reason, expectedCode) in expected) {
            ServiceRegistry.clearForTest()
            installService<RuntimePlatformHooks>(object : RuntimePlatformHooks {
                override suspend fun ingestImageFile(path: String): ImageFileIngestResult {
                    return ImageFileIngestResult.Failure(reason = reason, detail = "boom")
                }
            })
            val result = ViewImageBuiltin().invoke(
                BuiltinToolRequest(name = "view_image", argumentsJson = """{"path":"/tmp/x.png"}""")
            )
            assertFalse(result.ok)
            assertEquals(expectedCode, result.code)
        }
    }
}
