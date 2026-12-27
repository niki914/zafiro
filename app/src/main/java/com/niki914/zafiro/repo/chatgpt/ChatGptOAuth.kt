package com.niki914.zafiro.repo.chatgpt

import com.niki914.zafiro.api.util.runCatchingCancellable
import com.niki914.zafiro.repo.SharedHttp
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

private const val CALLBACK_HOST = "127.0.0.1"
private const val RESOURCE = "https://api.openai.com/v1"
internal const val ISSUER = "https://auth.openai.com"
private const val DYNAMIC_CLIENT = "dynamic_agent_client"
private const val PLAN_SCOPE = "chatgpt.tokens.use.direct"

internal fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
internal fun JsonObject.required(key: String) = checkNotNull(text(key)) { "Missing OAuth field: $key" }

internal class AuthorizationAttempt(
    hostId: String,
    private val previous: Registration?,
    port: Int,
) {
    private fun random() = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

    private val state = random()
    val nonce = random()
    val verifier = random()
    val authority = "$CALLBACK_HOST:$port"
    val redirect = "http://$authority/auth/callback"
    val url = "$ISSUER/api/accounts/authorize".toHttpUrl().newBuilder().apply {
        addQueryParameter("client_id", previous?.clientId ?: DYNAMIC_CLIENT)
        if (previous == null) addQueryParameter("agent_name_hint", "Zafiro")
        addQueryParameter("ext_agent_host_id", hostId)
        addQueryParameter("response_type", "code")
        addQueryParameter("redirect_uri", redirect)
        addQueryParameter("scope", "openid profile email offline_access resource.invoke $PLAN_SCOPE")
        addQueryParameter("resource", RESOURCE)
        addQueryParameter("state", state)
        addQueryParameter("nonce", nonce)
        addQueryParameter("code_challenge_method", "S256")
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())
        addQueryParameter("code_challenge", Base64.getUrlEncoder().withoutPadding().encodeToString(digest))
    }.build()

    fun callback(target: String): HttpUrl? {
        if (!target.startsWith("/auth/callback?")) return null
        val result = redirect.toHttpUrl().resolve(target) ?: return null
        if (result.queryParameterValues("state").singleOrNull() != state) return null
        return result
    }

    fun exchangeForm(result: HttpUrl): FormBody {
        check(result.queryParameterValues("state").singleOrNull() == state)
        if (result.queryParameter("error") == "access_denied") throw PlanPermissionMissing()
        check("error" !in result.queryParameterNames)
        check(result.queryParameter("iss")?.let { it == ISSUER } != false)
        val clients = result.queryParameterValues("client_id")
        val client = if (clients.isEmpty()) previous?.clientId else clients.singleOrNull()
        check(!client.isNullOrBlank() && client != DYNAMIC_CLIENT)
        check(previous == null || previous.clientId == client)
        val code = result.queryParameterValues("code").singleOrNull()
        check(!code.isNullOrBlank())
        return FormBody.Builder().add("client_id", client).add("resource", RESOURCE)
            .add("grant_type", "authorization_code").add("code", code)
            .add("code_verifier", verifier).add("redirect_uri", redirect).build()
    }
}

internal class SignInRequired : Exception()
internal class PlanPermissionMissing : Exception()

