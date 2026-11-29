package com.example.service

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class QuotaHealthState {
    READY,
    ACTIVE,
    THROTTLED,
    ERROR,
    NO_KEY
}

data class ProviderQuotaSnapshot(
    val provider: AntigravityAiProvider,
    val requestsLastMinute: Int = 0,
    val rpmLimitHint: Int = 15,
    val requestsToday: Int = 0,
    val dailyLimitHint: Int = 500,
    val estimatedInputTokens: Long = 0L,
    val estimatedOutputTokens: Long = 0L,
    val avgLatencyMs: Long = 0L,
    val lastStatusCode: Int = 0,
    val cooldownUntilMs: Long = 0L,
    val health: QuotaHealthState = QuotaHealthState.READY,
    val lastModelUsed: String = ""
) {
    val rpmRatio: Float
        get() = (requestsLastMinute.toFloat() / rpmLimitHint.coerceAtLeast(1)).coerceIn(0f, 1f)

    val dailyRatio: Float
        get() = (requestsToday.toFloat() / dailyLimitHint.coerceAtLeast(1)).coerceIn(0f, 1f)

    val cooldownSecondsRemaining: Int
        get() = ((cooldownUntilMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
}

/**
 * Real instrumented Model Quota & Telemetry Tracker for Gemini, Claude, OpenAI, and OpenRouter.
 *
 * Records actual request timestamps (rolling 60-second RPM window), daily request totals,
 * character-based token throughput estimates, real measured network latency, and HTTP 429
 * rate-limit cooldown countdowns.
 */
object AntigravityQuotaTracker {

    private const val PREFS_NAME = "archer_antigravity_quota_telemetry"
    private const val KEY_DAY_STAMP = "day_stamp"

    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private val lock = Any()
    private val minuteTimestamps = mutableMapOf<AntigravityAiProvider, MutableList<Long>>()
    private val latencySamples = mutableMapOf<AntigravityAiProvider, MutableList<Long>>()

    private val _state = MutableStateFlow<Map<AntigravityAiProvider, ProviderQuotaSnapshot>>(
        defaultSnapshots()
    )
    val state: StateFlow<Map<AntigravityAiProvider, ProviderQuotaSnapshot>> = _state.asStateFlow()

    private fun defaultSnapshots(): Map<AntigravityAiProvider, ProviderQuotaSnapshot> = mapOf(
        AntigravityAiProvider.GEMINI to ProviderQuotaSnapshot(
            provider = AntigravityAiProvider.GEMINI,
            rpmLimitHint = 15,
            dailyLimitHint = 1500
        ),
        AntigravityAiProvider.CLAUDE to ProviderQuotaSnapshot(
            provider = AntigravityAiProvider.CLAUDE,
            rpmLimitHint = 20,
            dailyLimitHint = 500,
            health = QuotaHealthState.NO_KEY
        ),
        AntigravityAiProvider.OPENAI to ProviderQuotaSnapshot(
            provider = AntigravityAiProvider.OPENAI,
            rpmLimitHint = 30,
            dailyLimitHint = 1000,
            health = QuotaHealthState.NO_KEY
        ),
        AntigravityAiProvider.OPENROUTER to ProviderQuotaSnapshot(
            provider = AntigravityAiProvider.OPENROUTER,
            rpmLimitHint = 20,
            dailyLimitHint = 500,
            health = QuotaHealthState.NO_KEY
        )
    )

    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = synchronized(dayFmt) { dayFmt.format(Date()) }
        val savedDay = prefs.getString(KEY_DAY_STAMP, "")
        if (savedDay != today) {
            prefs.edit().clear().putString(KEY_DAY_STAMP, today).apply()
        }

        val routerState = AntigravityProviderRouter.state.value
        val hasGeminiAuth = AntigravityAuthManager.state.value.isSignedIn

        synchronized(lock) {
            val next = LinkedHashMap<AntigravityAiProvider, ProviderQuotaSnapshot>()
            for (provider in AntigravityAiProvider.entries) {
                val base = _state.value[provider] ?: defaultSnapshots()[provider]!!
                val daily = prefs.getInt("daily_${provider.id}", base.requestsToday)
                val inTok = prefs.getLong("in_${provider.id}", base.estimatedInputTokens)
                val outTok = prefs.getLong("out_${provider.id}", base.estimatedOutputTokens)
                val lastModel = prefs.getString("model_${provider.id}", base.lastModelUsed).orEmpty()
                val configured = when (provider) {
                    AntigravityAiProvider.GEMINI -> true // OAuth or API key
                    AntigravityAiProvider.CLAUDE -> routerState.hasClaudeKey
                    AntigravityAiProvider.OPENAI -> routerState.hasOpenAiKey
                    AntigravityAiProvider.OPENROUTER -> routerState.hasOpenRouterKey
                }
                val health = when {
                    !configured -> QuotaHealthState.NO_KEY
                    base.cooldownSecondsRemaining > 0 -> QuotaHealthState.THROTTLED
                    provider == AntigravityAiProvider.GEMINI && !hasGeminiAuth && daily == 0 -> QuotaHealthState.READY
                    else -> QuotaHealthState.READY
                }
                next[provider] = base.copy(
                    requestsToday = daily,
                    estimatedInputTokens = inTok,
                    estimatedOutputTokens = outTok,
                    lastModelUsed = lastModel,
                    health = health
                )
            }
            _state.value = next
        }
    }

    fun recordCallStart(provider: AntigravityAiProvider, model: String) {
        synchronized(lock) {
            val current = _state.value.toMutableMap()
            val prev = current[provider] ?: defaultSnapshots()[provider]!!
            current[provider] = prev.copy(
                health = QuotaHealthState.ACTIVE,
                lastModelUsed = model.removePrefix("models/")
            )
            _state.value = current
        }
    }

    fun recordCallResult(
        context: Context?,
        provider: AntigravityAiProvider,
        model: String,
        statusCode: Int,
        latencyMs: Long,
        promptChars: Int,
        responseChars: Int
    ) {
        val now = System.currentTimeMillis()
        val estIn = (promptChars / 4L).coerceAtLeast(1L)
        val estOut = (responseChars / 4L).coerceAtLeast(0L)

        synchronized(lock) {
            val stamps = minuteTimestamps.getOrPut(provider) { mutableListOf() }
            stamps.add(now)
            stamps.removeAll { now - it > 60_000L }

            val lats = latencySamples.getOrPut(provider) { mutableListOf() }
            if (latencyMs > 0L) {
                lats.add(latencyMs)
                if (lats.size > 20) lats.removeAt(0)
            }
            val avgLat = if (lats.isEmpty()) latencyMs else lats.average().toLong()

            val current = _state.value.toMutableMap()
            val prev = current[provider] ?: defaultSnapshots()[provider]!!
            val nextDaily = prev.requestsToday + 1
            val nextIn = prev.estimatedInputTokens + estIn
            val nextOut = prev.estimatedOutputTokens + estOut
            val cooldownUntil = if (statusCode == 429) now + 60_000L else prev.cooldownUntilMs
            val health = when {
                statusCode == 429 -> QuotaHealthState.THROTTLED
                statusCode in 200..299 -> QuotaHealthState.READY
                else -> QuotaHealthState.ERROR
            }
            val cleanModel = model.removePrefix("models/")
            val updated = prev.copy(
                requestsLastMinute = stamps.size,
                requestsToday = nextDaily,
                estimatedInputTokens = nextIn,
                estimatedOutputTokens = nextOut,
                avgLatencyMs = avgLat,
                lastStatusCode = statusCode,
                cooldownUntilMs = cooldownUntil,
                health = health,
                lastModelUsed = cleanModel
            )
            current[provider] = updated
            _state.value = current

            context?.applicationContext?.let { appCtx ->
                val today = synchronized(dayFmt) { dayFmt.format(Date()) }
                appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString(KEY_DAY_STAMP, today)
                    .putInt("daily_${provider.id}", nextDaily)
                    .putLong("in_${provider.id}", nextIn)
                    .putLong("out_${provider.id}", nextOut)
                    .putString("model_${provider.id}", cleanModel)
                    .apply()
            }
        }
    }

    fun snapshotForModel(modelId: String): ProviderQuotaSnapshot {
        val provider = AntigravityProviderRouter.resolveProviderForModel(modelId)
        val snap = _state.value[provider] ?: defaultSnapshots()[provider]!!
        // Refresh rolling 60s window lazily
        val now = System.currentTimeMillis()
        val liveRpm = synchronized(lock) {
            val list = minuteTimestamps[provider]
            list?.removeAll { now - it > 60_000L }
            list?.size ?: snap.requestsLastMinute
        }
        return snap.copy(requestsLastMinute = liveRpm)
    }
}

data class AgentSessionRecord(
    val id: String,
    val title: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val modelId: String,
    val messages: List<AgentChatMessage> = emptyList()
) {
    val messageCount: Int get() = messages.size
}

/**
 * Persistent Multi-Session Conversation History Store (`filesDir/antigravity_sessions.json`).
 *
 * Allows creating parallel agent sessions, switching cleanly without losing context,
 * renaming/deleting sessions, and exporting any session as Markdown for Google Drive backup.
 */
object AntigravitySessionStore {

    private const val SESSIONS_FILE_NAME = "antigravity_sessions.json"
    private const val MAX_SESSIONS = 30
    private const val MAX_MESSAGES_PER_SESSION = 60

    private val lock = Any()
    private val _sessions = MutableStateFlow<List<AgentSessionRecord>>(emptyList())
    val sessions: StateFlow<List<AgentSessionRecord>> = _sessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow("")
    val activeSessionId: StateFlow<String> = _activeSessionId.asStateFlow()

    @Volatile
    private var initialized = false

    private fun sessionsFile(context: Context): File =
        File(context.applicationContext.filesDir, SESSIONS_FILE_NAME)

    fun initialize(context: Context): AgentSessionRecord {
        val appCtx = context.applicationContext
        return synchronized(lock) {
            if (!initialized) {
                val loaded = loadFromDisk(appCtx)
                if (loaded.isNotEmpty()) {
                    _sessions.value = loaded
                    _activeSessionId.value = loaded.first().id
                } else {
                    val now = System.currentTimeMillis()
                    val fresh = AgentSessionRecord(
                        id = UUID.randomUUID().toString().take(8),
                        title = "Main Brain Session",
                        createdAtMs = now,
                        updatedAtMs = now,
                        modelId = "auto",
                        messages = emptyList()
                    )
                    _sessions.value = listOf(fresh)
                    _activeSessionId.value = fresh.id
                    saveToDisk(appCtx, listOf(fresh))
                }
                initialized = true
            }
            _sessions.value.firstOrNull { it.id == _activeSessionId.value } ?: _sessions.value.first()
        }
    }

    fun createNewSession(context: Context, title: String = ""): AgentSessionRecord {
        val appCtx = context.applicationContext
        return synchronized(lock) {
            if (!initialized) initialize(appCtx)
            val now = System.currentTimeMillis()
            val idx = _sessions.value.size + 1
            val cleanTitle = title.trim().ifBlank { "Session #$idx" }
            val created = AgentSessionRecord(
                id = UUID.randomUUID().toString().take(8),
                title = cleanTitle,
                createdAtMs = now,
                updatedAtMs = now,
                modelId = AntigravityHubService.selectedModel.value,
                messages = emptyList()
            )
            val next = (listOf(created) + _sessions.value).take(MAX_SESSIONS)
            _sessions.value = next
            _activeSessionId.value = created.id
            saveToDisk(appCtx, next)
            created
        }
    }

    fun switchSession(context: Context, sessionId: String): AgentSessionRecord? {
        val appCtx = context.applicationContext
        return synchronized(lock) {
            if (!initialized) initialize(appCtx)
            val found = _sessions.value.firstOrNull { it.id == sessionId } ?: return@synchronized null
            _activeSessionId.value = found.id
            found
        }
    }

    fun renameSession(context: Context, sessionId: String, newTitle: String) {
        val clean = newTitle.trim().take(48)
        if (clean.isBlank()) return
        val appCtx = context.applicationContext
        synchronized(lock) {
            val next = _sessions.value.map { s ->
                if (s.id == sessionId) s.copy(title = clean, updatedAtMs = System.currentTimeMillis()) else s
            }
            _sessions.value = next
            saveToDisk(appCtx, next)
        }
    }

    fun deleteSession(context: Context, sessionId: String): AgentSessionRecord {
        val appCtx = context.applicationContext
        return synchronized(lock) {
            val remaining = _sessions.value.filterNot { it.id == sessionId }
            val next = if (remaining.isEmpty()) {
                val now = System.currentTimeMillis()
                listOf(
                    AgentSessionRecord(
                        id = UUID.randomUUID().toString().take(8),
                        title = "Main Brain Session",
                        createdAtMs = now,
                        updatedAtMs = now,
                        modelId = AntigravityHubService.selectedModel.value
                    )
                )
            } else remaining
            _sessions.value = next
            if (_activeSessionId.value == sessionId || next.none { it.id == _activeSessionId.value }) {
                _activeSessionId.value = next.first().id
            }
            saveToDisk(appCtx, next)
            next.first { it.id == _activeSessionId.value }
        }
    }

    fun saveActiveSessionMessages(
        context: Context?,
        messages: List<AgentChatMessage>,
        modelId: String
    ) {
        val appCtx = context?.applicationContext ?: return
        synchronized(lock) {
            if (!initialized) initialize(appCtx)
            val activeId = _activeSessionId.value
            val now = System.currentTimeMillis()
            val bounded = messages.takeLast(MAX_MESSAGES_PER_SESSION)
            val firstUserText = bounded.firstOrNull { it.isUser }?.text?.trim().orEmpty()

            val next = _sessions.value.map { s ->
                if (s.id == activeId) {
                    val autoTitle = if ((s.title.startsWith("Session #") || s.title == "Main Brain Session") &&
                        firstUserText.isNotBlank()
                    ) {
                        firstUserText.replace('\n', ' ').take(34)
                    } else s.title
                    s.copy(
                        title = autoTitle,
                        updatedAtMs = now,
                        modelId = modelId,
                        messages = bounded
                    )
                } else s
            }.sortedByDescending { it.updatedAtMs }
            _sessions.value = next
            saveToDisk(appCtx, next)
        }
    }

    fun exportSessionMarkdown(sessionId: String): String {
        val rec = _sessions.value.firstOrNull { it.id == sessionId } ?: return ""
        return buildString {
            appendLine("# Antigravity Session: ${rec.title}")
            appendLine("- Session ID: `${rec.id}`")
            appendLine("- Model: `${rec.modelId}`")
            appendLine("- Messages: ${rec.messages.size}")
            appendLine()
            rec.messages.forEach { m ->
                val who = if (m.isUser) "User" else "Antigravity Brain (${m.modelUsed.ifBlank { rec.modelId }})"
                appendLine("### $who [${m.timestamp}]")
                appendLine(m.text)
                if (m.steps.isNotEmpty()) {
                    appendLine()
                    appendLine("> Tool trace: ${m.steps.joinToString(" -> ") { it.toolName }}")
                }
                appendLine()
            }
        }
    }

    private fun loadFromDisk(context: Context): List<AgentSessionRecord> {
        val file = sessionsFile(context)
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(StandardCharsets.UTF_8))
            val out = mutableListOf<AgentSessionRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val msgs = mutableListOf<AgentChatMessage>()
                val msgArr = obj.optJSONArray("messages")
                if (msgArr != null) {
                    for (j in 0 until msgArr.length()) {
                        val m = msgArr.optJSONObject(j) ?: continue
                        val steps = mutableListOf<AgentStepTrace>()
                        val stArr = m.optJSONArray("steps")
                        if (stArr != null) {
                            for (k in 0 until stArr.length()) {
                                val st = stArr.optJSONObject(k) ?: continue
                                steps.add(
                                    AgentStepTrace(
                                        stepIndex = st.optInt("stepIndex", k + 1),
                                        thought = st.optString("thought", ""),
                                        toolName = st.optString("toolName", ""),
                                        argsSummary = st.optString("argsSummary", ""),
                                        observation = st.optString("observation", "")
                                    )
                                )
                            }
                        }
                        msgs.add(
                            AgentChatMessage(
                                id = m.optString("id", UUID.randomUUID().toString().take(8)),
                                isUser = m.optBoolean("isUser", false),
                                text = m.optString("text", ""),
                                timestamp = m.optString("timestamp", ""),
                                modelUsed = m.optString("modelUsed", ""),
                                steps = steps,
                                mermaidBlocks = AntigravityChatArtifacts.extractMermaidBlocks(m.optString("text", "")),
                                isStreaming = false
                            )
                        )
                    }
                }
                val id = obj.optString("id", "")
                if (id.isNotBlank()) {
                    out.add(
                        AgentSessionRecord(
                            id = id,
                            title = obj.optString("title", "Session"),
                            createdAtMs = obj.optLong("createdAtMs", 0L),
                            updatedAtMs = obj.optLong("updatedAtMs", 0L),
                            modelId = obj.optString("modelId", "auto"),
                            messages = msgs
                        )
                    )
                }
            }
            out.sortedByDescending { it.updatedAtMs }
        }.getOrDefault(emptyList())
    }

    private fun saveToDisk(context: Context, list: List<AgentSessionRecord>) {
        runCatching {
            val arr = JSONArray()
            list.take(MAX_SESSIONS).forEach { s ->
                val msgArr = JSONArray()
                s.messages.takeLast(MAX_MESSAGES_PER_SESSION).forEach { m ->
                    val stArr = JSONArray()
                    m.steps.forEach { st ->
                        stArr.put(
                            JSONObject()
                                .put("stepIndex", st.stepIndex)
                                .put("thought", st.thought.take(300))
                                .put("toolName", st.toolName)
                                .put("argsSummary", st.argsSummary.take(180))
                                .put("observation", st.observation.take(300))
                        )
                    }
                    msgArr.put(
                        JSONObject()
                            .put("id", m.id)
                            .put("isUser", m.isUser)
                            .put("text", m.text.take(8000))
                            .put("timestamp", m.timestamp)
                            .put("modelUsed", m.modelUsed)
                            .put("steps", stArr)
                    )
                }
                arr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("title", s.title)
                        .put("createdAtMs", s.createdAtMs)
                        .put("updatedAtMs", s.updatedAtMs)
                        .put("modelId", s.modelId)
                        .put("messages", msgArr)
                )
            }
            val target = sessionsFile(context)
            val tmp = File(target.parentFile, "$SESSIONS_FILE_NAME.tmp")
            tmp.writeText(arr.toString(), StandardCharsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(arr.toString(), StandardCharsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
