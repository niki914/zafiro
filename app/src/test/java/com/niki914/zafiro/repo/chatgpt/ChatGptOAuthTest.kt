// WHY: 保护：错误回调、无订阅权限的凭据或伪造身份不得被接受，刷新后使用轮换的令牌。
package com.niki914.zafiro.repo.chatgpt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator

class ChatGptOAuthTest {
    private fun json(value: String) = Json.parseToJsonElement(value).jsonObject

    @Test
    fun encryptedSessionUsesFreshIvAndRejectsTampering() {
        val key = KeyGenerator.getInstance("AES").generateKey()
        val plaintext = "session".toByteArray()
        val first = SessionCipher.encrypt(key, plaintext)
        val second = SessionCipher.encrypt(key, plaintext)
        assertFalse(first.copyOf(12).contentEquals(second.copyOf(12)))
        assertArrayEquals(plaintext, SessionCipher.decrypt(key, first))
        second[second.lastIndex] = second.last().inc()
        assertThrows(AEADBadTagException::class.java) { SessionCipher.decrypt(key, second) }
        assertThrows(IllegalArgumentException::class.java) { SessionCipher.decrypt(key, first.copyOf(10)) }
    }

    @Test
    fun loopbackRejectsAmbiguousHostThenAcceptsValidCallback() = runBlocking {
        ChatGptOAuth.openCallbackServer().use { server ->
            assertTrue(server.inetAddress.isLoopbackAddress)
            val attempt = AuthorizationAttempt("host", null, server.localPort)
            val state = attempt.url.queryParameter("state")
            val host = "Host: 127.0.0.1:" + server.localPort
            fun send(code: String, headers: String) {
                Socket(server.inetAddress, server.localPort).use { socket ->
                    socket.soTimeout = 3000
                    val request = "GET /auth/callback?state=$state&code=$code HTTP/1.1\r\n$headers\r\n\r\n"
                    socket.getOutputStream().write(request.toByteArray())
                    if (code == "valid") assertTrue(socket.getInputStream().bufferedReader().readLine().contains("200 OK"))
                }
            }
            val response = async(Dispatchers.IO) {
                withTimeout(5000) { ChatGptOAuth.awaitCallback(server, attempt, "done") }
            }
            send("invalid", "Host: example.org\r\n$host")
            send("valid", host)
            assertEquals("valid", response.await().queryParameter("code"))
        }
    }

    @Test
    fun callbackMustMatchAttemptAndNotReplaceExistingRegistration() {
        val attempt = AuthorizationAttempt("host", Registration("one", "sub", null, null), 1234)
        val state = attempt.url.queryParameter("state")
        val path = "/auth/callback?code=c&state=$state"
        assertNull(attempt.callback("$path&state=other"))
        assertNull(attempt.callback("/auth/callback?code=c&state=other"))
        assertThrows(IllegalStateException::class.java) {
            attempt.exchangeForm(attempt.callback("$path&client_id=two")!!)
        }
    }

    @Test
    fun newRegistrationExchangesOnlyTheIssuedClientUsingOriginalRedirect() {
        val attempt = AuthorizationAttempt("host", null, 3210)
        val path = "/auth/callback?code=c&state=" + attempt.url.queryParameter("state")
        assertThrows(IllegalStateException::class.java) { attempt.exchangeForm(attempt.callback(path)!!) }
        val form = attempt.exchangeForm(attempt.callback("$path&client_id=issued")!!)
        val fields = (0 until form.size).associate { form.name(it) to form.value(it) }
        assertEquals("issued", fields["client_id"])
        assertEquals(attempt.url.queryParameter("redirect_uri"), fields["redirect_uri"])
    }

    @Test
    fun explicitScopeLossDuringRefreshCannotReuseTheOldGrant() {
        val old = Credentials("old", "old-refresh", 0, "chatgpt.tokens.use.direct")
        val token = json("""{"access_token":"new","refresh_token":"next","token_type":"Bearer","expires_in":3600}""")
        assertEquals("next", ChatGptOAuth.credentials(token, old).refreshToken)
        assertThrows(PlanPermissionMissing::class.java) {
            ChatGptOAuth.credentials(json("""{"token_type":"Bearer","scope":"openid profile"}"""), old)
        }
    }

    @Test
    fun catalogKeepsVisibleSlugsInServerOrder() {
        val models = ChatGptOAuth.parseModels(json("""{"models":[
            {"slug":"z","visibility":"list","display_name":"Zed"},
            {"slug":"hidden","visibility":"hide"},
            {"slug":"a","visibility":"list"}
        ]}"""))
        assertEquals(listOf("z" to "Zed", "a" to "a"), models.toList())
    }

    @Test
    fun signedIdentityIsBoundToTheNonceAndCannotBeEdited() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val key = pair.public as RSAPublicKey
        fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val n = encode(key.modulus.toByteArray())
        val jwks = json("""{"keys":[{"kid":"k","kty":"RSA","n":"$n","e":"AQAB"}]}""")
        val header = encode("""{"alg":"RS256","kid":"k"}""".toByteArray())
        val payload = """{"iss":"$ISSUER","sub":"one","aud":"app","nonce":"abc","exp":4102444800}"""
        val input = "$header." + encode(payload.toByteArray())
        val signature = Signature.getInstance("SHA256withRSA").run {
            initSign(pair.private)
            update(input.toByteArray())
            encode(sign())
        }
        val signed = "$input.$signature"
        assertEquals("one", verifyIdentity(signed, jwks, "app", "abc").subject)
        assertThrows(IllegalStateException::class.java) { verifyIdentity(signed, jwks, "app", "xyz") }
        val altered = encode(payload.replace("one", "two").toByteArray())
        assertThrows(IllegalStateException::class.java) {
            verifyIdentity("$header.$altered.$signature", jwks, "app", "abc")
        }
    }
}
