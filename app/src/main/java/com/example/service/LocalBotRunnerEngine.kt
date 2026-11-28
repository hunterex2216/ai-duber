package com.example.service

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Shared Android Keystore AES-256-GCM Vault for encrypting sensitive user credentials
 * (Telegram Bot tokens, MCP Bearer/API tokens) strictly at rest in MODE_PRIVATE preferences.
 */
object AntigravitySecretVault {
    private const val PREFS_NAME = "archer_antigravity_vault_v1"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "archer_antigravity_aes256_v1"

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return@runCatching it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        gen.generateKey()
    }.getOrNull()

    fun saveSecret(ctx: Context, key: String, plaintext: String) {
        val clean = plaintext.trim()
        if (clean.isBlank()) {
            deleteSecret(ctx, key)
            return
        }
        val secretKey = getOrCreateKey() ?: return
        runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val enc = cipher.doFinal(clean.toByteArray(StandardCharsets.UTF_8))
            val combined = ByteArray(1 + iv.size + enc.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(enc, 0, combined, 1 + iv.size, enc.size)
            prefs(ctx).edit().putString(key, Base64.encodeToString(combined, Base64.NO_WRAP)).apply()
        }
    }

    fun readSecret(ctx: Context, key: String): String {
        val encoded = prefs(ctx).getString(key, "").orEmpty()
        if (encoded.isBlank()) return ""
        val secretKey = getOrCreateKey() ?: return ""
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

    fun deleteSecret(ctx: Context, key: String) {
        prefs(ctx).edit().remove(key).apply()
    }
}

enum class LocalBotType(val labelBn: String) {
    TELEGRAM("Telegram বট"),
    WEBHOOK("Localhost ওয়েবহুক বট"),
    SCHEDULED_AGENT("শিডিউলড এজেন্ট টাস্ক")
}

data class ManagedLocalBot(
    val id: String,
    val name: String,
    val type: LocalBotType,
    val commandOrPrompt: String,
    val intervalMinutes: Int = 5,
    val hasTokenStored: Boolean = false,
    val botUsername: String = "",
    val isRunning: Boolean = false,
    val runCount: Int = 0,
    val lastRunTime: String = "এখনো চলেনি",
    val lastStatusBn: String = "প্রস্তুত"
)

data class BotEventLog(
    val id: Long,
    val timestamp: String,
    val botName: String,
    val message: String,
    val isError: Boolean = false
)

data class LocalBotRunnerState(
    val bots: List<ManagedLocalBot> = emptyList(),
    val logs: List<BotEventLog> = emptyList()
)

/**
 * Real Localhost Bot Runner & Scheduled Background Task Engine.
 * Supports:
 * 1. Real Telegram Bot Long-Polling (`getMe` / `getUpdates` / `sendMessage`) with Keystore-encrypted BotFather tokens.
 * 2. Real Localhost Webhook Bots (`http://127.0.0.1:<port>/bot/<id>`).
 * 3. Real Scheduled Background Interval Tasks (CLI commands or Autonomous Agent goals).
 */
object LocalBotRunnerEngine {
    private const val PREFS_NAME = "archer_local_bots_meta_v1"
    private const val KEY_BOTS_JSON = "bots_json"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val runningJobs = ConcurrentHashMap<String, Job>()
    private val telegramOffsets = ConcurrentHashMap<String, Long>()
    private val logIdGen = java.util.concurrent.atomic.AtomicLong(1L)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var initialized = false

    @Volatile
    private var activeGeminiKey: String = ""

    private val _state = MutableStateFlow(LocalBotRunnerState())
    val state: StateFlow<LocalBotRunnerState> = _state.asStateFlow()

