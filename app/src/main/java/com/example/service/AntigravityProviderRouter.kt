package com.example.service

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class AntigravityAiProvider(
    val id: String,
    val displayName: String,
    val defaultModels: List<String>
) {
    GEMINI(
        id = "gemini",
        displayName = "Gemini (Google)",
        defaultModels = listOf(
            "auto",
            "gemini-2.5-pro",
            "gemini-2.5-flash",
            "gemini-2.0-flash"
        )
    ),
    CLAUDE(
        id = "claude",
        displayName = "Claude (Anthropic)",
        defaultModels = listOf(
            "claude-sonnet-4-20250514",
            "claude-3-7-sonnet-20250219",
            "claude-3-5-haiku-20241022"
        )
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI (GPT)",
        defaultModels = listOf(
            "gpt-4.1",
            "gpt-4o",
            "gpt-4o-mini",
            "o3-mini"
        )
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        defaultModels = listOf(
            "anthropic/claude-3.7-sonnet",
            "openai/gpt-4o",
            "deepseek/deepseek-r1",
            "google/gemini-2.5-pro-preview"
        )
    );

    companion object {
        fun fromId(raw: String?): AntigravityAiProvider {
            return entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: GEMINI
        }
    }
}

data class ProviderRouterState(
    val activeProvider: AntigravityAiProvider = AntigravityAiProvider.GEMINI,
    val hasClaudeKey: Boolean = false,
    val hasOpenAiKey: Boolean = false,
    val hasOpenRouterKey: Boolean = false,
    val lastTestResult: String = ""
)

/**
 * Multi-Provider AI Router & Hardware-Encrypted API Key Manager for the Antigravity Main Brain.
 *
 * Supports Gemini (via Google OAuth Bearer or API key), Claude (Anthropic Messages API),
 * OpenAI (Chat Completions), and OpenRouter (Chat Completions).
 * Non-Gemini provider keys are encrypted at rest with Android Keystore AES-256-GCM.
 */
object AntigravityProviderRouter {

    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "archer_antigravity_provider_keys_aes"
    private const val KEYS_FILE_NAME = "antigravity_provider_keys.enc"
    private const val PREFS_NAME = "archer_antigravity_provider_meta"
    private const val KEY_ACTIVE_PROVIDER = "active_provider_id"

    private const val ANTHROPIC_ENDPOINT = "https://api.anthropic.com/v1/messages"
    private const val OPENAI_ENDPOINT = "https://api.openai.com/v1/chat/completions"
    private const val OPENROUTER_ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"

    private val _state = MutableStateFlow(ProviderRouterState())
    val state: StateFlow<ProviderRouterState> = _state.asStateFlow()

