package com.niki914.zafiro.repo.chatgpt

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

internal class Identity(val subject: String, val email: String?)

internal fun verifyIdentity(
    jwt: String,
    jwks: JsonObject,
    clientId: String,
    nonce: String,
): Identity {
    val parts = jwt.split('.')
    check(parts.size == 3)
    val decoder = Base64.getUrlDecoder()
    fun decode(value: String) = Json.parseToJsonElement(decoder.decode(value).decodeToString()).jsonObject
    val header = decode(parts[0])
    check(header.required("alg") == "RS256" && "crit" !in header)
    val kid = header.required("kid")
    val key = jwks.getValue("keys").jsonArray.map { it.jsonObject }.single {
        it.text("kid") == kid && it.text("kty") == "RSA" &&
            (it.text("use") ?: "sig") == "sig" && (it.text("alg") ?: "RS256") == "RS256"
    }
    val publicKey = KeyFactory.getInstance("RSA").generatePublic(
        RSAPublicKeySpec(
            BigInteger(1, decoder.decode(key.required("n"))),
            BigInteger(1, decoder.decode(key.required("e"))),
        )
    )
    val signature = Signature.getInstance("SHA256withRSA")
    signature.initVerify(publicKey)
    signature.update((parts[0] + "." + parts[1]).toByteArray())
    check(signature.verify(decoder.decode(parts[2])))

    val claims = decode(parts[1])
    check(claims.required("iss") == ISSUER && claims.required("nonce") == nonce)
    val audience = when (val aud = claims.getValue("aud")) {
        is JsonArray -> aud.map { it.jsonPrimitive.content }
        else -> listOf(aud.jsonPrimitive.content)
    }
    check(clientId in audience)
    if (audience.size > 1 || "azp" in claims) check(claims.required("azp") == clientId)
    val now = System.currentTimeMillis() / 1000
    check(claims.required("exp").toLong() > now)
    check((claims.text("nbf")?.toLong() ?: 0) <= now)
    return Identity(claims.required("sub"), claims.text("email"))
}