    fun ensureInitialized(context: Context, geminiApiKey: String = "") {
        if (geminiApiKey.isNotBlank()) activeGeminiKey = geminiApiKey
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val raw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_BOTS_JSON, "[]").orEmpty()
            val loaded = parseBots(appCtx, raw)
            _state.update { it.copy(bots = loaded) }
            initialized = true
        }
    }

    fun createBot(
        context: Context,
        name: String,
        type: LocalBotType,
        commandOrPrompt: String,
        intervalMinutes: Int = 5,
        telegramToken: String = ""
    ): ManagedLocalBot {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val slug = name.trim().lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").trim('_').take(16)
        val id = "${slug.ifBlank { "bot" }}_${System.currentTimeMillis() % 10000}"
        val cleanToken = telegramToken.trim()
        if (type == LocalBotType.TELEGRAM && cleanToken.isNotBlank()) {
            AntigravitySecretVault.saveSecret(appCtx, "tg_bot_token_$id", cleanToken)
        }
        val bot = ManagedLocalBot(
            id = id,
            name = name.trim().ifBlank { type.labelBn },
            type = type,
            commandOrPrompt = commandOrPrompt.trim().ifBlank {
                when (type) {
                    LocalBotType.TELEGRAM -> "তুমি Archer AI Telegram অ্যাসিস্ট্যান্ট। বাংলায় সংক্ষেপে ও সুন্দরভাবে উত্তর দাও।"
                    LocalBotType.WEBHOOK -> "sys status"
                    LocalBotType.SCHEDULED_AGENT -> "sys status"
                }
            },
            intervalMinutes = intervalMinutes.coerceIn(1, 1440),
            hasTokenStored = cleanToken.isNotBlank()
        )
        _state.update { it.copy(bots = listOf(bot) + it.bots) }
        persistBots(appCtx)
        appendBotLog(bot.name, "✅ নতুন ${type.labelBn} তৈরি হয়েছে (ID: ${bot.id})")
        return bot
    }

    fun startBot(context: Context, botIdOrName: String, geminiApiKey: String = ""): Pair<Int, String> {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx, geminiApiKey)
        val bot = findBot(botIdOrName) ?: return 1 to "বট '$botIdOrName' পাওয়া যায়নি।"
        runningJobs.remove(bot.id)?.cancel()

        return when (bot.type) {
            LocalBotType.TELEGRAM -> {
                val token = AntigravitySecretVault.readSecret(appCtx, "tg_bot_token_${bot.id}")
                if (token.isBlank()) {
                    return 1 to "❌ Telegram Bot Token সেভ করা নেই।"
                }
                updateBot(bot.id) { it.copy(isRunning = true, lastStatusBn = "🚀 Telegram Polling চালু হচ্ছে...") }
                val job = scope.launch { runTelegramPollingLoop(appCtx, bot.id) }
                runningJobs[bot.id] = job
                appendBotLog(bot.name, "🚀 Telegram Long-Polling চালু হয়েছে")
                0 to "🚀 Telegram বট '${bot.name}' চালু হয়েছে!"
            }

            LocalBotType.WEBHOOK -> {
                if (!LocalhostServerEngine.state.value.isRunning) {
                    LocalhostServerEngine.startServer(appCtx, LocalhostServerEngine.state.value.activePort)
                }
                val hookUrl = "${LocalhostServerEngine.state.value.baseUrl}/bot/${bot.id}"
                updateBot(bot.id) { it.copy(isRunning = true, lastStatusBn = "🌐 লাইভ ওয়েবহুক: $hookUrl") }
                appendBotLog(bot.name, "🌐 Webhook listening at $hookUrl")
                0 to "🌐 Webhook বট '${bot.name}' লাইভ: $hookUrl"
            }

            LocalBotType.SCHEDULED_AGENT -> {
                updateBot(bot.id) {
                    it.copy(isRunning = true, lastStatusBn = "⏰ প্রতি ${bot.intervalMinutes} মিনিটে শিডিউল চালু")
                }
                val job = scope.launch { runScheduledLoop(appCtx, bot.id) }
                runningJobs[bot.id] = job
                appendBotLog(bot.name, "⏰ Scheduled runner চালু (প্রতি ${bot.intervalMinutes} মিনিট)")
                0 to "⏰ শিডিউলড টাস্ক '${bot.name}' চালু হয়েছে (প্রতি ${bot.intervalMinutes} মিনিট)।"
            }
        }
    }

    fun stopBot(context: Context, botIdOrName: String): Pair<Int, String> {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val bot = findBot(botIdOrName) ?: return 1 to "বট '$botIdOrName' পাওয়া যায়নি।"
        runningJobs.remove(bot.id)?.cancel()
        updateBot(bot.id) { it.copy(isRunning = false, lastStatusBn = "⏹ বন্ধ আছে") }
        appendBotLog(bot.name, "⏹ বট বন্ধ করা হয়েছে")
        return 0 to "⏹ বট '${bot.name}' বন্ধ হয়েছে।"
    }

    fun runBotOnceNow(context: Context, botIdOrName: String, geminiApiKey: String = "") {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx, geminiApiKey)
        val bot = findBot(botIdOrName) ?: return
        scope.launch {
            executeBotCommand(appCtx, bot, incomingPayload = "manual_trigger")
        }
    }

    fun deleteBot(context: Context, botIdOrName: String): Pair<Int, String> {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val bot = findBot(botIdOrName) ?: return 1 to "বট '$botIdOrName' পাওয়া যায়নি।"
        runningJobs.remove(bot.id)?.cancel()
        AntigravitySecretVault.deleteSecret(appCtx, "tg_bot_token_${bot.id}")
        _state.update { it.copy(bots = it.bots.filterNot { b -> b.id == bot.id }) }
        persistBots(appCtx)
        appendBotLog(bot.name, "🗑 বট মুছে ফেলা হয়েছে")
        return 0 to "🗑 বট '${bot.name}' মুছে ফেলা হয়েছে।"
    }

    /**
     * Called directly by [LocalhostServerEngine] when `http://127.0.0.1:<port>/bot/<id>` receives a request.
     */
    fun handleIncomingWebhook(
        context: Context?,
        botId: String,
        method: String,
        query: String,
        body: String
    ): String {
        val bot = _state.value.bots.firstOrNull { it.id == botId }
            ?: return JSONObject().put("ok", false).put("error", "Bot '$botId' not found").toString(2)
        if (!bot.isRunning) {
            return JSONObject().put("ok", false).put("error", "Bot '${bot.name}' is stopped").toString(2)
        }
        val now = nowTime()
        appendBotLog(bot.name, "⚡ Webhook $method triggered (${body.take(80).ifBlank { query.take(80).ifBlank { "no payload" } }})")
        updateBot(bot.id) {
            it.copy(runCount = it.runCount + 1, lastRunTime = now, lastStatusBn = "✅ Webhook কল সফল ($now)")
        }
        if (context != null && bot.commandOrPrompt.isNotBlank()) {
            scope.launch {
                executeBotCommand(context, bot, incomingPayload = body.ifBlank { query })
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("botId", bot.id)
            .put("botName", bot.name)
            .put("triggeredAt", now)
            .put("commandDispatched", bot.commandOrPrompt)
            .toString(2)
    }

    private suspend fun runScheduledLoop(ctx: Context, botId: String) {
        while (scope.isActive) {
            val bot = _state.value.bots.firstOrNull { it.id == botId } ?: break
            if (!bot.isRunning) break
            executeBotCommand(ctx, bot, incomingPayload = "scheduled_tick")
            val waitMs = bot.intervalMinutes.coerceIn(1, 1440) * 60_000L
            delay(waitMs)
        }
    }

    private suspend fun executeBotCommand(ctx: Context, bot: ManagedLocalBot, incomingPayload: String) {
        val cmd = bot.commandOrPrompt.trim()
        val now = nowTime()
        val resultText = if (cmd.startsWith("agent ", ignoreCase = true) && activeGeminiKey.isNotBlank()) {
            val goal = cmd.removePrefix("agent ").removePrefix("AGENT ").trim()
            AutonomousAgentBrain.executeBossOrderBlocking(ctx, goal, activeGeminiKey, openTerminal = false)
        } else {
            val res = AgentTerminalEngine.executeCommand(ctx, cmd, initiatedBy = "AGENT")
            res.output.take(280)
        }
        updateBot(bot.id) {
            it.copy(
                runCount = it.runCount + 1,
                lastRunTime = now,
                lastStatusBn = "✅ রান #${it.runCount + 1} ($now): ${resultText.lines().firstOrNull().orEmpty().take(70)}"
            )
        }
        appendBotLog(bot.name, "▶ [$incomingPayload] -> ${resultText.take(180)}")
        persistBots(ctx)
    }

    private suspend fun runTelegramPollingLoop(ctx: Context, botId: String) {
        val token = AntigravitySecretVault.readSecret(ctx, "tg_bot_token_$botId")
        if (token.isBlank()) {
            updateBot(botId) { it.copy(isRunning = false, lastStatusBn = "❌ টোকেন পাওয়া যায়নি") }
            return
        }

        // Verify token via Telegram getMe
        val botUsername = runCatching {
            val req = Request.Builder().url("https://api.telegram.org/bot$token/getMe").get().build()
            httpClient.newCall(req).execute().use { resp ->
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (obj.optBoolean("ok")) obj.optJSONObject("result")?.optString("username").orEmpty() else ""
            }
        }.getOrDefault("")

        if (botUsername.isBlank()) {
            val botName = _state.value.bots.firstOrNull { it.id == botId }?.name.orEmpty()
            appendBotLog(botName, "❌ Telegram টোকেন যাচাই ব্যর্থ (getMe failed)", isError = true)
            updateBot(botId) { it.copy(isRunning = false, lastStatusBn = "❌ Telegram টোকেন সঠিক নয় বা নেট নেই") }
            return
        }

        updateBot(botId) {
            it.copy(botUsername = "@$botUsername", lastStatusBn = "✅ @$botUsername অনলাইন (Polling চলছে)")
        }
        appendBotLog("@$botUsername", "✅ Telegram বট @$botUsername কানেক্টেড!")

        while (scope.isActive) {
            val current = _state.value.bots.firstOrNull { it.id == botId } ?: break
            if (!current.isRunning) break
            try {
                val offset = telegramOffsets[botId] ?: 0L
                val url = "https://api.telegram.org/bot$token/getUpdates?timeout=20&offset=$offset"
                val req = Request.Builder().url(url).get().build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    val json = runCatching { JSONObject(raw) }.getOrNull()
                    if (resp.isSuccessful && json?.optBoolean("ok") == true) {
                        val updates = json.optJSONArray("result") ?: JSONArray()
                        for (i in 0 until updates.length()) {
                            val upd = updates.getJSONObject(i)
                            val updateId = upd.optLong("update_id", 0L)
                            if (updateId >= offset) telegramOffsets[botId] = updateId + 1L

                            val msg = upd.optJSONObject("message") ?: continue
                            val chatId = msg.optJSONObject("chat")?.optLong("id") ?: continue
                            val fromName = msg.optJSONObject("from")?.optString("first_name").orEmpty().ifBlank { "User" }
                            val text = msg.optString("text").trim()
                            if (text.isBlank()) continue

                            appendBotLog(current.name, "📩 [$fromName]: ${text.take(100)}")
                            val reply = buildTelegramReply(ctx, current, fromName, text)
                            sendTelegramMessage(token, chatId, reply)
                            val now = nowTime()
                            updateBot(botId) {
                                it.copy(
                                    runCount = it.runCount + 1,
                                    lastRunTime = now,
                                    lastStatusBn = "✅ @$botUsername • সর্বশেষ রিপ্লাই: $fromName ($now)"
                                )
                            }
                            appendBotLog(current.name, "📤 Reply -> [$fromName]: ${reply.take(100)}")
                        }
                    } else {
                        delay(4_000L)
                    }
                }
            } catch (_: Exception) {
                delay(5_000L)
            }
        }
    }

    private suspend fun buildTelegramReply(
        ctx: Context,
        bot: ManagedLocalBot,
        sender: String,
        incomingText: String
    ): String {
        val low = incomingText.lowercase(Locale.ROOT)
        return when {
            low == "/start" -> "সালাম $sender! আমি Archer AI লোকালহোস্ট বট (${bot.name})। যেকোনো প্রশ্ন করুন বা /status দেখুন।"
            low == "/ping" -> "🏓 Pong! Archer Localhost Port ${LocalhostServerEngine.state.value.activePort} active."
            low == "/status" -> {
                val res = AgentTerminalEngine.executeCommand(ctx, "sys status", initiatedBy = "AGENT")
                res.output.take(500)
            }
            activeGeminiKey.isNotBlank() -> {
                callQuickGeminiForBot(activeGeminiKey, bot.commandOrPrompt, "$sender says: $incomingText")
                    ?: "জি $sender, আপনার মেসেজ পেয়েছি: \"$incomingText\""
            }
            else -> "জি $sender, আপনার মেসেজ পেয়েছি! AI অটো-রিপ্লাইয়ের জন্য Archer AI-তে Gemini API Key দিন।"
        }
    }

    private fun callQuickGeminiForBot(apiKey: String, systemPrompt: String, userMsg: String): String? = runCatching {
        val model = GeminiModelResolver.cached?.brain?.firstOrNull() ?: "models/gemini-2.5-flash"
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userMsg)))))
        val req = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/$model:generateContent?key=$apiKey")
            .post(body.toString().toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val obj = JSONObject(resp.body?.string().orEmpty())
            obj.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                ?.trim()
                ?.take(1200)
        }
    }.getOrNull()

    private fun sendTelegramMessage(token: String, chatId: Long, text: String) {
        runCatching {
            val payload = JSONObject().put("chat_id", chatId).put("text", text).toString()
            val req = Request.Builder()
                .url("https://api.telegram.org/bot$token/sendMessage")
                .post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().close()
        }
    }

    private fun findBot(idOrName: String): ManagedLocalBot? {
        val clean = idOrName.trim()
        return _state.value.bots.firstOrNull {
            it.id.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
        } ?: _state.value.bots.firstOrNull { it.name.contains(clean, ignoreCase = true) }
    }

    private fun updateBot(id: String, transform: (ManagedLocalBot) -> ManagedLocalBot) {
        _state.update { st ->
            st.copy(bots = st.bots.map { if (it.id == id) transform(it) else it })
        }
    }

    private fun appendBotLog(botName: String, message: String, isError: Boolean = false) {
        val log = BotEventLog(
            id = logIdGen.incrementAndGet(),
            timestamp = nowTime(),
            botName = botName.ifBlank { "BOT" },
            message = message,
            isError = isError
        )
        _state.update { it.copy(logs = (listOf(log) + it.logs).take(80)) }
    }

    private fun nowTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    private fun persistBots(ctx: Context) {
        val arr = JSONArray()
        _state.value.bots.forEach { b ->
            arr.put(
                JSONObject()
                    .put("id", b.id)
                    .put("name", b.name)
                    .put("type", b.type.name)
                    .put("commandOrPrompt", b.commandOrPrompt)
                    .put("intervalMinutes", b.intervalMinutes)
                    .put("botUsername", b.botUsername)
                    .put("runCount", b.runCount)
                    .put("lastRunTime", b.lastRunTime)
            )
        }
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_BOTS_JSON, arr.toString()).apply()
    }

    private fun parseBots(ctx: Context, raw: String): List<ManagedLocalBot> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isBlank()) continue
                val type = runCatching { LocalBotType.valueOf(o.optString("type")) }.getOrDefault(LocalBotType.SCHEDULED_AGENT)
                add(
                    ManagedLocalBot(
                        id = id,
                        name = o.optString("name", type.labelBn),
                        type = type,
                        commandOrPrompt = o.optString("commandOrPrompt", "sys status"),
                        intervalMinutes = o.optInt("intervalMinutes", 5).coerceIn(1, 1440),
                        hasTokenStored = AntigravitySecretVault.readSecret(ctx, "tg_bot_token_$id").isNotBlank(),
                        botUsername = o.optString("botUsername"),
                        isRunning = false,
                        runCount = o.optInt("runCount", 0),
                        lastRunTime = o.optString("lastRunTime", "এখনো চলেনি")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    // ---------------------------------------------------------------------------------------------
    //  CLI COMMAND HANDLER (`bot ...`)
    // ---------------------------------------------------------------------------------------------

    fun handleCliCommand(context: Context, args: List<String>): Pair<Int, String> {
        ensureInitialized(context)
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)
        return when (sub) {
            "", "list", "ls" -> {
                val bots = _state.value.bots
                if (bots.isEmpty()) {
                    0 to "🤖 কোনো বট তৈরি নেই। উদাহরণ: bot create cron health_watch \"sys status\" 5"
                } else {
                    0 to buildString {
                        appendLine("🤖 MANAGED LOCAL BOTS & TASKS (${bots.size}):")
                        bots.forEach { b ->
                            val dot = if (b.isRunning) "🟢 RUNNING" else "⚪ STOPPED"
                            appendLine("  • [${b.id}] ${b.name} (${b.type.name}) — $dot • Runs: ${b.runCount}")
                        }
                    }.trimEnd()
                }
            }

            "create", "add" -> {
                val typeArg = rest.firstOrNull().orEmpty().lowercase(Locale.ROOT)
                val name = rest.getOrNull(1).orEmpty().ifBlank { "archer_bot" }
                val cmd = rest.getOrNull(2).orEmpty().ifBlank { "sys status" }
                val interval = rest.getOrNull(3)?.toIntOrNull() ?: 5
                val type = when (typeArg) {
                    "telegram", "tg" -> LocalBotType.TELEGRAM
                    "webhook", "hook" -> LocalBotType.WEBHOOK
                    else -> LocalBotType.SCHEDULED_AGENT
                }
                val token = if (type == LocalBotType.TELEGRAM) rest.getOrNull(3).orEmpty() else ""
                val created = createBot(context, name, type, cmd, interval, token)
                0 to "✅ বট তৈরি হয়েছে: ${created.name} [${created.id}] — চালু করতে: bot start ${created.id}"
            }

            "start" -> {
                val target = rest.joinToString(" ").trim()
                if (target.isBlank()) 1 to "Usage: bot start <botId|name>" else startBot(context, target)
            }

            "stop" -> {
                val target = rest.joinToString(" ").trim()
                if (target.isBlank()) 1 to "Usage: bot stop <botId|name>" else stopBot(context, target)
            }

            "run" -> {
                val target = rest.joinToString(" ").trim()
                if (target.isBlank()) 1 to "Usage: bot run <botId|name>"
                else {
                    runBotOnceNow(context, target)
                    0 to "▶ বট '$target' এখনই রান শুরু হয়েছে।"
                }
            }

            "delete", "rm" -> {
                val target = rest.joinToString(" ").trim()
                if (target.isBlank()) 1 to "Usage: bot delete <botId|name>" else deleteBot(context, target)
            }

            "logs" -> {
                val logs = _state.value.logs.take(15)
                if (logs.isEmpty()) 0 to "কোনো বট লগ নেই।"
                else 0 to logs.joinToString("\n") { "[${it.timestamp}] [${it.botName}] ${it.message}" }
            }

            else -> 1 to "Usage: bot list | create <webhook|cron|telegram> <name> <cmd> [interval|token] | start <id> | stop <id> | run <id> | logs"
        }
    }
}
