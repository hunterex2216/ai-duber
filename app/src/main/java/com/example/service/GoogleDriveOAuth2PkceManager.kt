package com.example.service

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * rclone-Style Google Drive Browser OAuth 2.0 + PKCE (S256) + Encrypted Offline Refresh Token Manager.
 *
 * Supports two real OAuth 2.0 redirect flows:
 * 1. Built-in Android OAuth Client (from google-services.json) using Custom URI Scheme deep-link
 *    (`com.googleusercontent.apps.<id>:/oauth2redirect`) with PKCE S256 & zero client secret.
 * 2. Optional Custom Desktop OAuth Client (user-configured in Drive Settings) using an ephemeral
 *    localhost loopback HTTP listener strictly bound to `127.0.0.1:<port>` (identical to rclone),
 *    which auto-bounces back to Archer AI via `archerai://oauth-done`.
 *
 * Security safeguards:
 * - Fresh cryptographic 64-char PKCE code_verifier (S256) + 32-byte CSRF state on every auth attempt.
 * - Constant-time state verification before exchanging any authorization code.
 * - Android Keystore AES-256-GCM encryption at rest for refresh tokens and optional user credentials.
 * - Zero hardcoded client secrets and zero credential logging.
 */
object GoogleDriveOAuth2PkceManager {
    private const val PREFS_NAME = "archer_drive_oauth2_secure_v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEYSTORE_ALIAS = "archer_drive_oauth_aes_v1"

    private const val KEY_ENC_REFRESH_TOKEN = "enc_refresh_token"
    private const val KEY_ENC_CUSTOM_CLIENT_ID = "enc_custom_client_id"
    private const val KEY_ENC_CUSTOM_CLIENT_SECRET = "enc_custom_client_secret"
    private const val KEY_FULL_DRIVE_SCOPE = "full_drive_scope_enabled"
    private const val KEY_AUTH_METHOD = "active_auth_method"

    private const val AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    private const val REVOKE_ENDPOINT = "https://oauth2.googleapis.com/revoke"

    /** Public Android OAuth Client ID provisioned in app/google-services.json (no client secret). */
    const val BUILTIN_ANDROID_CLIENT_ID =
        "212346871172-eupcl5qthns9lf00lctdf23knrd37hf6.apps.googleusercontent.com"

    /** Reversed-client custom URI scheme registered in AndroidManifest for instant automatic return. */
    const val BUILTIN_REDIRECT_SCHEME =
        "com.googleusercontent.apps.212346871172-eupcl5qthns9lf00lctdf23knrd37hf6"
    const val BUILTIN_REDIRECT_URI = "$BUILTIN_REDIRECT_SCHEME:/oauth2redirect"
    const val LOOPBACK_APP_RETURN_URI = "archerai://oauth-done"

    const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    const val SCOPE_DRIVE_FULL = "https://www.googleapis.com/auth/drive"

    private const val LOOPBACK_TIMEOUT_MS = 180_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secureRandom = SecureRandom()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val pendingLock = Any()

    @Volatile
    private var pendingCodeVerifier: String = ""

    @Volatile
    private var pendingStateToken: String = ""

    @Volatile
    private var pendingRedirectUri: String = ""

    @Volatile
    private var pendingClientId: String = ""

    @Volatile
    private var pendingClientSecret: String = ""

    @Volatile
    private var pendingExpiresAtMs: Long = 0L

    @Volatile
    private var activeLoopbackSocket: ServerSocket? = null

    @Volatile
    private var loopbackJob: Job? = null

    sealed class TokenExchangeResult {
        data class Success(
            val accessToken: String,
            val refreshToken: String?,
            val expiresInSec: Long
        ) : TokenExchangeResult()

        data class NetworkError(val message: String) : TokenExchangeResult()
        data class ConfigFallbackNeeded(val errorCode: String, val message: String) : TokenExchangeResult()
        data class Failure(val errorCode: String, val message: String) : TokenExchangeResult()
    }

