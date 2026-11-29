package com.example.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class AntigravityAccount(
    val email: String,
    val displayName: String,
    val avatarUrl: String,
    val authMethod: String, // "GOOGLE_PLAY_OAUTH", "BROWSER_PKCE", "AGY_TOKEN"
    val accessToken: String,
    val refreshToken: String = "",
    val clientId: String = "",
    val expiresAtMs: Long = 0L,
    val hasGeminiScope: Boolean = false,
    val connectedAtMs: Long = System.currentTimeMillis()
)

data class AntigravityAuthUiState(
    val isSignedIn: Boolean = false,
    val isSigningIn: Boolean = false,
    val activeAccount: AntigravityAccount? = null,
    val savedAccounts: List<AntigravityAccount> = emptyList(),
    val statusMessage: String = "Not signed in — sign in with your Google Account",
    val errorMessage: String = "",
    val oauthCallbackUrl: String = "http://127.0.0.1:1235/oauth/callback",
    val customOAuthClientId: String = ""
)

/**
 * Real Google Account & Antigravity OAuth2 Manager (AntiGem-style direct in-app sign-in).
 *
 * Supports:
 * 1. Native Android Google OAuth2 via Play Services `Identity.getAuthorizationClient`
 * 2. Browser OAuth2 PKCE (S256) with local loopback callback (`http://127.0.0.1:1235/oauth/callback`)
 * 3. Direct Antigravity CLI (`agy auth login`) OAuth Bearer token import & sync
 * 4. Multi-account switching, automatic refresh token renewal, and hardware-backed Android Keystore
 *    AES-256-GCM encryption at rest (`filesDir/antigravity_accounts.enc`).
 */
object AntigravityAuthManager {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "archer_antigravity_auth_aes_key"
    private const val ACCOUNTS_FILE_NAME = "antigravity_accounts.enc"
    private const val PREFS_NAME = "archer_antigravity_auth_meta"
    private const val KEY_CUSTOM_CLIENT_ID = "custom_oauth_client_id"
    private const val KEY_ACTIVE_EMAIL = "active_account_email"

    const val OAUTH_CALLBACK_URL = "http://127.0.0.1:1235/oauth/callback"
    private const val GOOGLE_AUTH_ENDPOINT = "https://accounts.google.com/o/oauth2/v2/auth"
    private const val GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token"
    private const val GOOGLE_USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v3/userinfo"

    private const val SCOPE_EMAIL = "https://www.googleapis.com/auth/userinfo.email"
    private const val SCOPE_PROFILE = "https://www.googleapis.com/auth/userinfo.profile"
    private const val SCOPE_CLOUD_PLATFORM = "https://www.googleapis.com/auth/cloud-platform"
    private const val SCOPE_GEN_LANG = "https://www.googleapis.com/auth/generative-language.retriever"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secureRandom = SecureRandom()

    @Volatile
    private var pendingPkceState: String = ""

    @Volatile
    private var pendingPkceVerifier: String = ""

    @Volatile
    private var pendingPkceClientId: String = ""

    @Volatile
    private var pendingPlayRequestHadGeminiScope: Boolean = false

    private val _state = MutableStateFlow(AntigravityAuthUiState())
    val state: StateFlow<AntigravityAuthUiState> = _state.asStateFlow()

    private val _pendingIntentSender = MutableStateFlow<IntentSenderRequest?>(null)
    val pendingIntentSender: StateFlow<IntentSenderRequest?> = _pendingIntentSender.asStateFlow()

    private val _pendingBrowserAuthUrl = MutableStateFlow<String?>(null)
    val pendingBrowserAuthUrl: StateFlow<String?> = _pendingBrowserAuthUrl.asStateFlow()

    fun consumePendingIntentSender() {
        _pendingIntentSender.value = null
    }

    fun consumePendingBrowserAuthUrl() {
        _pendingBrowserAuthUrl.value = null
    }

