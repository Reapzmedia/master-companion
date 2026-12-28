package com.mastercompanion.data.spotify

import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import com.mastercompanion.data.Prefs
import com.mastercompanion.data.await
import com.mastercompanion.di.AppJson
import com.mastercompanion.di.AppScope
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** Login with Spotify's PKCE flow. No client secret is involved. */
@Singleton
class SpotifyAuth @Inject constructor(
    private val prefs: Prefs,
    private val http: OkHttpClient,
    @AppScope scope: CoroutineScope,
) {
    private val refreshLock = Mutex()
    private val expired = MutableStateFlow(false)

    /** Replaced by tests. */
    internal var tokenUrl = "https://accounts.spotify.com/api/token"

    val connection: StateFlow<Connection> = combine(prefs.tokens, expired) { t, exp ->
        when {
            t != null -> Connection.CONNECTED
            exp -> Connection.EXPIRED
            else -> Connection.DISCONNECTED
        }
    }.stateIn(scope, SharingStarted.Eagerly, Connection.LOADING)

    /** Opens the login page. Must be called with an Activity context. Returns false if no browser exists. */
    suspend fun startLogin(activity: Context): Boolean {
        val verifier = random(64)
        val state = random(16)
        prefs.savePendingLogin(verifier, state)
        val url = Uri.parse("https://accounts.spotify.com/authorize").buildUpon()
            .appendQueryParameter("client_id", clientId())
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge(verifier))
            .appendQueryParameter("state", state)
            .appendQueryParameter("scope", SCOPES.joinToString(" "))
            .build()
        return try {
            CustomTabsIntent.Builder().build().launchUrl(activity, url)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /** Handles the `mastercompanion://spotify/callback` redirect. Null means success. */
    suspend fun finishLogin(callback: Uri): String? {
        val pending = prefs.takePendingLogin()
        callback.getQueryParameter("error")?.let {
            return if (it == "access_denied") "Spotify login was cancelled." else "Spotify refused the login ($it)."
        }
        val code = callback.getQueryParameter("code") ?: return "Spotify did not return a login code."
        if (pending == null || pending.second != callback.getQueryParameter("state")) {
            return "That login link is no longer valid. Try connecting again."
        }
        return try {
            requestTokens(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to REDIRECT_URI,
                "code_verifier" to pending.first,
            )
            null
        } catch (e: SpotifyException) {
            e.message
        }
    }

    suspend fun logout() {
        expired.value = false
        prefs.clearTokens()
    }

    /**
     * A usable access token. [rejected] is a token the API just answered 401 to.
     * Only one refresh runs at a time: Spotify may rotate the refresh token, so two parallel
     * refreshes with the same one would log the user out.
     */
    suspend fun accessToken(rejected: String? = null): String = refreshLock.withLock {
        val t = prefs.tokens.first()
            ?: throw SpotifyException(Problem.NOT_CONNECTED, "Connect Spotify first.")
        val fresh = System.currentTimeMillis() < t.expiresAt - 60_000
        if (fresh && t.access != rejected) return t.access
        val refresh = t.refresh ?: return expire()
        requestTokens("grant_type" to "refresh_token", "refresh_token" to refresh)
    }

    suspend fun hasScope(scope: String) = prefs.tokens.first()?.scopes?.split(" ")?.contains(scope) == true

    private suspend fun requestTokens(vararg fields: Pair<String, String>): String {
        val form = FormBody.Builder().add("client_id", clientId())
        fields.forEach { (k, v) -> form.add(k, v) }
        val (status, body) = try {
            http.newCall(Request.Builder().url(tokenUrl).post(form.build()).build()).await()
                .use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            // Being offline is not being logged out: keep the tokens and try again later.
            throw SpotifyException(Problem.OFFLINE, "Can't reach Spotify. Check your internet connection.")
        }
        if (status in 200..299) {
            val token = AppJson.decodeFromString<TokenDto>(body)
            expired.value = false
            prefs.saveTokens(token.accessToken, token.refreshToken, token.expiresIn, token.scope)
            return token.accessToken
        }
        if ("invalid_grant" in body) return expire()
        throw SpotifyException(Problem.OTHER, "Spotify login failed (error $status).", status)
    }

    private suspend fun expire(): Nothing {
        expired.value = true
        prefs.clearTokens()
        throw SpotifyException(Problem.EXPIRED, "Your Spotify login expired. Connect again.")
    }

    internal suspend fun clientId() = prefs.current().spotifyClientId.ifBlank { DEFAULT_CLIENT_ID }

    private fun random(bytes: Int) = base64(ByteArray(bytes).also { SecureRandom().nextBytes(it) })

    companion object {
        const val REDIRECT_URI = "mastercompanion://spotify/callback"
        const val DEFAULT_CLIENT_ID = "5871091323a84960a2ee5b9d6cb2644f"
        const val SCOPE_PLAYLISTS = "playlist-read-private"
        val SCOPES = listOf(
            "user-read-playback-state", "user-modify-playback-state", "user-read-currently-playing",
            "user-read-recently-played", "user-library-read", "user-library-modify",
            SCOPE_PLAYLISTS, "playlist-read-collaborative",
        )

        private fun base64(b: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(b)
        fun challenge(verifier: String) =
            base64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
    }
}
