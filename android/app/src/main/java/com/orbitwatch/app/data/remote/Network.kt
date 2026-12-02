package com.orbitwatch.app.data.remote

import com.orbitwatch.app.data.local.SessionStore
import com.orbitwatch.app.data.local.Tokens
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/** Adds the bearer token to every request made through the authenticated client. */
@Singleton
class AuthInterceptor @Inject constructor(private val session: SessionStore) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val tokens = runBlocking { session.tokens() }
        val request = if (tokens != null) chain.request().withBearer(tokens.access) else chain.request()
        return chain.proceed(request)
    }
}

/**
 * On HTTP 401, transparently exchanges the refresh token for a new pair and replays the request once.
 * If the refresh token is rejected the session is cleared and the user falls back to guest mode.
 */
@Singleton
class TokenAuthenticator @Inject constructor(
    private val session: SessionStore,
    private val authApi: Provider<AuthApi>,
) : Authenticator {
    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null // already retried once

        synchronized(lock) {
            val current = runBlocking { session.tokens() } ?: return null
            val sentWith = response.request.header("Authorization")?.removePrefix("Bearer ")

            // Another request may already have refreshed while we waited for the lock.
            if (sentWith != null && sentWith != current.access) {
                return response.request.withBearer(current.access)
            }

            return try {
                val fresh = runBlocking { authApi.get().refresh(RefreshRequest(current.refresh)) }
                runBlocking { session.updateTokens(Tokens(fresh.accessToken, fresh.refreshToken)) }
                response.request.withBearer(fresh.accessToken)
            } catch (e: retrofit2.HttpException) {
                if (e.code() == 401) runBlocking { session.clearSession() }
                null
            } catch (e: java.io.IOException) {
                null // offline: keep the session, fail this request
            }
        }
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}

private fun Request.withBearer(token: String): Request =
    newBuilder().header("Authorization", "Bearer $token").build()