internal object ChatGptOAuth {
    private val client by lazy {
        SharedHttp.client.newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS).build()
    }

    suspend fun authorize(
        hostId: String,
        previous: Registration?,
        returnMessage: String,
        openBrowser: (String) -> Unit,
    ): Registration = withContext(Dispatchers.IO) {
        val (attempt, form) = awaitCallback(hostId, previous, returnMessage) { url ->
            withContext(Dispatchers.Main) { openBrowser(url) }
        }
        currentCoroutineContext().ensureActive()
        val tokens = postToken(form)
        val clientId = form.value((0 until form.size).single { form.name(it) == "client_id" })
        currentCoroutineContext().ensureActive()
        val keys = request(Request.Builder().url("$ISSUER/.well-known/jwks.json").build())
        val identity = verifyIdentity(tokens.required("id_token"), keys, clientId, attempt.nonce)
        check(previous == null || previous.subject == identity.subject)
        Registration(clientId, identity.subject, identity.email, credentials(tokens))
    }

    // WHY: RFC 8252 loopback redirects carry a single-use PKCE code. Token exchange uses HTTPS.
    internal suspend fun awaitCallback(
        hostId: String,
        previous: Registration?,
        message: String,
        openBrowser: suspend (String) -> Unit,
    ): Pair<AuthorizationAttempt, FormBody> {
        val pending = CompletableDeferred<AuthorizationAttempt>()
        val result = CompletableDeferred<HttpUrl>()
        val server = embeddedServer(CIO, host = CALLBACK_HOST, port = 0) {
            routing {
                get("/auth/callback") {
                    val attempt = pending.await()
                    val host = call.request.headers.getAll(HttpHeaders.Host)?.singleOrNull()
                    val callback = attempt.callback(call.request.uri)
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    call.response.header("Referrer-Policy", "no-referrer")
                    if (host != attempt.authority || callback == null) {
                        call.respondText("", status = HttpStatusCode.BadRequest)
                        return@get
                    }
                    call.respondText(message)
                    result.complete(callback)
                }
            }
        }
        try {
            server.start(wait = false)
            val port = server.engine.resolvedConnectors().single().port
            val attempt = AuthorizationAttempt(hostId, previous, port)
            pending.complete(attempt)
            openBrowser(attempt.url.toString())
            val callback = withTimeoutOrNull(300_000) { result.await() } ?: error("Sign-in timed out")
            return attempt to attempt.exchangeForm(callback)
        } finally {
            pending.cancel()
            server.stop(gracePeriodMillis = 250, timeoutMillis = 1000)
        }
    }

    fun refresh(registration: Registration): Registration {
        val old = registration.credentials ?: throw SignInRequired()
        val tokens = postToken(FormBody.Builder().add("client_id", registration.clientId)
            .add("grant_type", "refresh_token").add("resource", RESOURCE)
            .add("refresh_token", old.refreshToken).build())
        return registration.copy(credentials = credentials(tokens, old))
    }

    fun revoke(registration: Registration) {
        val token = registration.credentials?.refreshToken ?: return
        val body = FormBody.Builder().add("client_id", registration.clientId)
            .add("token_type_hint", "refresh_token").add("token", token).build()
        client.newCall(Request.Builder().url("$ISSUER/api/accounts/oauth/revoke")
            .post(body).build()).execute().use { check(it.isSuccessful) }
    }

    fun models(accessToken: String): Map<String, String> {
        val result = request(Request.Builder().url("$RESOURCE/models")
            .header("Authorization", "Bearer $accessToken").build())
        return parseModels(result)
    }

    internal fun parseModels(result: JsonObject): Map<String, String> =
        result["models"]?.jsonArray.orEmpty().mapNotNull { item ->
            val model = item.jsonObject
            if (model.text("visibility") != "list") return@mapNotNull null
            val slug = model.text("slug") ?: return@mapNotNull null
            slug to (model.text("display_name") ?: slug)
        }.toMap()

    private fun postToken(form: FormBody) =
        request(Request.Builder().url("$ISSUER/api/accounts/oauth/token").post(form).build())

    private fun request(request: Request): JsonObject = client.newCall(request).execute().use {
        val body = it.body?.string().orEmpty()
        if (!it.isSuccessful) {
            val code = runCatchingCancellable { Json.parseToJsonElement(body).jsonObject.text("error") }.getOrNull()
            if (code == "invalid_grant" || it.code == 401) throw SignInRequired()
            error("ChatGPT HTTP " + it.code)
        }
        Json.parseToJsonElement(body).jsonObject
    }

    internal fun credentials(tokens: JsonObject, old: Credentials? = null): Credentials {
        check(tokens.required("token_type").equals("bearer", ignoreCase = true))
        val scope = if ("scope" in tokens) tokens.text("scope") else old?.scope
        if (scope == null || PLAN_SCOPE !in scope.split(' ')) throw PlanPermissionMissing()
        val seconds = tokens.required("expires_in").toLong()
        check(seconds > 0)
        return Credentials(
            accessToken = tokens.required("access_token"),
            refreshToken = tokens.text("refresh_token") ?: old?.refreshToken ?: error("Missing refresh token"),
            expiresAt = System.currentTimeMillis() + seconds * 1000,
            scope = scope,
        )
    }
}