    @Volatile
    private var cachedKeys: Map<String, String> = emptyMap()

    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val provider = AntigravityAiProvider.fromId(prefs.getString(KEY_ACTIVE_PROVIDER, "gemini"))
        val keys = loadEncryptedKeys(appCtx)
        cachedKeys = keys
        _state.update {
            it.copy(
                activeProvider = provider,
                hasClaudeKey = keys["claude"].orEmpty().isNotBlank(),
                hasOpenAiKey = keys["openai"].orEmpty().isNotBlank(),
                hasOpenRouterKey = keys["openrouter"].orEmpty().isNotBlank()
            )
        }
    }

    fun setActiveProvider(context: Context, provider: AntigravityAiProvider) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_PROVIDER, provider.id)
            .apply()
        _state.update { it.copy(activeProvider = provider) }
    }

    fun saveProviderApiKey(context: Context, provider: AntigravityAiProvider, rawKey: String) {
        if (provider == AntigravityAiProvider.GEMINI) return
        val appCtx = context.applicationContext
        val updated = loadEncryptedKeys(appCtx).toMutableMap()
        val clean = rawKey.trim()
        if (clean.isBlank()) {
            updated.remove(provider.id)
        } else {
            updated[provider.id] = clean
        }
        saveEncryptedKeys(appCtx, updated)
        cachedKeys = updated
        _state.update {
            it.copy(
                hasClaudeKey = updated["claude"].orEmpty().isNotBlank(),
                hasOpenAiKey = updated["openai"].orEmpty().isNotBlank(),
                hasOpenRouterKey = updated["openrouter"].orEmpty().isNotBlank()
            )
        }
    }

    fun getProviderApiKey(context: Context, provider: AntigravityAiProvider): String {
        if (cachedKeys.isEmpty()) {
            cachedKeys = loadEncryptedKeys(context.applicationContext)
        }
        return cachedKeys[provider.id].orEmpty().trim()
    }

    fun resolveProviderForModel(modelId: String): AntigravityAiProvider {
        val m = modelId.trim().lowercase()
        return when {
            m.startsWith("claude:") -> AntigravityAiProvider.CLAUDE
            m.startsWith("openai:") -> AntigravityAiProvider.OPENAI
            m.startsWith("openrouter:") -> AntigravityAiProvider.OPENROUTER
            m.startsWith("claude-") -> AntigravityAiProvider.CLAUDE
            m.startsWith("gpt-") || m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") -> AntigravityAiProvider.OPENAI
            m.contains("/") && !m.startsWith("models/") -> AntigravityAiProvider.OPENROUTER
            else -> AntigravityAiProvider.GEMINI
        }
    }

    fun stripProviderPrefix(modelId: String): String {
        return modelId.trim()
            .removePrefix("claude:")
            .removePrefix("openai:")
            .removePrefix("openrouter:")
            .removePrefix("gemini:")
    }

    fun buildCombinedModelList(discoveredGeminiModels: List<String>): List<String> {
        val st = _state.value
        val geminiList = (listOf("auto") + discoveredGeminiModels + AntigravityAiProvider.GEMINI.defaultModels)
            .map { it.removePrefix("models/") }
            .distinct()
        val extra = buildList {
            if (st.hasClaudeKey) {
                addAll(AntigravityAiProvider.CLAUDE.defaultModels.map { "claude:$it" })
            }
            if (st.hasOpenAiKey) {
                addAll(AntigravityAiProvider.OPENAI.defaultModels.map { "openai:$it" })
            }
            if (st.hasOpenRouterKey) {
                addAll(AntigravityAiProvider.OPENROUTER.defaultModels.map { "openrouter:$it" })
            }
        }
        return (geminiList + extra).distinct()
    }

    /**
     * Sends a structured JSON autonomous planning step to Claude, OpenAI, or OpenRouter.
     * Returns `Pair(modelLabel, responseText)` on HTTP 200 or `null` with error message logged via callback.
     */
    suspend fun callExternalProviderStep(
        context: Context,
        provider: AntigravityAiProvider,
        modelId: String,
        systemPrompt: String,
        userPrompt: String,
        onError: (String) -> Unit
    ): Pair<String, String>? = withContext(Dispatchers.IO) {
        val apiKey = getProviderApiKey(context, provider)
        if (apiKey.isBlank()) {
            onError("${provider.displayName} API key is not configured. Add it in the Account & Models tab.")
            return@withContext null
        }

        val cleanModel = stripProviderPrefix(modelId).ifBlank { provider.defaultModels.first() }
        AntigravityQuotaTracker.recordCallStart(provider, cleanModel)
        val startedAt = System.currentTimeMillis()
        val promptChars = systemPrompt.length + userPrompt.length
        return@withContext when (provider) {
            AntigravityAiProvider.CLAUDE -> callClaudeMessages(context, apiKey, cleanModel, systemPrompt, userPrompt, startedAt, promptChars, onError)
            AntigravityAiProvider.OPENAI -> callOpenAiCompatible(context, OPENAI_ENDPOINT, AntigravityAiProvider.OPENAI, apiKey, cleanModel, systemPrompt, userPrompt, false, startedAt, promptChars, onError)
            AntigravityAiProvider.OPENROUTER -> callOpenAiCompatible(context, OPENROUTER_ENDPOINT, AntigravityAiProvider.OPENROUTER, apiKey, cleanModel, systemPrompt, userPrompt, true, startedAt, promptChars, onError)
            AntigravityAiProvider.GEMINI -> null
        }
    }

    suspend fun testProviderLive(context: Context, provider: AntigravityAiProvider): String = withContext(Dispatchers.IO) {
        val apiKey = getProviderApiKey(context, provider)
        if (apiKey.isBlank()) return@withContext "${provider.displayName}: No API key saved."
        var err = ""
        val model = provider.defaultModels.first()
        val res = callExternalProviderStep(
            context = context,
            provider = provider,
            modelId = model,
            systemPrompt = "Reply with JSON only: {\"ok\":true}",
            userPrompt = "Ping",
            onError = { err = it }
        )
        val msg = if (res != null) {
            "✓ ${provider.displayName} live (${res.first})"
        } else {
            "✗ ${provider.displayName} failed: ${err.ifBlank { "unreachable" }}"
        }
        _state.update { it.copy(lastTestResult = msg) }
        msg
    }

    private fun callClaudeMessages(
        context: Context,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        startedAt: Long,
        promptChars: Int,
        onError: (String) -> Unit
    ): Pair<String, String>? = runCatching {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 4096)
            .put("temperature", 0.2)
            .put("system", systemPrompt)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", userPrompt)
                )
            )
            .toString()

        val conn = (URL(ANTHROPIC_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 45_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val elapsed = System.currentTimeMillis() - startedAt
            if (code != 200) {
                AntigravityQuotaTracker.recordCallResult(context, AntigravityAiProvider.CLAUDE, model, code, elapsed, promptChars, 0)
                onError("Claude HTTP $code")
                return@runCatching null
            }
            val resp = JSONObject(conn.inputStream.bufferedReader().readText())
            val content = resp.optJSONArray("content") ?: return@runCatching null
            val sb = StringBuilder()
            for (i in 0 until content.length()) {
                val block = content.optJSONObject(i) ?: continue
                if (block.optString("type") == "text") {
                    sb.append(block.optString("text", ""))
                }
            }
            val text = sb.toString().trim()
            AntigravityQuotaTracker.recordCallResult(context, AntigravityAiProvider.CLAUDE, model, 200, elapsed, promptChars, text.length)
            if (text.isBlank()) null else "claude:$model" to text
        } finally {
            conn.disconnect()
        }
    }.onFailure {
        val elapsed = System.currentTimeMillis() - startedAt
        AntigravityQuotaTracker.recordCallResult(context, AntigravityAiProvider.CLAUDE, model, 0, elapsed, promptChars, 0)
        onError(it.message ?: "Claude request failed")
    }.getOrNull()

    private fun callOpenAiCompatible(
        context: Context,
        endpoint: String,
        provider: AntigravityAiProvider,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        isOpenRouter: Boolean,
        startedAt: Long,
        promptChars: Int,
        onError: (String) -> Unit
    ): Pair<String, String>? = runCatching {
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0.2)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", userPrompt))
            )
            .toString()

        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 10_000
            readTimeout = 45_000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Authorization", "Bearer $apiKey")
            if (isOpenRouter) {
                setRequestProperty("HTTP-Referer", "https://archer-ai.local")
                setRequestProperty("X-Title", "Archer Antigravity IDE")
            }
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            val elapsed = System.currentTimeMillis() - startedAt
            if (code != 200) {
                AntigravityQuotaTracker.recordCallResult(context, provider, model, code, elapsed, promptChars, 0)
                onError("${if (isOpenRouter) "OpenRouter" else "OpenAI"} HTTP $code")
                return@runCatching null
            }
            val resp = JSONObject(conn.inputStream.bufferedReader().readText())
            val text = resp.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                .orEmpty()
                .trim()
            AntigravityQuotaTracker.recordCallResult(context, provider, model, 200, elapsed, promptChars, text.length)
            val prefix = if (isOpenRouter) "openrouter" else "openai"
            if (text.isBlank()) null else "$prefix:$model" to text
        } finally {
            conn.disconnect()
        }
    }.onFailure {
        val elapsed = System.currentTimeMillis() - startedAt
        AntigravityQuotaTracker.recordCallResult(context, provider, model, 0, elapsed, promptChars, 0)
        onError(it.message ?: "Provider request failed")
    }.getOrNull()

    // ---------------------------------------------------------------------------------------------
    // ANDROID KEYSTORE AES-256-GCM STORAGE FOR PROVIDER API KEYS
    // ---------------------------------------------------------------------------------------------

    private fun getOrCreateKeystoreSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        kg.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    private fun saveEncryptedKeys(context: Context, keys: Map<String, String>) {
        runCatching {
            val json = JSONObject()
            keys.forEach { (k, v) -> if (v.isNotBlank()) json.put(k, v) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreSecretKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(json.toString().toByteArray(StandardCharsets.UTF_8))
            val envelope = JSONObject()
                .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                .put("ct", Base64.encodeToString(ct, Base64.NO_WRAP))
            val f = File(context.filesDir, KEYS_FILE_NAME)
            f.writeText(envelope.toString(), StandardCharsets.UTF_8)
            f.setReadable(false, false)
            f.setReadable(true, true)
            f.setWritable(false, false)
            f.setWritable(true, true)
        }
    }

    private fun loadEncryptedKeys(context: Context): Map<String, String> = runCatching {
        val f = File(context.filesDir, KEYS_FILE_NAME)
        if (!f.exists()) return@runCatching emptyMap()
        val env = JSONObject(f.readText(StandardCharsets.UTF_8))
        val iv = Base64.decode(env.getString("iv"), Base64.NO_WRAP)
        val ct = Base64.decode(env.getString("ct"), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreSecretKey(), GCMParameterSpec(128, iv))
        val json = JSONObject(String(cipher.doFinal(ct), StandardCharsets.UTF_8))
        val result = HashMap<String, String>()
        val it = json.keys()
        while (it.hasNext()) {
            val k = it.next()
            result[k] = json.optString(k, "")
        }
        result
    }.getOrDefault(emptyMap())
}