    sealed class RefreshResult {
        data class Success(val accessToken: String, val expiresInSec: Long) : RefreshResult()
        data class TransientOffline(val message: String) : RefreshResult()
        data class Revoked(val message: String) : RefreshResult()
        data object NoRefreshToken : RefreshResult()
    }

    data class AuthLaunchSpec(
        val authUrl: String,
        val isLoopbackMode: Boolean,
        val redirectUri: String
    )

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isFullDriveScopeEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(KEY_FULL_DRIVE_SCOPE, false)

    fun setFullDriveScopeEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_FULL_DRIVE_SCOPE, enabled).apply()
    }

    fun getRequestedDriveScope(ctx: Context): String =
        if (isFullDriveScopeEnabled(ctx)) SCOPE_DRIVE_FULL else SCOPE_DRIVE_FILE

    fun getActiveAuthMethod(ctx: Context): String =
        prefs(ctx).getString(KEY_AUTH_METHOD, "NONE").orEmpty().ifBlank { "NONE" }

    fun setActiveAuthMethod(ctx: Context, method: String) {
        prefs(ctx).edit().putString(KEY_AUTH_METHOD, method).apply()
    }

    fun hasRefreshToken(ctx: Context): Boolean =
        getDecryptedString(ctx, KEY_ENC_REFRESH_TOKEN).isNotBlank()

    fun hasCustomOAuthClient(ctx: Context): Boolean =
        getCustomClientId(ctx).isNotBlank()

    fun getCustomClientId(ctx: Context): String =
        getDecryptedString(ctx, KEY_ENC_CUSTOM_CLIENT_ID).trim()

    fun saveCustomOAuthClient(ctx: Context, clientId: String, clientSecret: String) {
        val cleanId = clientId.trim()
        val cleanSecret = clientSecret.trim()
        if (cleanId.isBlank()) {
            clearCustomOAuthClient(ctx)
            return
        }
        saveEncryptedString(ctx, KEY_ENC_CUSTOM_CLIENT_ID, cleanId)
        if (cleanSecret.isNotBlank()) {
            saveEncryptedString(ctx, KEY_ENC_CUSTOM_CLIENT_SECRET, cleanSecret)
        } else {
            prefs(ctx).edit().remove(KEY_ENC_CUSTOM_CLIENT_SECRET).apply()
        }
    }

    fun clearCustomOAuthClient(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_ENC_CUSTOM_CLIENT_ID)
            .remove(KEY_ENC_CUSTOM_CLIENT_SECRET)
            .apply()
    }

    fun isExpectedOAuthCallbackUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme.orEmpty()
        val host = uri.host.orEmpty()
        val path = uri.path.orEmpty()
        return (scheme.equals(BUILTIN_REDIRECT_SCHEME, ignoreCase = true) && path.startsWith("/oauth2redirect")) ||
            (scheme.equals("archerai", ignoreCase = true) && host.equals("oauth-done", ignoreCase = true))
    }

    /**
     * Prepares a fresh PKCE (S256) + CSRF state authorization URL for Google's clean Browser OAuth screen.
     * If a custom Desktop OAuth Client ID is configured, starts an ephemeral `127.0.0.1` loopback listener
     * (exact rclone mechanism) and invokes [onLoopbackTokenResult] as soon as Google redirects back.
     */
    fun prepareBrowserAuthLaunch(
        ctx: Context,
        loginHintEmail: String = "",
        onLoopbackTokenResult: (TokenExchangeResult) -> Unit = {}
    ): AuthLaunchSpec {
        stopActiveLoopbackServer()

        val codeVerifier = generateRandomBase64Url(48)
        val codeChallenge = sha256Base64Url(codeVerifier)
        val stateToken = generateRandomBase64Url(24)

        val customClientId = getCustomClientId(ctx)
        val customSecret = getDecryptedString(ctx, KEY_ENC_CUSTOM_CLIENT_SECRET).trim()
        val useLoopback = customClientId.isNotBlank()

        val clientId: String
        val clientSecret: String
        val redirectUri: String

        if (useLoopback) {
            val serverSocket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).apply {
                soTimeout = LOOPBACK_TIMEOUT_MS
            }
            val port = serverSocket.localPort
            activeLoopbackSocket = serverSocket
            clientId = customClientId
            clientSecret = customSecret
            redirectUri = "http://127.0.0.1:$port"

            synchronized(pendingLock) {
                pendingCodeVerifier = codeVerifier
                pendingStateToken = stateToken
                pendingRedirectUri = redirectUri
                pendingClientId = clientId
                pendingClientSecret = clientSecret
                pendingExpiresAtMs = System.currentTimeMillis() + 5L * 60L * 1000L
            }

            loopbackJob = scope.launch {
                listenForSingleLoopbackCallback(
                    ctx = ctx.applicationContext,
                    serverSocket = serverSocket,
                    onResult = onLoopbackTokenResult
                )
            }
        } else {
            clientId = BUILTIN_ANDROID_CLIENT_ID
            clientSecret = ""
            redirectUri = BUILTIN_REDIRECT_URI

            synchronized(pendingLock) {
                pendingCodeVerifier = codeVerifier
                pendingStateToken = stateToken
                pendingRedirectUri = redirectUri
                pendingClientId = clientId
                pendingClientSecret = ""
                pendingExpiresAtMs = System.currentTimeMillis() + 5L * 60L * 1000L
            }
        }

        val driveScope = getRequestedDriveScope(ctx)
        val url = buildString {
            append(AUTH_ENDPOINT)
            append("?client_id=").append(urlEnc(clientId))
            append("&redirect_uri=").append(urlEnc(redirectUri))
            append("&response_type=code")
            append("&scope=").append(urlEnc(driveScope))
            append("&code_challenge=").append(urlEnc(codeChallenge))
            append("&code_challenge_method=S256")
            append("&state=").append(urlEnc(stateToken))
            if (useLoopback) {
                // Exact rclone Desktop OAuth2 parameters (http://127.0.0.1:<port>)
                append("&access_type=offline")
                append("&prompt=consent")
            } else {
                // Google Android OAuth2 custom-URI client spec (refresh token returned natively via code exchange)
                append("&prompt=select_account")
            }
            if (loginHintEmail.contains("@")) {
                append("&login_hint=").append(urlEnc(loginHintEmail.trim()))
            }
        }

        return AuthLaunchSpec(
            authUrl = url,
            isLoopbackMode = useLoopback,
            redirectUri = redirectUri
        )
    }

    /**
     * Handles the deep-link callback URI (`com.googleusercontent.apps.<id>:/oauth2redirect?code=...&state=...`).
     */
    suspend fun handleDeepLinkRedirect(ctx: Context, uri: Uri): TokenExchangeResult {
        if (uri.scheme.equals("archerai", ignoreCase = true)) {
            // Auto-return bounce from 127.0.0.1 loopback page — loopback listener already exchanged the code!
            return TokenExchangeResult.Failure("loopback_bounce_handled", "")
        }

        val error = uri.getQueryParameter("error").orEmpty().trim()
        val errorDesc = uri.getQueryParameter("error_description").orEmpty().trim()
        val code = uri.getQueryParameter("code").orEmpty().trim()
        val receivedState = uri.getQueryParameter("state").orEmpty().trim()

        if (error.isNotBlank()) {
            clearPendingAuthSession()
            return classifyOAuthError(error, errorDesc)
        }
        if (code.isBlank()) {
            clearPendingAuthSession()
            return TokenExchangeResult.Failure("missing_code", "Google থেকে authorization code পাওয়া যায়নি।")
        }

        return validateStateAndExchangeCode(ctx.applicationContext, code, receivedState)
    }

    private suspend fun listenForSingleLoopbackCallback(
        ctx: Context,
        serverSocket: ServerSocket,
        onResult: (TokenExchangeResult) -> Unit
    ) {
        try {
            val deadlineMs = System.currentTimeMillis() + LOOPBACK_TIMEOUT_MS
            while (System.currentTimeMillis() < deadlineMs && !serverSocket.isClosed) {
                val client = serverSocket.accept()
                var handledFinalCallback = false
                client.use { sock ->
                    sock.soTimeout = 10_000
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8))
                    val requestLine = reader.readLine().orEmpty()
                    var headerLines = 0
                    while (headerLines < 40) {
                        val line = reader.readLine()
                        if (line.isNullOrEmpty()) break
                        headerLines++
                    }

                    val pathWithQuery = requestLine.split(" ").getOrNull(1).orEmpty()
                    val pathOnly = pathWithQuery.substringBefore("?")
                    val query = pathWithQuery.substringAfter("?", "")
                    val params = parseQueryParams(query)
                    val error = params["error"].orEmpty()
                    val errorDesc = params["error_description"].orEmpty()
                    val code = params["code"].orEmpty()
                    val receivedState = params["state"].orEmpty()

                    // Ignore browser pre-connect empty sockets or /favicon.ico requests without killing the listener
                    if (requestLine.isBlank() || pathOnly == "/favicon.ico" || (error.isBlank() && code.isBlank())) {
                        val emptyResp = "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n"
                        runCatching {
                            sock.getOutputStream().apply {
                                write(emptyResp.toByteArray(StandardCharsets.UTF_8))
                                flush()
                            }
                        }
                        return@use
                    }

                    handledFinalCallback = true
                    val isSuccessRedirect = error.isBlank() && code.isNotBlank()
                    val htmlBody = buildLoopbackReturnHtml(isSuccess = isSuccessRedirect)
                    val bodyBytes = htmlBody.toByteArray(StandardCharsets.UTF_8)
                    val httpResponse = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: text/html; charset=UTF-8\r\n")
                        append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                        append("Cache-Control: no-store\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    val out = sock.getOutputStream()
                    out.write(httpResponse.toByteArray(StandardCharsets.UTF_8))
                    out.write(bodyBytes)
                    out.flush()

                    val result = when {
                        error.isNotBlank() -> {
                            clearPendingAuthSession()
                            classifyOAuthError(error, errorDesc)
                        }
                        else -> validateStateAndExchangeCode(ctx, code, receivedState)
                    }
                    onResult(result)
                }
                if (handledFinalCallback) return
            }
            clearPendingAuthSession()
            onResult(TokenExchangeResult.Failure("timeout", "ব্রাউজারে অনুমতি দেওয়ার সময় শেষ হয়ে গেছে — আবার চেষ্টা করুন।"))
        } catch (_: SocketTimeoutException) {
            clearPendingAuthSession()
            onResult(TokenExchangeResult.Failure("timeout", "ব্রাউজারে অনুমতি দেওয়ার সময় শেষ হয়ে গেছে — আবার চেষ্টা করুন।"))
        } catch (e: IOException) {
            if (!serverSocket.isClosed) {
                clearPendingAuthSession()
                onResult(TokenExchangeResult.NetworkError(e.message.orEmpty()))
            }
        } finally {
            runCatching { serverSocket.close() }
            if (activeLoopbackSocket === serverSocket) {
                activeLoopbackSocket = null
            }
        }
    }

    private suspend fun validateStateAndExchangeCode(
        ctx: Context,
        code: String,
        receivedState: String
    ): TokenExchangeResult {
        val verifier: String
        val expectedState: String
        val redirectUri: String
        val clientId: String
        val clientSecret: String
        val expiresAt: Long

        synchronized(pendingLock) {
            verifier = pendingCodeVerifier
            expectedState = pendingStateToken
            redirectUri = pendingRedirectUri
            clientId = pendingClientId
            clientSecret = pendingClientSecret
            expiresAt = pendingExpiresAtMs
            // One-time consumption: clear immediately
            pendingCodeVerifier = ""
            pendingStateToken = ""
            pendingRedirectUri = ""
            pendingClientId = ""
            pendingClientSecret = ""
            pendingExpiresAtMs = 0L
        }

        if (verifier.isBlank() || expectedState.isBlank() || System.currentTimeMillis() > expiresAt) {
            return TokenExchangeResult.Failure("session_expired", "অথেনটিকেশন সেশনের মেয়াদ শেষ — আবার Connect চাপুন।")
        }

        // Constant-time CSRF state check
        val stateMatches = MessageDigest.isEqual(
            expectedState.toByteArray(StandardCharsets.UTF_8),
            receivedState.toByteArray(StandardCharsets.UTF_8)
        )
        if (!stateMatches) {
            return TokenExchangeResult.Failure("state_mismatch", "নিরাপত্তা যাচাই (state) মেলেনি — আবার চেষ্টা করুন।")
        }

        return withContext(Dispatchers.IO) {
            try {
                val formBuilder = FormBody.Builder()
                    .add("grant_type", "authorization_code")
                    .add("code", code)
                    .add("client_id", clientId)
                    .add("redirect_uri", redirectUri)
                    .add("code_verifier", verifier)
                if (clientSecret.isNotBlank()) {
                    formBuilder.add("client_secret", clientSecret)
                }

                val req = Request.Builder()
                    .url(TOKEN_ENDPOINT)
                    .post(formBuilder.build())
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    if (resp.isSuccessful && json != null) {
                        val accessToken = json.optString("access_token").trim()
                        val refreshToken = json.optString("refresh_token").trim().takeIf { it.isNotBlank() }
                        val expiresIn = json.optLong("expires_in", 3500L).coerceAtLeast(300L)
                        if (accessToken.isBlank()) {
                            return@withContext TokenExchangeResult.Failure("empty_token", "Google খালি access token দিয়েছে।")
                        }
                        if (!refreshToken.isNullOrBlank()) {
                            saveEncryptedString(ctx, KEY_ENC_REFRESH_TOKEN, refreshToken)
                        }
                        setActiveAuthMethod(ctx, "BROWSER_OAUTH2")
                        TokenExchangeResult.Success(
                            accessToken = accessToken,
                            refreshToken = refreshToken,
                            expiresInSec = expiresIn
                        )
                    } else {
                        val err = json?.optString("error").orEmpty().ifBlank { "http_${resp.code}" }
                        val desc = json?.optString("error_description").orEmpty().ifBlank { "টোকেন এক্সচেঞ্জ ব্যর্থ (${resp.code})" }
                        classifyOAuthError(err, desc)
                    }
                }
            } catch (e: IOException) {
                TokenExchangeResult.NetworkError(e.message.orEmpty())
            } catch (e: Exception) {
                TokenExchangeResult.Failure("exchange_exception", e.message.orEmpty())
            }
        }
    }

    /**
     * Permanently refreshes the short-lived Drive access_token using the Keystore-encrypted offline refresh_token.
     */
    suspend fun refreshAccessTokenSilently(ctx: Context): RefreshResult {
        val refreshToken = getDecryptedString(ctx, KEY_ENC_REFRESH_TOKEN).trim()
        if (refreshToken.isBlank()) return RefreshResult.NoRefreshToken

        val customClientId = getCustomClientId(ctx)
        val clientId = customClientId.ifBlank { BUILTIN_ANDROID_CLIENT_ID }
        val clientSecret = if (customClientId.isNotBlank()) {
            getDecryptedString(ctx, KEY_ENC_CUSTOM_CLIENT_SECRET).trim()
        } else {
            ""
        }

        return withContext(Dispatchers.IO) {
            try {
                val formBuilder = FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refreshToken)
                    .add("client_id", clientId)
                if (clientSecret.isNotBlank()) {
                    formBuilder.add("client_secret", clientSecret)
                }

                val req = Request.Builder()
                    .url(TOKEN_ENDPOINT)
                    .post(formBuilder.build())
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    if (resp.isSuccessful && json != null) {
                        val newAccess = json.optString("access_token").trim()
                        val newRefresh = json.optString("refresh_token").trim()
                        val expiresIn = json.optLong("expires_in", 3500L).coerceAtLeast(300L)
                        if (newRefresh.isNotBlank()) {
                            saveEncryptedString(ctx, KEY_ENC_REFRESH_TOKEN, newRefresh)
                        }
                        if (newAccess.isNotBlank()) {
                            RefreshResult.Success(newAccess, expiresIn)
                        } else {
                            RefreshResult.TransientOffline("খালি টোকেন")
                        }
                    } else {
                        val err = json?.optString("error").orEmpty()
                        if (err.equals("invalid_grant", ignoreCase = true) || resp.code == 400 || resp.code == 401) {
                            clearRefreshTokenOnly(ctx)
                            RefreshResult.Revoked("Google Drive রিফ্রেশ টোকেনের মেয়াদ শেষ বা বাতিল হয়েছে — একবার Connect চাপুন।")
                        } else {
                            RefreshResult.TransientOffline("সার্ভার সাময়িক ব্যস্ত (${resp.code})")
                        }
                    }
                }
            } catch (e: IOException) {
                RefreshResult.TransientOffline(e.message.orEmpty())
            } catch (e: Exception) {
                RefreshResult.TransientOffline(e.message.orEmpty())
            }
        }
    }

    fun clearRefreshTokenOnly(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_ENC_REFRESH_TOKEN)
            .putString(KEY_AUTH_METHOD, "NONE")
            .apply()
    }

    fun revokeAndClearAllTokensAsync(ctx: Context) {
        val appCtx = ctx.applicationContext
        val refreshToken = getDecryptedString(appCtx, KEY_ENC_REFRESH_TOKEN).trim()
        clearRefreshTokenOnly(appCtx)
        stopActiveLoopbackServer()
        clearPendingAuthSession()
        if (refreshToken.isNotBlank()) {
            scope.launch {
                runCatching {
                    val req = Request.Builder()
                        .url(REVOKE_ENDPOINT)
                        .post(FormBody.Builder().add("token", refreshToken).build())
                        .build()
                    httpClient.newCall(req).execute().close()
                }
            }
        }
    }

    fun stopActiveLoopbackServer() {
        loopbackJob?.cancel()
        loopbackJob = null
        runCatching { activeLoopbackSocket?.close() }
        activeLoopbackSocket = null
    }

    private fun clearPendingAuthSession() {
        synchronized(pendingLock) {
            pendingCodeVerifier = ""
            pendingStateToken = ""
            pendingRedirectUri = ""
            pendingClientId = ""
            pendingClientSecret = ""
            pendingExpiresAtMs = 0L
        }
    }

    private fun classifyOAuthError(error: String, desc: String): TokenExchangeResult {
        val lowerErr = error.lowercase()
        val lowerDesc = desc.lowercase()
        return when {
            lowerErr == "access_denied" ->
                TokenExchangeResult.Failure("access_denied", "আপনি Google Drive অনুমতি বাতিল করেছেন।")
            lowerErr in setOf("invalid_request", "redirect_uri_mismatch", "unauthorized_client", "invalid_client") ||
                lowerDesc.contains("custom uri") ||
                lowerDesc.contains("redirect") ->
                TokenExchangeResult.ConfigFallbackNeeded(error, desc.ifBlank { error })
            else ->
                TokenExchangeResult.Failure(error, desc.ifBlank { error })
        }
    }

    /**
     * Static safe HTML returned only by the local 127.0.0.1 loopback server to automatically switch Chrome
     * straight back into Archer AI via `archerai://oauth-done` (zero untrusted content interpolated).
     */
    private fun buildLoopbackReturnHtml(isSuccess: Boolean): String {
        val title = if (isSuccess) "Archer AI Connected ✓" else "Archer AI Authorization Cancelled"
        val subtitle = if (isSuccess) {
            "Google Drive কানেক্ট সফল হয়েছে — এখন অটোমেটিক Archer AI অ্যাপে ফিরে যাচ্ছি..."
        } else {
            "অনুমতি বাতিল হয়েছে — Archer AI অ্যাপে ফিরে যাচ্ছি..."
        }
        val accent = if (isSuccess) "#00FF88" else "#FF4D6D"
        return """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8"/>
              <meta name="viewport" content="width=device-width,initial-scale=1"/>
              <title>$title</title>
              <style>
                body{margin:0;background:#020B06;color:#E6FFF2;font-family:sans-serif;display:flex;align-items:center;justify-content:center;min-height:100vh;text-align:center;padding:24px;}
                .card{background:#051910;border:1.5px solid $accent;border-radius:16px;padding:24px;max-width:360px;width:100%;}
                h2{margin:0 0 10px;color:$accent;font-size:20px;}
                p{margin:0 0 18px;color:#B5D8CC;font-size:14px;line-height:1.5;}
                a.btn{display:inline-block;background:$accent;color:#020B06;text-decoration:none;font-weight:700;padding:12px 22px;border-radius:10px;font-size:14px;}
              </style>
            </head>
            <body>
              <div class="card">
                <h2>$title</h2>
                <p>$subtitle</p>
                <a class="btn" href="$LOOPBACK_APP_RETURN_URI">Archer AI-তে ফিরে যান</a>
              </div>
              <script>
                setTimeout(function(){ window.location.replace("$LOOPBACK_APP_RETURN_URI"); }, 220);
              </script>
            </body>
            </html>
        """.trimIndent()
    }

    // ---------------------------------------------------------------------------------------------
    //  ANDROID KEYSTORE AES-256-GCM ENCRYPTION (Encrypted Refresh Token Storage)
    // ---------------------------------------------------------------------------------------------

    private fun getOrCreateAesKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        gen.generateKey()
    }.getOrNull()

    private fun saveEncryptedString(ctx: Context, prefKey: String, plaintext: String) {
        val secretKey = getOrCreateAesKey() ?: return
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + cipherBytes.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(cipherBytes, 0, combined, 1 + iv.size, cipherBytes.size)
            val encoded = Base64.encodeToString(combined, Base64.NO_WRAP)
            prefs(ctx).edit().putString(prefKey, encoded).apply()
        }
    }

    private fun getDecryptedString(ctx: Context, prefKey: String): String {
        val encoded = prefs(ctx).getString(prefKey, "").orEmpty()
        if (encoded.isBlank()) return ""
        val secretKey = getOrCreateAesKey() ?: return ""
        return runCatching {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size < 14) return@runCatching ""
            val ivLen = combined[0].toInt() and 0xFF
            if (ivLen !in 12..16 || combined.size <= 1 + ivLen) return@runCatching ""
            val iv = combined.copyOfRange(1, 1 + ivLen)
            val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        }.getOrDefault("")
    }

    // ---------------------------------------------------------------------------------------------
    //  CRYPTO & URL HELPERS
    // ---------------------------------------------------------------------------------------------

    private fun generateRandomBase64Url(numBytes: Int): String {
        val bytes = ByteArray(numBytes)
        secureRandom.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun sha256Base64Url(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun urlEnc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        query.split("&").forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault("")
                val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault("")
                if (k.isNotBlank()) out[k] = v
            }
        }
        return out
    }
}
