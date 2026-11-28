package com.example.service

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AntigravityHubState(
    val hubUrl: String = "http://127.0.0.1:4096",
    val isConnected: Boolean = false,
    val isLoggedIn: Boolean = false,
    val userEmail: String = "",
    val userName: String = "",
    val planTier: String = "Standalone",
    val statusBn: String = "Antigravity Hub সংযুক্ত নয় (Standalone Mode সচল)",
    val lastError: String = ""
)

/**
 * Antigravity Hub & OAuth Bridge for Archer AI.
 * Supports connecting to a local/remote Antigravity / OpenCode Hub (e.g. Termux `127.0.0.1:4096`)
 * as well as running in Standalone Mode with Gemini + Google Drive.
 */
object AntigravityHubEngine {
    private const val PREFS_NAME = "archer_antigravity_hub_prefs"
    private const val KEY_HUB_URL = "hub_url"
    private const val KEY_USER_EMAIL = "user_email"

    private val _state = MutableStateFlow(AntigravityHubState())
    val state: StateFlow<AntigravityHubState> = _state.asStateFlow()

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedUrl = prefs.getString(KEY_HUB_URL, "http://127.0.0.1:4096").orEmpty().ifBlank { "http://127.0.0.1:4096" }
        val savedEmail = prefs.getString(KEY_USER_EMAIL, "").orEmpty()
        _state.update { it.copy(hubUrl = savedUrl, userEmail = savedEmail) }
    }

    fun setHubUrl(context: Context, url: String) {
        val clean = url.trim().trimEnd('/')
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HUB_URL, clean)
            .apply()
        _state.update { it.copy(hubUrl = clean) }
    }

    suspend fun checkHubHealthAndAuth(context: Context): Boolean = withContext(Dispatchers.IO) {
        init(context)
        val base = _state.value.hubUrl.trimEnd('/')
        val healthOk = runCatching {
            val req = Request.Builder().url("$base/global/health").get().build()
            client.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)

        if (!healthOk) {
            _state.update {
                it.copy(
                    isConnected = false,
                    statusBn = "Antigravity Hub ($base) পাওয়া যায়নি — Standalone Mode চালু আছে"
                )
            }
            return@withContext false
        }

        val authJson = runCatching {
            val req = Request.Builder().url("$base/auth").get().build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
        }.getOrDefault("")

        val parsed = runCatching { JSONObject(authJson) }.getOrNull()
        val email = parsed?.optString("email", "").orEmpty()
        val name = parsed?.optString("name", "").orEmpty()
        val loggedIn = parsed?.optBoolean("authenticated", false) == true || email.isNotBlank()

        if (email.isNotBlank()) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_USER_EMAIL, email)
                .apply()
        }

        _state.update {
            it.copy(
                isConnected = true,
                isLoggedIn = loggedIn,
                userEmail = email.ifBlank { it.userEmail },
                userName = name,
                planTier = if (loggedIn) "Antigravity Hub" else "Hub Connected",
                statusBn = if (loggedIn) "✅ Antigravity Hub যুক্ত (${email.ifBlank { "Active" }})" else "🔗 Hub যুক্ত, লগইন প্রয়োজন",
                lastError = ""
            )
        }
        true
    }

    suspend fun triggerHubLogin(context: Context, providerId: String = "google"): Result<String> = withContext(Dispatchers.IO) {
        val base = _state.value.hubUrl.trimEnd('/')
        runCatching {
            val body = JSONObject().put("provider", providerId).toString()
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("$base/auth/login").post(body).build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Hub login failed (${resp.code}): $text")
                checkHubHealthAndAuth(context)
                text.ifBlank { "Login initiated" }
            }
        }
    }

    suspend fun logoutHub(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        val base = _state.value.hubUrl.trimEnd('/')
        runCatching {
            val req = Request.Builder().url("$base/auth/logout").post("{}".toRequestBody("application/json".toMediaType())).build()
            client.newCall(req).execute().close()
            _state.update {
                it.copy(
                    isLoggedIn = false,
                    userEmail = "",
                    planTier = "Standalone",
                    statusBn = "Antigravity Hub লগআউট সম্পন্ন"
                )
            }
        }
    }
}