    /**
     * Loads hardware-encrypted saved Google/Antigravity accounts on startup or sheet open.
     */
    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedClientId = prefs.getString(KEY_CUSTOM_CLIENT_ID, "").orEmpty().trim()
        val activeEmail = prefs.getString(KEY_ACTIVE_EMAIL, "").orEmpty().trim()
        val accounts = loadEncryptedAccounts(appCtx)
        val active = accounts.firstOrNull { it.email.equals(activeEmail, ignoreCase = true) }
            ?: accounts.firstOrNull()

        _state.update {
            it.copy(
                isSignedIn = active != null,
                activeAccount = active,
                savedAccounts = accounts,
                customOAuthClientId = savedClientId,
                statusMessage = if (active != null) {
                    "Signed in as ${active.email} (${active.authMethod})"
                } else {
                    "Not signed in — sign in with your Google Account"
                },
                errorMessage = ""
            )
        }
    }

    fun saveCustomOAuthClientId(context: Context, clientId: String) {
        val clean = clientId.trim()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM_CLIENT_ID, clean)
            .apply()
        _state.update { it.copy(customOAuthClientId = clean) }
    }

    /**
     * 1-Tap Real Google Sign-In using Android Play Services `Identity.getAuthorizationClient`.
     * Requests Google profile + Gemini/Cloud OAuth scopes; falls back gracefully to profile scopes
     * if the device/project restricts cloud scopes.
     */
    fun startGoogleSignIn(context: Context, includeGeminiCloudScope: Boolean = true) {
        val appCtx = context.applicationContext
        _state.update {
            it.copy(
                isSigningIn = true,
                statusMessage = "Connecting to Google Sign-In...",
                errorMessage = ""
            )
        }
        pendingPlayRequestHadGeminiScope = includeGeminiCloudScope

        val scopes = buildList {
            add(Scope(SCOPE_EMAIL))
            add(Scope(SCOPE_PROFILE))
            if (includeGeminiCloudScope) {
                add(Scope(SCOPE_CLOUD_PLATFORM))
            }
        }

        val request = AuthorizationRequest.builder()
            .setRequestedScopes(scopes)
            .build()

        Identity.getAuthorizationClient(appCtx)
            .authorize(request)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pendingIntent = result.pendingIntent
                    if (pendingIntent != null) {
                        _pendingIntentSender.value = IntentSenderRequest.Builder(pendingIntent.intentSender).build()
                        _state.update {
                            it.copy(statusMessage = "Approve Google Account sign-in in the popup...")
                        }
                    } else {
                        _state.update {
                            it.copy(isSigningIn = false, errorMessage = "Google sign-in consent popup unavailable.")
                        }
                    }
                } else {
                    val token = result.accessToken.orEmpty()
                    if (token.isNotBlank()) {
                        completeSignInWithAccessToken(
                            context = appCtx,
                            accessToken = token,
                            refreshToken = "",
                            clientId = "",
                            expiresInSec = 3500L,
                            authMethod = "GOOGLE_PLAY_OAUTH",
                            hasGeminiScope = includeGeminiCloudScope
                        )
                    } else {
                        _state.update {
                            it.copy(isSigningIn = false, errorMessage = "Google returned an empty access token.")
                        }
                    }
                }
            }
            .addOnFailureListener { err ->
                if (includeGeminiCloudScope) {
                    // Retry with standard email/profile scopes so Google Sign-In works even without Cloud scope approval
                    startGoogleSignIn(appCtx, includeGeminiCloudScope = false)
                } else {
                    _state.update {
                        it.copy(
                            isSigningIn = false,
                            errorMessage = "Google Sign-In failed: ${err.message ?: err.javaClass.simpleName}"
                        )
                    }
                }
            }
    }

    /**
     * Handles the ActivityResult returned by Play Services `AuthorizationClient` in `MainActivity`.
     */
    fun handleAuthorizationIntentResult(context: Context, data: Intent?) {
        val appCtx = context.applicationContext
        if (data == null) {
            _state.update {
                it.copy(
                    isSigningIn = false,
                    statusMessage = if (it.isSignedIn) "Signed in as ${it.activeAccount?.email}" else "Sign-in cancelled.",
                    errorMessage = ""
                )
            }
            return
        }

        runCatching {
            val result = Identity.getAuthorizationClient(appCtx).getAuthorizationResultFromIntent(data)
            val token = result.accessToken.orEmpty()
            if (token.isNotBlank()) {
                completeSignInWithAccessToken(
                    context = appCtx,
                    accessToken = token,
                    refreshToken = "",
                    clientId = "",
                    expiresInSec = 3500L,
                    authMethod = "GOOGLE_PLAY_OAUTH",
                    hasGeminiScope = pendingPlayRequestHadGeminiScope
                )
            } else {
                _state.update {
                    it.copy(isSigningIn = false, errorMessage = "No access token returned by Google.")
                }
            }
        }.onFailure { err ->
            if (pendingPlayRequestHadGeminiScope) {
                startGoogleSignIn(appCtx, includeGeminiCloudScope = false)
            } else {
                _state.update {
                    it.copy(
                        isSigningIn = false,
                        errorMessage = "Google Sign-In authorization failed: ${err.message ?: err.javaClass.simpleName}"
                    )
                }
            }
        }
    }

    /**
     * Launches real OAuth2 PKCE (S256) Browser Sign-In redirecting back to Archer AI's local
     * loopback Hub server (`http://127.0.0.1:1235/oauth/callback`), matching AntiGem's localhost
     * redirect flow.
     */
    fun startBrowserPkceSignIn(context: Context, oauthClientId: String): Pair<Boolean, String> {
        val appCtx = context.applicationContext
        val clientId = oauthClientId.trim()
        if (clientId.isBlank()) {
            return false to "Enter your Google Desktop/Installed OAuth Client ID first (or use 1-Tap Google Sign-In above)."
        }

        saveCustomOAuthClientId(appCtx, clientId)
        // Ensure Built-in Hub on 127.0.0.1:1235 is active to capture /oauth/callback
        if (!AntigravityHubService.isHubRunning.value || AntigravityHubService.isExternalHubMode.value) {
            AntigravityHubService.setExternalHubMode(appCtx, false)
            AntigravityHubService.startHub(appCtx, externalMode = false)
        }

        val stateBytes = ByteArray(24).also { secureRandom.nextBytes(it) }
        val verifierBytes = ByteArray(32).also { secureRandom.nextBytes(it) }
        val oauthState = Base64.encodeToString(stateBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val codeVerifier = Base64.encodeToString(verifierBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val challengeDigest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(StandardCharsets.US_ASCII))
        val codeChallenge = Base64.encodeToString(challengeDigest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

        pendingPkceState = oauthState
        pendingPkceVerifier = codeVerifier
        pendingPkceClientId = clientId

        val scopesParam = listOf(SCOPE_EMAIL, SCOPE_PROFILE, SCOPE_CLOUD_PLATFORM, SCOPE_GEN_LANG).joinToString(" ")
        val authUrl = Uri.parse(GOOGLE_AUTH_ENDPOINT).buildUpon()
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", OAUTH_CALLBACK_URL)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("scope", scopesParam)
            .appendQueryParameter("access_type", "offline")
            .appendQueryParameter("prompt", "consent select_account")
            .appendQueryParameter("state", oauthState)
            .appendQueryParameter("code_challenge", codeChallenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .build()
            .toString()

        _state.update {
            it.copy(
                isSigningIn = true,
                statusMessage = "Waiting for Google browser sign-in callback on 127.0.0.1:1235...",
                errorMessage = ""
            )
        }
        _pendingBrowserAuthUrl.value = authUrl
        return true to "Opening Google OAuth in browser..."
    }

    /**
     * Handles `GET http://127.0.0.1:1235/oauth/callback?code=...&state=...` received by
     * [AntigravityHubService]. Validates `state` in constant time and exchanges PKCE code for tokens.
     */
    fun handleLoopbackOAuthCallback(context: Context, queryString: String): Pair<Boolean, String> {
        val params = parseQueryParams(queryString)
        val error = params["error"].orEmpty()
        if (error.isNotBlank()) {
            _state.update { it.copy(isSigningIn = false, errorMessage = "Google OAuth declined: $error") }
            return false to "Google Sign-In was cancelled ($error)."
        }

        val returnedState = params["state"].orEmpty()
        val code = params["code"].orEmpty()
        val expectedState = pendingPkceState
        val verifier = pendingPkceVerifier
        val clientId = pendingPkceClientId

        if (expectedState.isBlank() || returnedState.isBlank() || code.isBlank()) {
            _state.update { it.copy(isSigningIn = false, errorMessage = "Invalid or expired OAuth callback.") }
            return false to "Invalid or expired OAuth callback."
        }

        val stateValid = MessageDigest.isEqual(
            expectedState.toByteArray(StandardCharsets.UTF_8),
            returnedState.toByteArray(StandardCharsets.UTF_8)
        )
        if (!stateValid) {
            _state.update { it.copy(isSigningIn = false, errorMessage = "OAuth state mismatch (blocked).") }
            return false to "Security check failed: OAuth state mismatch."
        }

        pendingPkceState = ""
        pendingPkceVerifier = ""

        val appCtx = context.applicationContext
        scope.launch {
            exchangePkceCodeForTokens(appCtx, code, verifier, clientId)
        }
        return true to "Authorization received! Completing sign-in inside Archer AI — you can return to the app now."
    }

    /**
     * Connects an existing real OAuth access token (e.g., copied from `agy auth login --no-browser`
     * or Google OAuth Playground) after verifying it live against Google's `userinfo` endpoint.
     */
    fun importVerifiedOAuthToken(context: Context, rawToken: String) {
        val clean = rawToken.trim().removePrefix("Bearer ").trim()
        if (clean.length < 20) {
            _state.update { it.copy(errorMessage = "Enter a valid Google / Antigravity OAuth access token.") }
            return
        }
        _state.update {
            it.copy(isSigningIn = true, statusMessage = "Verifying OAuth token with Google...", errorMessage = "")
        }
        completeSignInWithAccessToken(
            context = context.applicationContext,
            accessToken = clean,
            refreshToken = "",
            clientId = "",
            expiresInSec = 3500L,
            authMethod = "AGY_TOKEN",
            hasGeminiScope = true
        )
    }

    /**
     * Switches the active signed-in Google/Antigravity account.
     */
    fun switchAccount(context: Context, email: String) {
        val appCtx = context.applicationContext
        val accounts = _state.value.savedAccounts
        val target = accounts.firstOrNull { it.email.equals(email, ignoreCase = true) } ?: return
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_EMAIL, target.email)
            .apply()
        syncAgyOAuthTokenFile(appCtx, target)
        _state.update {
            it.copy(
                isSignedIn = true,
                activeAccount = target,
                statusMessage = "Active account: ${target.email}",
                errorMessage = ""
            )
        }
    }

    /**
     * Signs out of the active account (or a specific account) and wipes its synced CLI token file.
     */
    fun signOut(context: Context, emailToRemove: String? = null) {
        val appCtx = context.applicationContext
        val targetEmail = emailToRemove ?: _state.value.activeAccount?.email.orEmpty()
        val remaining = _state.value.savedAccounts.filterNot { it.email.equals(targetEmail, ignoreCase = true) }
        saveEncryptedAccounts(appCtx, remaining)

        val nextActive = remaining.firstOrNull()
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_EMAIL, nextActive?.email.orEmpty())
            .apply()

        if (nextActive != null) {
            syncAgyOAuthTokenFile(appCtx, nextActive)
        } else {
            runCatching { agyOAuthTokenFile(appCtx).delete() }
        }

        _state.update {
            it.copy(
                isSignedIn = nextActive != null,
                activeAccount = nextActive,
                savedAccounts = remaining,
                statusMessage = if (nextActive != null) "Switched to ${nextActive.email}" else "Signed out cleanly.",
                errorMessage = ""
            )
        }
    }

    /**
     * Returns a valid Gemini-capable OAuth Bearer token for the active account if available,
     * automatically refreshing via `refresh_token` if expired.
     */
    suspend fun getValidGeminiBearerToken(context: Context): String? = withContext(Dispatchers.IO) {
        val account = _state.value.activeAccount ?: return@withContext null
        if (!account.hasGeminiScope) return@withContext null

        val now = System.currentTimeMillis()
        if (account.accessToken.isNotBlank() && (account.expiresAtMs == 0L || now < account.expiresAtMs - 60_000L)) {
            return@withContext account.accessToken
        }

        if (account.refreshToken.isNotBlank() && account.clientId.isNotBlank()) {
            val refreshed = refreshAccessToken(context.applicationContext, account)
            if (refreshed != null) return@withContext refreshed.accessToken
        }
        account.accessToken.takeIf { it.isNotBlank() }
    }

    /**
     * Live connection test: verifies the active Google OAuth token against Google UserInfo and
     * Gemini models endpoint.
     */
    suspend fun testActiveAccountLive(context: Context): String = withContext(Dispatchers.IO) {
        val acc = _state.value.activeAccount ?: return@withContext "No signed-in account."
        val token = getValidGeminiBearerToken(context) ?: acc.accessToken
        if (token.isBlank()) return@withContext "Access token is empty — please sign in again."

        val userInfoOk = fetchGoogleProfile(token) != null
        val modelsStatus = runCatching {
            val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=5").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 5000
                readTimeout = 6000
                setRequestProperty("Authorization", "Bearer $token")
            }
            try {
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(-1)

        buildString {
            append(if (userInfoOk) "✓ Google Account verified (${acc.email})" else "✗ Google token expired — tap Sign In to refresh")
            append(" • ")
            append(
                when (modelsStatus) {
                    200 -> "✓ Gemini OAuth API live (200 OK)"
                    401, 403 -> "Gemini API requires Cloud/Gemini OAuth scope or API key (HTTP $modelsStatus)"
                    else -> "Gemini API check HTTP $modelsStatus"
                }
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // INTERNAL TOKEN EXCHANGE, PROFILE FETCH & HARDWARE-ENCRYPTED STORAGE
    // ---------------------------------------------------------------------------------------------

    private suspend fun exchangePkceCodeForTokens(
        context: Context,
        code: String,
        verifier: String,
        clientId: String
    ) = withContext(Dispatchers.IO) {
        val formBody = buildString {
            append("code=").append(URLEncoder.encode(code, "UTF-8"))
            append("&client_id=").append(URLEncoder.encode(clientId, "UTF-8"))
            append("&code_verifier=").append(URLEncoder.encode(verifier, "UTF-8"))
            append("&redirect_uri=").append(URLEncoder.encode(OAUTH_CALLBACK_URL, "UTF-8"))
            append("&grant_type=authorization_code")
        }

        val respJson = postForm(GOOGLE_TOKEN_ENDPOINT, formBody)
        if (respJson == null) {
            _state.update {
                it.copy(
                    isSigningIn = false,
                    errorMessage = "OAuth token exchange failed. Ensure your Client ID is an Android/Desktop OAuth client."
                )
            }
            return@withContext
        }

        val accessToken = respJson.optString("access_token", "").trim()
        val refreshToken = respJson.optString("refresh_token", "").trim()
        val expiresIn = respJson.optLong("expires_in", 3600L)
        if (accessToken.isBlank()) {
            _state.update { it.copy(isSigningIn = false, errorMessage = "Google did not return an access token.") }
            return@withContext
        }

        completeSignInWithAccessToken(
            context = context,
            accessToken = accessToken,
            refreshToken = refreshToken,
            clientId = clientId,
            expiresInSec = expiresIn,
            authMethod = "BROWSER_PKCE",
            hasGeminiScope = true
        )
    }

    private suspend fun refreshAccessToken(context: Context, account: AntigravityAccount): AntigravityAccount? {
        val formBody = buildString {
            append("client_id=").append(URLEncoder.encode(account.clientId, "UTF-8"))
            append("&refresh_token=").append(URLEncoder.encode(account.refreshToken, "UTF-8"))
            append("&grant_type=refresh_token")
        }
        val resp = postForm(GOOGLE_TOKEN_ENDPOINT, formBody) ?: return null
        val newToken = resp.optString("access_token", "").trim()
        val expiresIn = resp.optLong("expires_in", 3600L)
        if (newToken.isBlank()) return null

        val updated = account.copy(
            accessToken = newToken,
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
        )
        upsertAccount(context, updated)
        return updated
    }

    private fun completeSignInWithAccessToken(
        context: Context,
        accessToken: String,
        refreshToken: String,
        clientId: String,
        expiresInSec: Long,
        authMethod: String,
        hasGeminiScope: Boolean
    ) {
        scope.launch {
            val profile = fetchGoogleProfile(accessToken)
            if (profile == null) {
                _state.update {
                    it.copy(
                        isSigningIn = false,
                        errorMessage = "Could not verify Google account profile with this token."
                    )
                }
                return@launch
            }
            val email = profile.optString("email", "").trim().ifBlank { "google-user@account" }
            val name = profile.optString("name", "").trim().ifBlank { email.substringBefore('@') }
            val picture = profile.optString("picture", "").trim()

            val account = AntigravityAccount(
                email = email,
                displayName = name,
                avatarUrl = picture,
                authMethod = authMethod,
                accessToken = accessToken,
                refreshToken = refreshToken,
                clientId = clientId,
                expiresAtMs = System.currentTimeMillis() + expiresInSec * 1000L,
                hasGeminiScope = hasGeminiScope,
                connectedAtMs = System.currentTimeMillis()
            )
            upsertAccount(context, account)
        }
    }

    private fun upsertAccount(context: Context, account: AntigravityAccount) {
        val existing = loadEncryptedAccounts(context).filterNot { it.email.equals(account.email, ignoreCase = true) }
        val updatedList = listOf(account) + existing
        saveEncryptedAccounts(context, updatedList)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_EMAIL, account.email)
            .apply()
        syncAgyOAuthTokenFile(context, account)

        _state.update {
            it.copy(
                isSignedIn = true,
                isSigningIn = false,
                activeAccount = account,
                savedAccounts = updatedList,
                statusMessage = "Signed in as ${account.email}",
                errorMessage = ""
            )
        }
    }

    /**
     * Syncs the active Google OAuth credential to `linux_root/home/.gemini/antigravity-cli/antigravity-oauth-token`
     * with owner-only (`0600`) permissions, matching Antigravity CLI's credential store layout.
     */
    private fun syncAgyOAuthTokenFile(context: Context, account: AntigravityAccount) {
        runCatching {
            val tokenFile = agyOAuthTokenFile(context)
            tokenFile.parentFile?.mkdirs()
            val payload = JSONObject()
                .put("email", account.email)
                .put("auth_method", account.authMethod)
                .put("access_token", account.accessToken)
                .put("refresh_token", account.refreshToken)
                .put("expires_at_ms", account.expiresAtMs)
                .toString(2)
            tokenFile.writeText(payload, StandardCharsets.UTF_8)
            tokenFile.setReadable(false, false)
            tokenFile.setReadable(true, true)
            tokenFile.setWritable(false, false)
            tokenFile.setWritable(true, true)
        }
    }

    private fun agyOAuthTokenFile(context: Context): File =
        File(AntigravityRuntimeManager.homeDir(context), ".gemini/antigravity-cli/antigravity-oauth-token")

    private fun fetchGoogleProfile(accessToken: String): JSONObject? = runCatching {
        val conn = (URL(GOOGLE_USERINFO_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 6000
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            if (conn.responseCode != 200) return@runCatching null
            JSONObject(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun postForm(endpoint: String, formBody: String): JSONObject? = runCatching {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 6000
            readTimeout = 10000
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        }
        try {
            conn.outputStream.use { it.write(formBody.toByteArray(StandardCharsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@runCatching null
            JSONObject(conn.inputStream.bufferedReader().readText())
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun parseQueryParams(query: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        query.split('&').forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = java.net.URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = java.net.URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                out[k] = v
            }
        }
        return out
    }

    // ---------------------------------------------------------------------------------------------
    // ANDROID KEYSTORE HARDWARE-BACKED AES-256-GCM ENCRYPTION FOR OAUTH TOKENS
    // ---------------------------------------------------------------------------------------------

    private fun getOrCreateKeystoreAesKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun saveEncryptedAccounts(context: Context, accounts: List<AntigravityAccount>) {
        runCatching {
            val arr = JSONArray()
            accounts.forEach { a ->
                arr.put(
                    JSONObject()
                        .put("email", a.email)
                        .put("displayName", a.displayName)
                        .put("avatarUrl", a.avatarUrl)
                        .put("authMethod", a.authMethod)
                        .put("accessToken", a.accessToken)
                        .put("refreshToken", a.refreshToken)
                        .put("clientId", a.clientId)
                        .put("expiresAtMs", a.expiresAtMs)
                        .put("hasGeminiScope", a.hasGeminiScope)
                        .put("connectedAtMs", a.connectedAtMs)
                )
            }
            val plaintext = JSONObject().put("accounts", arr).toString().toByteArray(StandardCharsets.UTF_8)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreAesKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext)

            val envelope = JSONObject()
                .put("v", 1)
                .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .put("ct", Base64.encodeToString(ciphertext, Base64.NO_WRAP))
                .toString()

            val file = File(context.applicationContext.filesDir, ACCOUNTS_FILE_NAME)
            file.writeText(envelope, StandardCharsets.UTF_8)
            file.setReadable(false, false)
            file.setReadable(true, true)
        }
    }

    private fun loadEncryptedAccounts(context: Context): List<AntigravityAccount> {
        val file = File(context.applicationContext.filesDir, ACCOUNTS_FILE_NAME)
        if (!file.isFile) return emptyList()
        return runCatching {
            val env = JSONObject(file.readText(StandardCharsets.UTF_8))
            val iv = Base64.decode(env.getString("iv"), Base64.NO_WRAP)
            val ct = Base64.decode(env.getString("ct"), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreAesKey(), GCMParameterSpec(128, iv))
            val plain = String(cipher.doFinal(ct), StandardCharsets.UTF_8)
            val arr = JSONObject(plain).optJSONArray("accounts") ?: return@runCatching emptyList()
            val list = ArrayList<AntigravityAccount>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    AntigravityAccount(
                        email = o.optString("email", ""),
                        displayName = o.optString("displayName", ""),
                        avatarUrl = o.optString("avatarUrl", ""),
                        authMethod = o.optString("authMethod", "GOOGLE_PLAY_OAUTH"),
                        accessToken = o.optString("accessToken", ""),
                        refreshToken = o.optString("refreshToken", ""),
                        clientId = o.optString("clientId", ""),
                        expiresAtMs = o.optLong("expiresAtMs", 0L),
                        hasGeminiScope = o.optBoolean("hasGeminiScope", false),
                        connectedAtMs = o.optLong("connectedAtMs", 0L)
                    )
                )
            }
            list
        }.getOrDefault(emptyList())
    }
}
