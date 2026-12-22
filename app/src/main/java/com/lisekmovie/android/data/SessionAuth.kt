package com.lisekmovie.android.data

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/** The tokens of one session. [refresh] is null on servers without refresh tokens. */
data class SessionTokens(val access: String, val refresh: String?) {
    override fun toString() = "SessionTokens(refresh=${refresh != null})"
}

/** Where the tokens of each server are kept (on a device: [ServerStore]). */
interface TokenKeeper {
    fun tokens(serverId: String): SessionTokens?

    /** Stores both tokens at once, before returning. */
    fun saveTokens(serverId: String, tokens: SessionTokens)

    /** The refresh token is spent or refused: never present it again. */
    fun dropRefreshToken(serverId: String)
}

/**
 * Adds the session header to requests for the signed-in server, and only to it.
 *
 * When the server refuses the access token as expired (`401 invalid_token`),
 * the session is renewed with its refresh token (`POST /api/auth/refresh`) and
 * the request is sent once more. A refresh token works once: presenting it
 * twice ends the session. So all clients share one [SessionAuth], renewals run
 * one at a time on their own thread, and a cancelled request does not cancel
 * the renewal that it started.
 *
 * Without a refresh token, or when the server refuses it, the 401 goes on to
 * the caller. No connection or a busy server is reported as that, and the
 * session is kept.
 */
class SessionAuth(
    /** A client without this interceptor. */
    private val http: OkHttpClient,
    private val session: () -> Session?,
    private val header: (token: String) -> String,
    private val keeper: TokenKeeper,
    /** The server replaced the access token `old` of a server's session with `new`. */
    private val onRenewed: (serverId: String, old: String, new: String) -> Unit,
) : Interceptor {
    private val renewals = Executors.newSingleThreadExecutor { work ->
        Thread(work, "session-renewal").apply { isDaemon = true }
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val current = session()
        if (current == null || !sameServer(request.url, current.baseUrl)) return chain.proceed(request)
        val response = chain.proceed(signed(request, current.token))
        if (response.code != 401 || !sameServer(response.request.url, current.baseUrl)) return response
        // Other 401 answers (a wrong password) are not about the token.
        if (errorCode(response) != "invalid_token") return response
        return when (val outcome = renew(current)) {
            is Outcome.Renewed -> {
                response.close()
                chain.proceed(signed(request, outcome.token))
            }
            is Outcome.Failed -> {
                response.close()
                throw outcome.error
            }
            Outcome.Refused -> response
        }
    }

    private sealed interface Outcome {
        data class Renewed(val token: String) : Outcome

        /** The session may still be good: the server could not be asked. */
        data class Failed(val error: IOException) : Outcome

        /** The session is over. */
        data object Refused : Outcome
    }

    /** Waits for the renewal; an interrupt or cancellation stops the waiting only. */
    private fun renew(refused: Session): Outcome = try {
        renewals.submit<Outcome> { renewNow(refused) }.get()
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw InterruptedIOException("interrupted")
    } catch (e: ExecutionException) {
        throw IOException("session renewal failed", e.cause)
    }

    private fun renewNow(refused: Session): Outcome {
        val id = refused.server.id
        val stored = keeper.tokens(id) ?: return Outcome.Refused
        // Another request has already renewed the session.
        if (stored.access != refused.token) return Outcome.Renewed(stored.access)
        val refresh = stored.refresh ?: return Outcome.Refused
        val request = Request.Builder()
            .url(ApiClient.join(refused.baseUrl, "api/auth/refresh"))
            .post(OnceBody(ApiClient.json.encodeToString(RefreshRequest.serializer(), RefreshRequest(refresh))))
            .build()
        val login = try {
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) {
                    val code = errorCode(r)
                    if (r.code == 401) {
                        keeper.dropRefreshToken(id)
                        return Outcome.Refused
                    }
                    return Outcome.Failed(ApiException(r.code, code, retryAfter = retryAfter(r)))
                }
                ApiClient.json.decodeFromString(LoginResponse.serializer(), r.body?.string().orEmpty())
            }
        } catch (e: IOException) {
            return Outcome.Failed(e)
        } catch (e: IllegalArgumentException) {
            return Outcome.Failed(ApiException(200, "decode", e.message))
        }
        // Signed out, or signed in again, while the server answered: those tokens stay.
        val now = keeper.tokens(id)
        if (now != stored) return if (now == null) Outcome.Refused else Outcome.Renewed(now.access)
        keeper.saveTokens(id, SessionTokens(login.token, login.refreshToken))
        onRenewed(id, refused.token, login.token)
        return Outcome.Renewed(login.token)
    }

    private fun signed(request: Request, token: String) =
        request.newBuilder().header("Authorization", header(token)).build()

    private fun sameServer(url: HttpUrl, base: HttpUrl) =
        url.host == base.host && url.port == base.port && url.scheme == base.scheme

    private fun errorCode(response: Response): String? = runCatching {
        ApiClient.json.decodeFromString(ErrorBody.serializer(), response.peekBody(MAX_ERROR_BODY).string()).errorCode
    }.getOrNull()

    /** A body that OkHttp never sends again by itself after a lost connection. */
    private class OnceBody(text: String) : RequestBody() {
        private val bytes = text.toByteArray(Charsets.UTF_8)
        override fun contentType(): MediaType = "application/json".toMediaType()
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) {
            sink.write(bytes)
        }
    }

    private companion object {
        const val MAX_ERROR_BODY = 64L * 1024
    }
}

/** Seconds to wait before the next try, from `Retry-After` (whole seconds only). */
internal fun retryAfter(response: Response): Long? =
    response.header("Retry-After")?.trim()?.toLongOrNull()?.takeIf { it > 0 }
