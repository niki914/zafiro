// WHY: 保护：Apple 流式 UTF-8 跨分包解码、代理字典生成与空 NSData 互转的边界正确性，防止多字节字符乱码、HTTPS 代理失效及 Kotlin/Native 空指针崩溃
package com.niki914.okia.transport

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppleHttpSupportTest {

    @Test
    fun utf8DecoderHandlesChineseAndEmojiSplitAcrossEveryByteBoundary() {
        val sample = "data: 你好世界🚀🎉\r\ndata: 完\r"
        val raw = sample.encodeToByteArray()

        for (split in 1 until raw.size) {
            val decoder = Utf8StreamDecoder()
            val out = buildString {
                append(decoder.feed(raw.copyOfRange(0, split)))
                append(decoder.feed(raw.copyOfRange(split, raw.size)))
                append(decoder.flush())
            }
            assertEquals(sample, out, "split at byte $split corrupted UTF-8")
        }
    }

    @Test
    fun utf8DecoderHandlesSingleByteChunksAndIncompleteTailOnEof() {
        val decoder = Utf8StreamDecoder()
        val emoji = "中😀".encodeToByteArray()
        val out = buildString {
            for (b in emoji) {
                append(decoder.feed(byteArrayOf(b)))
            }
            append(decoder.flush())
        }
        assertEquals("中😀", out)

        val truncated = Utf8StreamDecoder()
        assertEquals("", truncated.feed(byteArrayOf(0xE4.toByte(), 0xBD.toByte())))
        assertEquals("\uFFFD", truncated.flush())
    }

    @Test
    fun httpProxyConfiguresBothHttpAndHttpsKeysWithIntPort() {
        val dict = parseAppleProxyDictionary("http://127.0.0.1:7890")
        assertNotNull(dict)
        assertEquals(1, dict["HTTPEnable"])
        assertEquals("127.0.0.1", dict["HTTPProxy"])
        assertEquals(7890, dict["HTTPPort"])
        assertEquals(1, dict["HTTPSEnable"])
        assertEquals("127.0.0.1", dict["HTTPSProxy"])
        assertEquals(7890, dict["HTTPSPort"])
    }

    @Test
    fun socksProxyConfiguresSocksKeysAndInvalidProxyFallsBackToDirect() {
        val socks = parseAppleProxyDictionary("socks5://10.0.0.2:1080")
        assertNotNull(socks)
        assertEquals(1, socks["SOCKSEnable"])
        assertEquals("10.0.0.2", socks["SOCKSProxy"])
        assertEquals(1080, socks["SOCKSPort"])

        assertNull(parseAppleProxyDictionary(""))
        assertNull(parseAppleProxyDictionary("ftp://127.0.0.1:21"))
        assertNull(parseAppleProxyDictionary("not a valid url ://"))
    }

    @Test
    fun emptyByteArrayAndNSDataRoundTripWithoutCrashing() {
        val emptyData = ByteArray(0).toNSData()
        assertEquals(0, emptyData.toByteArray().size)

        val payload = "okia-apple".encodeToByteArray()
        assertTrue(payload.contentEquals(payload.toNSData().toByteArray()))
    }

    @Test
    fun buildUrlRequestRejectsMalformedNonHttpAndHostlessUrlsWithIllegalArgumentException() {
        val invalidUrls = listOf(
            "ht tp://bad url",
            "api.openai.com/v1/chat",
            "/relative/path",
            "https://",
            "ftp://example.com/v1"
        )
        for (url in invalidUrls) {
            assertFailsWith<IllegalArgumentException>(message = "expected rejection for $url") {
                buildUrlRequest(
                    HttpRequest(
                        url = url,
                        method = "POST",
                        headers = emptyMap(),
                        body = null,
                        timeouts = HttpTimeouts(5000, 5000, 5000)
                    )
                )
            }
        }
    }
}
