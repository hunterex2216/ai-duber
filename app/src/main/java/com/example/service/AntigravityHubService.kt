package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.BindException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Represents a guarded agent action waiting for Hybrid Voice-First + Inline UI approval.
 */
data class PendingHubApproval(
    val id: String,
    val toolName: String,
    val title: String,
    val detail: String,
    val argumentsPreview: String,
    val voicePromptActive: Boolean = false
)

/**
 * Android 14+ Compliant Foreground Service (`foregroundServiceType="dataSync"`) running the
 * Archer Antigravity Engine Hub on `127.0.0.1:1235`.
 *
 * Dual-Mode Architecture:
 * 1. **Built-in Kotlin Hub Mode** (default): Runs a loopback HTTP Hub + HTML preview server on
 *    `127.0.0.1:1235` and executes a bounded 8-step Gemini autonomous ReAct loop calling Step 1/3
 *    local MCP tools (`http://127.0.0.1:1236/mcp`) with Hybrid Voice + Inline Ask-Before-Save guards.
 * 2. **External / Local Hub Mode**: Connects seamlessly to an already-running external `agy --hub`
 *    on `127.0.0.1:1235` (via Termux or PC SSH/ADB reverse tunnel) without claiming port `1235`.
 */
class AntigravityHubService : Service() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START_HUB
        if (action == ACTION_STOP_HUB) {
            stopHubRuntimeInternal()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildForegroundNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to promote AntigravityHubService to foreground: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        val externalRequested = intent?.getBooleanExtra(EXTRA_EXTERNAL_MODE, _isExternalHubMode.value)
            ?: _isExternalHubMode.value
        val apiKey = intent?.getStringExtra(EXTRA_GEMINI_API_KEY).orEmpty()
        if (apiKey.isNotBlank()) {
            cachedGeminiApiKey = apiKey
        }
        appContextRef = applicationContext
        _isExternalHubMode.value = externalRequested

        startHubRuntimeInternal(applicationContext, externalRequested)
        return START_STICKY
    }

    override fun onDestroy() {
        stopHubRuntimeInternal()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Archer Antigravity Engine",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps Archer Antigravity Engine Hub active for background agent tasks"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildForegroundNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val contentPending = PendingIntent.getActivity(this, 1235, openIntent, pendingFlags)

        val stopIntent = Intent(this, AntigravityHubService::class.java).apply {
            action = ACTION_STOP_HUB
        }
        val stopPending = PendingIntent.getService(this, 1236, stopIntent, pendingFlags)

        val modeText = if (_isExternalHubMode.value) {
            "External Hub Mode • 127.0.0.1:$HUB_PORT"
        } else {
            "Built-in Hub Live • 127.0.0.1:$HUB_PORT"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Archer Antigravity Engine Active")
            .setContentText(modeText)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    companion object {
        private const val TAG = "AntigravityHubService"
        private const val CHANNEL_ID = "archer_antigravity_hub_channel"
        private const val NOTIFICATION_ID = 4521

        const val HUB_HOST = "127.0.0.1"
        const val HUB_PORT = 1235
        const val HUB_PREVIEW_BASE_URL = "http://127.0.0.1:1235/preview/"
        private const val HUB_ORIGIN = "http://127.0.0.1:1235"
        private const val MCP_ENDPOINT_URL = "http://127.0.0.1:1236/mcp"
        private const val MAX_CONSOLE_LINES = 250
        private const val MAX_HTTP_HEADER_BYTES = 16 * 1024
        private const val MAX_HTTP_BODY_BYTES = 128 * 1024
        private const val MAX_PREVIEW_FILE_BYTES = 2 * 1024 * 1024
        private const val MAX_AUTONOMOUS_STEPS = 8
        private const val APPROVAL_TIMEOUT_MS = 60_000L

        private const val ACTION_START_HUB = "com.example.action.START_ANTIGRAVITY_HUB"
        private const val ACTION_STOP_HUB = "com.example.action.STOP_ANTIGRAVITY_HUB"
        private const val EXTRA_EXTERNAL_MODE = "extra_external_mode"
        private const val EXTRA_GEMINI_API_KEY = "extra_gemini_api_key"

        private val ALLOWED_MCP_TOOLS = setOf(
            "multimodal_speak",
            "multimodal_speak_and_listen",
            "multimodal_see_screen",
            "get_archer_status",
            "workspace_list_files",
            "workspace_read_file",
            "workspace_write_file",
            "android_perform_action",
            "terminal_exec",
            "browser_navigate",
            "browser_inspect_dom",
            "browser_interact",
            "adb_shell",
            "drive_read_brain_memory",
            "drive_save_brain_memory"
        )

        private val FALLBACK_PLANNER_MODELS = listOf(
            "models/gemini-2.5-flash",
            "models/gemini-3.8-flash",
            "models/gemini-3.5-flash-lite",
            "models/gemini-2.5-pro"
        )

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val hubLock = Any()
        private val approvalLock = Any()
        private val rpcSeq = AtomicInteger(1)

        @Volatile
        private var appContextRef: Context? = null

        @Volatile
        private var cachedGeminiApiKey: String = ""

        @Volatile
        private var hubSocket: ServerSocket? = null

        @Volatile
        private var hubAcceptJob: Job? = null

        @Volatile
        private var externalHealthJob: Job? = null

        @Volatile
        private var activeTaskJob: Job? = null

        @Volatile
        private var pendingApprovalDeferred: CompletableDeferred<Boolean>? = null

        private val _isHubRunning = MutableStateFlow(false)
        val isHubRunning: StateFlow<Boolean> = _isHubRunning.asStateFlow()

        private val _isExternalHubMode = MutableStateFlow(false)
        val isExternalHubMode: StateFlow<Boolean> = _isExternalHubMode.asStateFlow()

        private val _isHubHealthy = MutableStateFlow(false)
        val isHubHealthy: StateFlow<Boolean> = _isHubHealthy.asStateFlow()

        private val _isTaskRunning = MutableStateFlow(false)
        val isTaskRunning: StateFlow<Boolean> = _isTaskRunning.asStateFlow()

        private val _activeTaskLabel = MutableStateFlow("")
        val activeTaskLabel: StateFlow<String> = _activeTaskLabel.asStateFlow()

        private val _consoleLines = MutableStateFlow<List<String>>(emptyList())
        val consoleLines: StateFlow<List<String>> = _consoleLines.asStateFlow()

        private val _pendingApproval = MutableStateFlow<PendingHubApproval?>(null)
        val pendingApproval: StateFlow<PendingHubApproval?> = _pendingApproval.asStateFlow()

        private val _lastPreviewableHtmlPath = MutableStateFlow("")
        val lastPreviewableHtmlPath: StateFlow<String> = _lastPreviewableHtmlPath.asStateFlow()

        private val _selectedModel = MutableStateFlow("auto")
        val selectedModel: StateFlow<String> = _selectedModel.asStateFlow()

        private val _availableModels = MutableStateFlow(
            listOf("auto") + FALLBACK_PLANNER_MODELS.map { it.removePrefix("models/") }
        )
        val availableModels: StateFlow<List<String>> = _availableModels.asStateFlow()

        private val _chatMessages = MutableStateFlow<List<AgentChatMessage>>(emptyList())
        val chatMessages: StateFlow<List<AgentChatMessage>> = _chatMessages.asStateFlow()

        fun setSelectedModel(modelId: String) {
            val clean = modelId.trim().ifBlank { "auto" }
            _selectedModel.value = clean
            appendLog("[MODEL] Active planner model set to: $clean")
        }

        suspend fun refreshAvailableModels(context: Context) = withContext(Dispatchers.IO) {
            AntigravityProviderRouter.initialize(context)
            val key = resolveEffectiveGeminiApiKey(context)
            val oauthBearer = AntigravityAuthManager.getValidGeminiBearerToken(context).orEmpty()
            val discovered: List<String> = when {
                key.isNotBlank() -> {
                    val resolved = runCatching { GeminiModelResolver.resolve(key) }.getOrNull()
                    resolved?.brain.orEmpty().map { it.removePrefix("models/") }
                }
                oauthBearer.isNotBlank() -> {
                    fetchModelsWithOAuthBearer(oauthBearer)
                }
                else -> emptyList()
            }
            _availableModels.value = AntigravityProviderRouter.buildCombinedModelList(discovered)
        }

        private fun fetchModelsWithOAuthBearer(oauthBearer: String): List<String> = runCatching {
            val conn = (URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=30").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 8000
                setRequestProperty("Authorization", "Bearer $oauthBearer")
            }
            try {
                if (conn.responseCode != 200) return@runCatching emptyList()
                val arr = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("models")
                    ?: return@runCatching emptyList()
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val name = obj.optString("name", "").removePrefix("models/")
                        val methods = obj.optJSONArray("supportedGenerationMethods")?.toString().orEmpty()
                        if (name.startsWith("gemini-") && methods.contains("generateContent")) {
                            add(name)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())

        fun startHub(
            context: Context,
            externalMode: Boolean = _isExternalHubMode.value,
            geminiApiKey: String = ""
        ) {
            val appCtx = context.applicationContext
            appContextRef = appCtx
            if (geminiApiKey.isNotBlank()) {
                cachedGeminiApiKey = geminiApiKey
            }
            val intent = Intent(appCtx, AntigravityHubService::class.java).apply {
                action = ACTION_START_HUB
                putExtra(EXTRA_EXTERNAL_MODE, externalMode)
                putExtra(EXTRA_GEMINI_API_KEY, cachedGeminiApiKey)
            }
            ContextCompat.startForegroundService(appCtx, intent)
        }

        fun stopHub(context: Context) {
            val appCtx = context.applicationContext
            stopHubRuntimeInternal()
            runCatching {
                val intent = Intent(appCtx, AntigravityHubService::class.java).apply {
                    action = ACTION_STOP_HUB
                }
                appCtx.startService(intent)
            }
        }

        fun setExternalHubMode(context: Context, external: Boolean) {
            val changed = _isExternalHubMode.value != external
            _isExternalHubMode.value = external
            if (!changed) return
            appendLog(
                if (external) "[HUB] Switched to External Hub Mode (attaching to 127.0.0.1:$HUB_PORT)"
                else "[HUB] Switched to Built-in Kotlin Hub Mode (127.0.0.1:$HUB_PORT)"
            )
            if (_isHubRunning.value) {
                startHub(context, externalMode = external, geminiApiKey = cachedGeminiApiKey)
            }
        }

        fun initializeSessions(context: Context) {
            appContextRef = context.applicationContext
            val active = AntigravitySessionStore.initialize(context)
            if (_chatMessages.value.isEmpty() && active.messages.isNotEmpty()) {
                _chatMessages.value = active.messages
            }
            AntigravityQuotaTracker.initialize(context)
            AntigravityGitEngine.refreshStatus(context)
        }

        fun startNewSession(context: Context, title: String = "") {
            appContextRef = context.applicationContext
            if (_chatMessages.value.isNotEmpty()) {
                AntigravitySessionStore.saveActiveSessionMessages(context, _chatMessages.value, _selectedModel.value)
            }
            val created = AntigravitySessionStore.createNewSession(context, title)
            _chatMessages.value = created.messages
            appendLog("[SESSION] Started new session: ${created.title}")
        }

        fun switchSession(context: Context, sessionId: String) {
            appContextRef = context.applicationContext
            AntigravitySessionStore.saveActiveSessionMessages(context, _chatMessages.value, _selectedModel.value)
            val target = AntigravitySessionStore.switchSession(context, sessionId) ?: return
            _chatMessages.value = target.messages
            if (target.modelId.isNotBlank()) {
                _selectedModel.value = target.modelId
            }
            appendLog("[SESSION] Switched to: ${target.title}")
        }

        fun renameSession(context: Context, sessionId: String, title: String) {
            AntigravitySessionStore.renameSession(context, sessionId, title)
        }

        fun deleteSession(context: Context, sessionId: String) {
            appContextRef = context.applicationContext
            val nextActive = AntigravitySessionStore.deleteSession(context, sessionId)
            _chatMessages.value = nextActive.messages
        }

        fun revertFileDiff(context: Context, diff: FileDiffArtifact): String {
            val path = diff.filePath.trim()
            if (path.isBlank()) return "Invalid path"
            val msg = if (diff.isNewFile || diff.previousContent == null) {
                val ok = AntigravityRuntimeManager.deleteWorkspacePath(context, path)
                if (ok) "Reverted (deleted new file) $path" else "Failed to delete $path"
            } else {
                val written = AntigravityRuntimeManager.writeWorkspaceFile(context, path, diff.previousContent)
                if (written != null) "Reverted $path to pre-edit state" else "Failed to revert $path"
            }
            AntigravityGitEngine.refreshStatus(context, msg)
            appendLog("[DIFF] ↩ $msg")
            return msg
        }

        fun isTermuxInstalled(context: Context): Boolean {
            return runCatching {
                context.packageManager.getLaunchIntentForPackage("com.termux") != null
            }.getOrDefault(false)
        }

        fun launchTermuxCompanion(context: Context): Pair<Boolean, String> {
            val launchIntent = context.packageManager.getLaunchIntentForPackage("com.termux")
                ?: return Pair(false, "Termux is not installed on this device. Built-in Kotlin Engine & Wireless ADB remain ready.")
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                context.startActivity(launchIntent)
                Pair(true, "Opened Termux companion. Run `agy --hub` on 127.0.0.1:1235 to attach External Hub mode.")
            }.getOrElse {
                Pair(false, "Unable to open Termux: ${it.message}")
            }
        }

        fun clearConsole() {
            _consoleLines.value = emptyList()
            _chatMessages.value = emptyList()
            AntigravitySessionStore.saveActiveSessionMessages(appContextRef, emptyList(), _selectedModel.value)
        }

        private fun nowTimeStr(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

        private fun upsertAssistantMessage(
            assistantId: String,
            transform: (AgentChatMessage) -> AgentChatMessage
        ) {
            _chatMessages.update { list ->
                list.map { msg -> if (msg.id == assistantId) transform(msg) else msg }
            }
            val latest = _chatMessages.value
            if (latest.lastOrNull()?.isStreaming == false) {
                AntigravitySessionStore.saveActiveSessionMessages(appContextRef, latest, _selectedModel.value)
            }
        }

        fun approvePendingAction() {
            resolvePendingApproval(approved = true, source = "HUD button")
        }

        fun rejectPendingAction() {
            resolvePendingApproval(approved = false, source = "HUD button")
        }

        private fun resolvePendingApproval(approved: Boolean, source: String) {
            val deferred = synchronized(approvalLock) {
                val d = pendingApprovalDeferred
                pendingApprovalDeferred = null
                _pendingApproval.value = null
                d
            }
            if (deferred != null && !deferred.isCompleted) {
                deferred.complete(approved)
                appendLog(
                    if (approved) "[GUARD] ✅ Approved via $source."
                    else "[GUARD] ❌ Rejected via $source."
                )
            }
        }

        fun notifyHtmlWritten(relativePath: String) {
            val clean = relativePath.trim().replace('\\', '/').trimStart('/')
            if (clean.isBlank()) return
            _lastPreviewableHtmlPath.value = clean
            appendLog("[PREVIEW] 🌐 Preview ready: $clean (tap banner or open Preview tab)")
        }

        fun clearPreviewBanner() {
            _lastPreviewableHtmlPath.value = ""
        }

        fun stopCurrentTask() {
            val wasRunning = _isTaskRunning.value
            resolvePendingApproval(approved = false, source = "task stop")
            activeTaskJob?.cancel()
            activeTaskJob = null
            _isTaskRunning.value = false
            _activeTaskLabel.value = ""
            AutonomousAgentBrain.abortCurrentRun()
            if (wasRunning) {
                appendLog("[HUB] ⏹ Active agent task stopped by user.")
            }
        }

        /**
         * Probes `http://127.0.0.1:1235/health` strictly on loopback.
         */
        suspend fun checkHubHealth(): Boolean = withContext(Dispatchers.IO) {
            val healthy = runCatching {
                val conn = (URL("http://$HUB_HOST:$HUB_PORT/health").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 1500
                    readTimeout = 1500
                }
                try {
                    conn.responseCode in 200..299
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
            _isHubHealthy.value = healthy
            healthy
        }

        /**
         * Dispatches a prompt/command to the active Antigravity Hub (Built-in or External on `127.0.0.1:1235`).
         */
        fun sendTask(context: Context, prompt: String, geminiApiKey: String = "") {
            val clean = prompt.trim()
            if (clean.isBlank()) return
            val appCtx = context.applicationContext
            appContextRef = appCtx
            if (geminiApiKey.isNotBlank()) {
                cachedGeminiApiKey = geminiApiKey
            }

            if (!_isHubRunning.value) {
                startHub(appCtx, externalMode = _isExternalHubMode.value, geminiApiKey = cachedGeminiApiKey)
            }

            resolvePendingApproval(approved = false, source = "new task")
            activeTaskJob?.cancel()

            val userMsgId = "usr_${System.currentTimeMillis()}_${rpcSeq.getAndIncrement()}"
            val assistantMsgId = "ast_${System.currentTimeMillis()}_${rpcSeq.getAndIncrement()}"
            val ts = nowTimeStr()
            _chatMessages.update { cur ->
                (cur + AgentChatMessage(
                    id = userMsgId,
                    isUser = true,
                    text = clean,
                    timestamp = ts
                ) + AgentChatMessage(
                    id = assistantMsgId,
                    isUser = false,
                    text = "Thinking & planning...",
                    timestamp = ts,
                    modelUsed = _selectedModel.value,
                    isStreaming = true
                )).takeLast(60)
            }

            activeTaskJob = scope.launch {
                _isTaskRunning.value = true
                _activeTaskLabel.value = clean.take(64)
                appendLog("[TASK] ▶ $clean")
                try {
                    if (_isExternalHubMode.value) {
                        val reply = dispatchToExternalHub(clean)
                        upsertAssistantMessage(assistantMsgId) {
                            it.copy(
                                text = reply,
                                mermaidBlocks = AntigravityChatArtifacts.extractMermaidBlocks(reply),
                                isStreaming = false
                            )
                        }
                    } else {
                        executeInBuiltInHub(appCtx, clean, assistantMsgId)
                    }
                } catch (_: CancellationException) {
                    appendLog("[HUB] Task cancelled.")
                    upsertAssistantMessage(assistantMsgId) {
                        it.copy(text = "⏹ Task cancelled by user.", isStreaming = false)
                    }
                } catch (e: Exception) {
                    val errText = "Task error: ${e.message ?: e.javaClass.simpleName}"
                    appendLog("[ERR] $errText")
                    upsertAssistantMessage(assistantMsgId) {
                        it.copy(text = errText, isStreaming = false)
                    }
                } finally {
                    synchronized(approvalLock) {
                        pendingApprovalDeferred?.cancel()
                        pendingApprovalDeferred = null
                        _pendingApproval.value = null
                    }
                    _isTaskRunning.value = false
                    _activeTaskLabel.value = ""
                }
            }
        }

        /**
         * Hybrid Voice Delegation Entrypoint called directly by `MultimodalLiveService` when
         * the user asks for coding, ADB/device automation, browser tasks, shell execution, or
         * Google Drive Brain memory operations. Runs the full Antigravity Main Brain loop and
         * returns the concise summary so Multimodal Live speaks it naturally.
         */
        suspend fun executeDelegatedVoiceTask(
            context: Context,
            goal: String,
            geminiApiKey: String = ""
        ): String = withContext(Dispatchers.IO) {
            val clean = goal.trim()
            if (clean.isBlank()) return@withContext "Empty delegated goal."
            val appCtx = context.applicationContext
            appContextRef = appCtx
            if (geminiApiKey.isNotBlank()) {
                cachedGeminiApiKey = geminiApiKey
            }
            AntigravityAuthManager.initialize(appCtx)
            AntigravityProviderRouter.initialize(appCtx)
            AntigravityAdbBridge.initialize(appCtx)
            ArcherMultimodalMcpServer.start(appCtx)
            if (!_isHubRunning.value) {
                startHub(appCtx, externalMode = _isExternalHubMode.value, geminiApiKey = cachedGeminiApiKey)
            }

            val userMsgId = "usr_voice_${System.currentTimeMillis()}_${rpcSeq.getAndIncrement()}"
            val assistantMsgId = "ast_voice_${System.currentTimeMillis()}_${rpcSeq.getAndIncrement()}"
            val ts = nowTimeStr()
            _chatMessages.update { cur ->
                (cur + AgentChatMessage(
                    id = userMsgId,
                    isUser = true,
                    text = "🎙️ $clean",
                    timestamp = ts
                ) + AgentChatMessage(
                    id = assistantMsgId,
                    isUser = false,
                    text = "Antigravity Main Brain running delegated voice task...",
                    timestamp = ts,
                    modelUsed = _selectedModel.value,
                    isStreaming = true
                )).takeLast(60)
            }

            _isTaskRunning.value = true
            _activeTaskLabel.value = "🎙️ ${clean.take(54)}"
            appendLog("[LIVE->BRAIN] 🎙️ Delegated voice task: $clean")
            try {
                if (_isExternalHubMode.value) {
                    val reply = dispatchToExternalHub(clean)
                    upsertAssistantMessage(assistantMsgId) {
                        it.copy(
                            text = reply,
                            mermaidBlocks = AntigravityChatArtifacts.extractMermaidBlocks(reply),
                            isStreaming = false
                        )
                    }
                    reply
                } else {
                    val token = ArcherMultimodalMcpServer.getOrCreateBearerToken(appCtx)
                    runAutonomousReActLoop(
                        context = appCtx,
                        userPrompt = clean,
                        bearerToken = token,
                        assistantMsgId = assistantMsgId,
                        autoSpeakSummary = false // Multimodal Live speaks the returned tool result directly
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = "Antigravity Brain error: ${e.message ?: e.javaClass.simpleName}"
                appendLog("[ERR] $err")
                upsertAssistantMessage(assistantMsgId) { it.copy(text = err, isStreaming = false) }
                err
            } finally {
                _isTaskRunning.value = false
                _activeTaskLabel.value = ""
            }
        }

        // -----------------------------------------------------------------------------------------
        // INTERNAL HUB RUNTIME (STRICTLY LOOPBACK 127.0.0.1:1235)
        // -----------------------------------------------------------------------------------------

        private fun startHubRuntimeInternal(context: Context, externalMode: Boolean) {
            synchronized(hubLock) {
                stopSocketsAndPollersLocked()
                AntigravityRuntimeManager.refreshStatus(context)
                ArcherMultimodalMcpServer.start(context)

                if (externalMode) {
                    _isHubRunning.value = true
                    appendLog("[HUB] External Hub Mode active — monitoring http://$HUB_HOST:$HUB_PORT")
                    externalHealthJob = scope.launch {
                        while (isActive) {
                            val ok = checkHubHealth()
                            delay(if (ok) 6000L else 3500L)
                        }
                    }
                    return
                }

                // Built-in Hub Mode: bind strictly to 127.0.0.1:1235
                val loopback = InetAddress.getLoopbackAddress()
                val bound = try {
                    ServerSocket(HUB_PORT, 32, loopback)
                } catch (_: BindException) {
                    _isHubRunning.value = true
                    _isExternalHubMode.value = true
                    appendLog("[HUB] Port $HUB_PORT already active — auto-attaching in External Hub Mode.")
                    externalHealthJob = scope.launch { checkHubHealth() }
                    return
                } catch (e: Exception) {
                    _isHubRunning.value = false
                    _isHubHealthy.value = false
                    appendLog("[ERR] Unable to bind 127.0.0.1:$HUB_PORT (${e.message})")
                    return
                }

                hubSocket = bound
                _isHubRunning.value = true
                _isHubHealthy.value = true
                appendLog("[HUB] 🟢 Built-in Antigravity Hub live on http://$HUB_HOST:$HUB_PORT (Preview + ReAct Loop)")
                appendLog("[MCP] Auto-linked to Archer Multimodal MCP (http://127.0.0.1:1236/mcp)")

                hubAcceptJob = scope.launch {
                    while (isActive) {
                        val client = try {
                            bound.accept()
                        } catch (_: IOException) {
                            break
                        }
                        scope.launch {
                            handleBuiltInHubHttpClient(context, client)
                        }
                    }
                }
            }
        }

        private fun stopHubRuntimeInternal() {
            resolvePendingApproval(approved = false, source = "hub stop")
            activeTaskJob?.cancel()
            activeTaskJob = null
            _isTaskRunning.value = false
            _activeTaskLabel.value = ""
            synchronized(hubLock) {
                stopSocketsAndPollersLocked()
            }
            _isHubRunning.value = false
            _isHubHealthy.value = false
            appendLog("[HUB] ⏹ Antigravity Hub stopped.")
        }

        private fun stopSocketsAndPollersLocked() {
            externalHealthJob?.cancel()
            externalHealthJob = null
            hubAcceptJob?.cancel()
            hubAcceptJob = null
            runCatching { hubSocket?.close() }
            hubSocket = null
        }

        // -----------------------------------------------------------------------------------------
        // BUILT-IN HUB AUTONOMOUS 8-STEP REACT LOOP + HYBRID VOICE/INLINE GUARD
        // -----------------------------------------------------------------------------------------

        private suspend fun executeInBuiltInHub(
            context: Context,
            prompt: String,
            assistantMsgId: String
        ) {
            val lower = prompt.lowercase(Locale.ROOT).trim()
            val token = ArcherMultimodalMcpServer.getOrCreateBearerToken(context)

            fun finishDirectTool(toolLabel: String, resultText: String) {
                appendLog("[OK] ${resultText.take(900)}")
                upsertAssistantMessage(assistantMsgId) {
                    it.copy(
                        text = resultText,
                        modelUsed = "MCP Direct",
                        steps = listOf(AgentStepTrace(1, "Direct MCP command", toolLabel, prompt, resultText.take(400))),
                        mermaidBlocks = AntigravityChatArtifacts.extractMermaidBlocks(resultText),
                        isStreaming = false
                    )
                }
            }

            when {
                lower == "/status" || lower == "status" || lower == "get_archer_status" -> {
                    appendLog("[MCP] Calling get_archer_status -> 127.0.0.1:1236/mcp")
                    finishDirectTool("get_archer_status", callLocalArcherMcpTool(token, "get_archer_status", JSONObject()))
                }

                lower == "/files" || lower == "/ls" -> {
                    appendLog("[MCP] Calling workspace_list_files -> 127.0.0.1:1236/mcp")
                    finishDirectTool("workspace_list_files", callLocalArcherMcpTool(token, "workspace_list_files", JSONObject()))
                }

                lower == "/dom" -> {
                    appendLog("[MCP] Calling browser_inspect_dom -> 127.0.0.1:1236/mcp")
                    finishDirectTool("browser_inspect_dom", callLocalArcherMcpTool(token, "browser_inspect_dom", JSONObject()))
                }

                lower.startsWith("/sh ") -> {
                    val cmd = prompt.substringAfter(" ").trim()
                    appendLog("[MCP] Calling terminal_exec -> 127.0.0.1:1236/mcp")
                    finishDirectTool("terminal_exec", callLocalArcherMcpTool(token, "terminal_exec", JSONObject().put("command", cmd)))
                }

                lower.startsWith("/see") || lower == "see screen" || lower == "multimodal_see_screen" -> {
                    val mode = when {
                        lower.contains("live_screen") -> "live_screen"
                        lower.contains("fast_ui_tree") -> "fast_ui_tree"
                        else -> "auto"
                    }
                    appendLog("[MCP] Calling multimodal_see_screen(mode=$mode) -> 127.0.0.1:1236/mcp")
                    finishDirectTool("multimodal_see_screen", callLocalArcherMcpTool(token, "multimodal_see_screen", JSONObject().put("mode", mode)))
                }

                lower.startsWith("/speak ") -> {
                    val msg = prompt.substringAfter(" ").trim()
                    appendLog("[MCP] Calling multimodal_speak -> 127.0.0.1:1236/mcp")
                    finishDirectTool("multimodal_speak", callLocalArcherMcpTool(token, "multimodal_speak", JSONObject().put("message", msg)))
                }

                lower.startsWith("/ask ") -> {
                    val msg = prompt.substringAfter(" ").trim()
                    appendLog("[MCP] Calling multimodal_speak_and_listen -> 127.0.0.1:1236/mcp")
                    finishDirectTool(
                        "multimodal_speak_and_listen",
                        callLocalArcherMcpTool(
                            token,
                            "multimodal_speak_and_listen",
                            JSONObject().put("message", msg).put("timeout_ms", 20000)
                        )
                    )
                }

                lower.startsWith("/sys ") -> {
                    val tokens = prompt.substringAfter(" ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    val out = runCatching {
                        val pb = AntigravityRuntimeManager.buildSandboxProcess(context, tokens)
                        val proc = pb.start()
                        val output = proc.inputStream.bufferedReader().readText().trim().take(1200)
                        proc.waitFor()
                        output.ifBlank { "(no output)" }
                    }.getOrElse { err -> "Error: ${err.message}" }
                    finishDirectTool("sandbox_sys", out)
                }

                lower.startsWith("/adb ") -> {
                    val cmd = prompt.substringAfter(" ").trim()
                    appendLog("[MCP] Calling adb_shell -> 127.0.0.1:1236/mcp")
                    finishDirectTool("adb_shell", callLocalArcherMcpTool(token, "adb_shell", JSONObject().put("command", cmd)))
                }

                lower == "/drive" || lower.startsWith("/drive ") -> {
                    val q = prompt.substringAfter(" ", "").trim().ifBlank { "RECENT" }
                    appendLog("[MCP] Calling drive_read_brain_memory($q) -> 127.0.0.1:1236/mcp")
                    finishDirectTool("drive_read_brain_memory", callLocalArcherMcpTool(token, "drive_read_brain_memory", JSONObject().put("query", q)))
                }

                lower == "/logout" || lower == "logout" -> {
                    val prev = AntigravityAuthManager.state.value.activeAccount?.email.orEmpty()
                    AntigravityAuthManager.signOut(context)
                    val msg = if (prev.isNotBlank()) "Signed out of $prev and wiped synced CLI OAuth credentials." else "No active Antigravity account to sign out."
                    finishDirectTool("antigravity_logout", msg)
                }

                else -> {
                    runAutonomousReActLoop(context, prompt, token, assistantMsgId, autoSpeakSummary = true)
                }
            }
        }

        private suspend fun runAutonomousReActLoop(
            context: Context,
            userPrompt: String,
            bearerToken: String,
            assistantMsgId: String,
            autoSpeakSummary: Boolean = true
        ): String {
            AntigravityProviderRouter.initialize(context)
            AntigravityAdbBridge.initialize(context)

            val selectedModelId = _selectedModel.value.trim()
            val targetProvider = AntigravityProviderRouter.resolveProviderForModel(selectedModelId)
            val oauthBearer = AntigravityAuthManager.getValidGeminiBearerToken(context).orEmpty()
            val apiKey = resolveEffectiveGeminiApiKey(context)
            val externalProviderKey = if (targetProvider != AntigravityAiProvider.GEMINI) {
                AntigravityProviderRouter.getProviderApiKey(context, targetProvider)
            } else ""

            if (targetProvider == AntigravityAiProvider.GEMINI && oauthBearer.isBlank() && apiKey.isBlank()) {
                val msg = "Sign in with your Google Account in the Account tab (or add a Gemini / Claude / OpenAI / OpenRouter API key) to run Autonomous tasks."
                appendLog("[ERR] $msg")
                upsertAssistantMessage(assistantMsgId) { it.copy(text = msg, isStreaming = false) }
                return msg
            }
            if (targetProvider != AntigravityAiProvider.GEMINI && externalProviderKey.isBlank()) {
                val msg = "${targetProvider.displayName} API key is missing. Add it in Account & Models tab or switch back to Gemini."
                appendLog("[ERR] $msg")
                upsertAssistantMessage(assistantMsgId) { it.copy(text = msg, isStreaming = false) }
                return msg
            }

            val authLabel = when {
                targetProvider != AntigravityAiProvider.GEMINI -> "${targetProvider.displayName} ($selectedModelId)"
                oauthBearer.isNotBlank() -> "Google OAuth (${AntigravityAuthManager.state.value.activeAccount?.email.orEmpty()})"
                else -> "Gemini API Key"
            }
            val driveBrainContext = GoogleDriveMemorySyncService.buildLiveCloudBrainContextForPrompt().take(1600)
            val adbStatusLine = AntigravityAdbBridge.state.value.let { st ->
                if (st.status == AdbConnectionStatus.CONNECTED) {
                    "CONNECTED (${st.host}:${st.port} • ${st.deviceBanner})"
                } else {
                    "DISCONNECTED (Accessibility Service fallback active)"
                }
            }
            appendLog("[BRAIN] Unified Main Brain via $authLabel • 15 MCP Tools • Drive Auto-Loaded • ADB: ${if (AntigravityAdbBridge.isConnected()) "ON" else "Fallback"}")
            refreshAvailableModels(context)

            val workspaceFiles = AntigravityRuntimeManager.listAllWorkspaceFilesRecursive(context)
                .take(40)
                .joinToString(", ") { it.relativePath }
                .ifBlank { "(empty workspace)" }

            val stepHistory = mutableListOf<String>()
            val stepTraces = mutableListOf<AgentStepTrace>()
            val diffArtifacts = mutableListOf<FileDiffArtifact>()
            val subagentEvents = mutableListOf<SubagentEvent>()
            var completedSummary: String? = null
            var lastModelUsed = selectedModelId

            fun roleForTool(tool: String): SubagentRole = when (tool) {
                "workspace_read_file", "workspace_write_file", "workspace_list_files" -> SubagentRole.CODER
                "terminal_exec", "adb_shell", "android_perform_action" -> SubagentRole.SHELL_ADB
                "browser_navigate", "browser_inspect_dom", "browser_click", "browser_type", "browser_eval_js" -> SubagentRole.BROWSER
                "drive_read_brain_memory", "drive_save_brain_memory" -> SubagentRole.DRIVE_BRAIN
                "multimodal_speak", "multimodal_see_screen" -> SubagentRole.VOICE_BRIDGE
                else -> SubagentRole.PLANNER
            }

            fun upsertSubagent(event: SubagentEvent) {
                val idx = subagentEvents.indexOfFirst { it.id == event.id }
                if (idx >= 0) subagentEvents[idx] = event else subagentEvents.add(event)
            }

            for (step in 1..MAX_AUTONOMOUS_STEPS) {
                if (!currentCoroutineContext().isActive) throw CancellationException()

                val plannerId = "plan_$step"
                val planStart = System.currentTimeMillis()
                upsertSubagent(
                    SubagentEvent(
                        id = plannerId,
                        role = SubagentRole.PLANNER,
                        toolName = "step_$step",
                        status = SubagentStatus.RUNNING,
                        detail = "Analyzing goal & workspace"
                    )
                )
                appendLog("[STEP $step/$MAX_AUTONOMOUS_STEPS] Planning next action...")
                upsertAssistantMessage(assistantMsgId) {
                    it.copy(
                        text = "Step $step/$MAX_AUTONOMOUS_STEPS — streaming thought...",
                        streamingThought = "Evaluating workspace state, Drive memory & MCP tools (step $step/$MAX_AUTONOMOUS_STEPS)...",
                        modelUsed = lastModelUsed,
                        steps = stepTraces.toList(),
                        diffs = diffArtifacts.toList(),
                        subagents = subagentEvents.toList(),
                        isStreaming = true
                    )
                }

                val stepPair = callUnifiedAutonomousStep(
                    context = context,
                    provider = targetProvider,
                    selectedModel = selectedModelId,
                    apiKey = apiKey,
                    oauthBearer = oauthBearer,
                    userGoal = userPrompt,
                    workspaceListing = workspaceFiles,
                    driveBrainContext = driveBrainContext,
                    adbStatusLine = adbStatusLine,
                    history = stepHistory,
                    stepIndex = step
                )

                val planElapsed = System.currentTimeMillis() - planStart
                if (stepPair == null || stepPair.second.isBlank()) {
                    upsertSubagent(
                        SubagentEvent(
                            id = plannerId,
                            role = SubagentRole.PLANNER,
                            toolName = "step_$step",
                            status = SubagentStatus.FAILED,
                            latencyMs = planElapsed,
                            detail = "Planner unreachable"
                        )
                    )
                    appendLog("[ERR] Step $step: Empty or unreachable AI planner response.")
                    break
                }
                lastModelUsed = stepPair.first.removePrefix("models/")
                val rawDecision = stepPair.second

                val decisionJson = extractJsonObject(rawDecision)
                if (decisionJson == null) {
                    upsertSubagent(
                        SubagentEvent(
                            id = plannerId,
                            role = SubagentRole.PLANNER,
                            toolName = "step_$step",
                            status = SubagentStatus.FAILED,
                            latencyMs = planElapsed,
                            detail = "Malformed JSON"
                        )
                    )
                    appendLog("[ERR] Step $step: Could not parse JSON action from model response.")
                    stepHistory.add("Step $step invalid output: ${rawDecision.take(300)}. Reply ONLY with valid JSON.")
                    continue
                }

                val thought = decisionJson.optString("thought", "").trim()
                val done = decisionJson.optBoolean("done", false)
                upsertSubagent(
                    SubagentEvent(
                        id = plannerId,
                        role = SubagentRole.PLANNER,
                        toolName = "step_$step",
                        status = SubagentStatus.DONE,
                        latencyMs = planElapsed,
                        detail = thought.take(64).ifBlank { "Planned step $step" }
                    )
                )
                if (thought.isNotBlank()) {
                    appendLog("[STEP $step/$MAX_AUTONOMOUS_STEPS] 💭 ${thought.take(180)}")
                }

                if (done) {
                    completedSummary = decisionJson.optString("summary", "").trim()
                        .ifBlank { thought.ifBlank { "Task completed." } }
                    break
                }

                val toolName = decisionJson.optString("tool", "").trim()
                if (toolName !in ALLOWED_MCP_TOOLS) {
                    appendLog("[ERR] Step $step: Blocked unsupported tool '$toolName'.")
                    stepHistory.add("Step $step error: Tool '$toolName' is not in allowed tools: ${ALLOWED_MCP_TOOLS.joinToString(", ")}.")
                    continue
                }

                val arguments = decisionJson.optJSONObject("arguments") ?: JSONObject()
                val toolSubId = "tool_${step}_$toolName"
                val toolRole = roleForTool(toolName)
                val toolStart = System.currentTimeMillis()
                upsertSubagent(
                    SubagentEvent(
                        id = toolSubId,
                        role = toolRole,
                        toolName = toolName,
                        status = SubagentStatus.RUNNING,
                        detail = summarizeArgs(toolName, arguments).take(60)
                    )
                )
                upsertAssistantMessage(assistantMsgId) {
                    it.copy(
                        text = thought.ifBlank { "Running ${toolRole.displayName}: $toolName..." },
                        streamingThought = thought,
                        modelUsed = lastModelUsed,
                        steps = stepTraces.toList(),
                        diffs = diffArtifacts.toList(),
                        subagents = subagentEvents.toList(),
                        isStreaming = true
                    )
                }

                // Hybrid Ask-Before-Save & Action Guard:
                val needsApproval = when (toolName) {
                    "workspace_write_file" -> {
                        val relPath = arguments.optString("relative_path", "").trim()
                        relPath.isNotBlank() && AntigravityRuntimeManager.workspaceFileExists(context, relPath)
                    }
                    "android_perform_action", "adb_shell", "drive_save_brain_memory" -> true
                    "terminal_exec" -> AntigravityTerminalEngine.isCommandPotentiallyMutating(
                        arguments.optString("command", "")
                    )
                    else -> false
                }

                if (needsApproval) {
                    val approved = requestHybridUserApproval(
                        bearerToken = bearerToken,
                        toolName = toolName,
                        arguments = arguments
                    )
                    if (!approved) {
                        val rejObs = "Rejected by user."
                        upsertSubagent(
                            SubagentEvent(
                                id = toolSubId,
                                role = toolRole,
                                toolName = toolName,
                                status = SubagentStatus.BLOCKED,
                                latencyMs = System.currentTimeMillis() - toolStart,
                                detail = "Rejected by user"
                            )
                        )
                        stepTraces.add(AgentStepTrace(step, thought, toolName, summarizeArgs(toolName, arguments), rejObs))
                        stepHistory.add(
                            "Step $step: User REJECTED execution of $toolName(${summarizeArgs(toolName, arguments)}). " +
                                "Do not retry the exact same rejected action without user consent; finish cleanly or adjust."
                        )
                        continue
                    }
                }

                // Capture pre-write file snapshot for automatic git-style unified diff artifact!
                val preWriteRelPath = if (toolName == "workspace_write_file") {
                    arguments.optString("relative_path", "").trim()
                } else ""
                val preWriteContent: String? = if (preWriteRelPath.isNotBlank() &&
                    AntigravityRuntimeManager.workspaceFileExists(context, preWriteRelPath)
                ) {
                    val (ok, oldText) = AntigravityRuntimeManager.readWorkspaceFile(context, preWriteRelPath)
                    if (ok) oldText else null
                } else null

                appendLog("[MCP] Step $step -> $toolName(${summarizeArgs(toolName, arguments)})")
                val observation = callLocalArcherMcpTool(bearerToken, toolName, arguments)
                val toolElapsed = System.currentTimeMillis() - toolStart
                val compactObs = observation.take(1800)
                appendLog("[STEP $step/$MAX_AUTONOMOUS_STEPS] Result: ${compactObs.replace('\n', ' ').take(240)}")

                if (toolName == "workspace_write_file" && preWriteRelPath.isNotBlank()) {
                    val newContent = arguments.optString("content", "")
                    val diff = AntigravityChatArtifacts.computeUnifiedDiff(preWriteRelPath, preWriteContent, newContent)
                    diffArtifacts.add(diff)
                    AntigravityGitEngine.refreshStatus(context)
                }

                upsertSubagent(
                    SubagentEvent(
                        id = toolSubId,
                        role = toolRole,
                        toolName = toolName,
                        status = SubagentStatus.DONE,
                        latencyMs = toolElapsed,
                        detail = summarizeArgs(toolName, arguments).take(60)
                    )
                )
                stepTraces.add(
                    AgentStepTrace(
                        stepIndex = step,
                        thought = thought,
                        toolName = toolName,
                        argsSummary = summarizeArgs(toolName, arguments),
                        observation = compactObs.take(400)
                    )
                )
                upsertAssistantMessage(assistantMsgId) {
                    it.copy(
                        text = thought.ifBlank { "Executed $toolName..." },
                        streamingThought = thought,
                        modelUsed = lastModelUsed,
                        steps = stepTraces.toList(),
                        diffs = diffArtifacts.toList(),
                        subagents = subagentEvents.toList(),
                        isStreaming = true
                    )
                }

                stepHistory.add(
                    "Step $step called $toolName(${summarizeArgs(toolName, arguments)}) -> Observation: $compactObs"
                )
            }

            val finalMsg = completedSummary
                ?: "Completed autonomous run (reached max $MAX_AUTONOMOUS_STEPS steps). Check Editor, Git, Terminal, or Browser tab."
            appendLog("[OK] $finalMsg")
            upsertAssistantMessage(assistantMsgId) {
                it.copy(
                    text = finalMsg,
                    streamingThought = "",
                    modelUsed = lastModelUsed,
                    steps = stepTraces.toList(),
                    diffs = diffArtifacts.toList(),
                    subagents = subagentEvents.toList(),
                    mermaidBlocks = AntigravityChatArtifacts.extractMermaidBlocks(finalMsg),
                    isStreaming = false
                )
            }

            // If Multimodal Live is active & speaker unmuted and we weren't already called from Live's tool handler, speak summary.
            val liveActiveAndUnmuted = MultimodalAgentBridge.getAttachedLiveService()?.state?.value?.let {
                it.isWebSocketConnected && !it.isSpeakerMuted
            } == true
            if (autoSpeakSummary && liveActiveAndUnmuted && finalMsg.isNotBlank()) {
                callLocalArcherMcpTool(
                    bearerToken,
                    "multimodal_speak",
                    JSONObject().put("message", finalMsg.take(260))
                )
            }
            return finalMsg
        }

        private suspend fun requestHybridUserApproval(
            bearerToken: String,
            toolName: String,
            arguments: JSONObject
        ): Boolean {
            val (title, detail, voiceAsk) = when (toolName) {
                "workspace_write_file" -> {
                    val path = arguments.optString("relative_path", "file").trim()
                    val len = arguments.optString("content", "").length
                    Triple(
                        "Overwrite Existing File?",
                        "Overwrite '$path' ($len chars) in sandbox workspace.",
                        "Agent wants to overwrite $path. Should I save it? Say yes or no."
                    )
                }

                "android_perform_action" -> {
                    val act = arguments.optString("action", "action").trim()
                    val targetDesc = when (act.lowercase(Locale.ROOT)) {
                        "tap" -> "Tap at (${arguments.optInt("x")}, ${arguments.optInt("y")})"
                        "swipe" -> "Swipe (${arguments.optInt("x")},${arguments.optInt("y")}) -> (${arguments.optInt("end_x")},${arguments.optInt("end_y")})"
                        "launch_app" -> "Launch app '${arguments.optString("package_name")}'"
                        else -> "System action '$act'"
                    }
                    Triple(
                        "Approve Android / ADB Action?",
                        targetDesc,
                        "Agent wants to perform: $targetDesc. Say yes to approve or no to cancel."
                    )
                }

                "adb_shell" -> {
                    val cmd = arguments.optString("command", "").trim()
                    Triple(
                        "Approve Wireless ADB Command?",
                        "Run ADB shell: ${cmd.take(110)}",
                        "Agent wants to run Wireless ADB command $cmd. Say yes to approve or no to cancel."
                    )
                }

                "drive_save_brain_memory" -> {
                    val titleStr = arguments.optString("title", "memory").trim()
                    val cat = arguments.optString("category", "memory").trim()
                    Triple(
                        "Ask-Before-Save: Google Drive Brain?",
                        "Save '$titleStr' ($cat) to Google Drive /AI_OS_Memory.",
                        "Should I save $titleStr into your Google Drive Brain memory? Say yes to save or no to cancel."
                    )
                }

                "terminal_exec" -> {
                    val cmd = arguments.optString("command", "").trim()
                    Triple(
                        "Approve Shell Command?",
                        "Run shell command: ${cmd.take(100)}",
                        "Agent wants to run shell command $cmd. Say yes to approve or no to cancel."
                    )
                }

                else -> Triple("Approve Action?", toolName, "Approve $toolName? Say yes or no.")
            }

            val liveVoiceActive = MultimodalAgentBridge.getAttachedLiveService()?.state?.value?.let {
                it.isWebSocketConnected && !it.isSpeakerMuted && !it.isMicMuted
            } == true

            val decision = CompletableDeferred<Boolean>()
            val approvalId = "apr_${System.currentTimeMillis()}_${rpcSeq.getAndIncrement()}"
            synchronized(approvalLock) {
                pendingApprovalDeferred?.cancel()
                pendingApprovalDeferred = decision
                _pendingApproval.value = PendingHubApproval(
                    id = approvalId,
                    toolName = toolName,
                    title = title,
                    detail = detail,
                    argumentsPreview = summarizeArgs(toolName, arguments),
                    voicePromptActive = liveVoiceActive
                )
            }

            appendLog("[GUARD] ⚠️ Approval required: $title — $detail" + if (liveVoiceActive) " (Voice + HUD active)" else " (Tap Approve/Reject in HUD)")

            val voiceJob: Job? = if (liveVoiceActive) {
                scope.launch {
                    val replyJson = callLocalArcherMcpTool(
                        bearerToken,
                        "multimodal_speak_and_listen",
                        JSONObject()
                            .put("message", voiceAsk)
                            .put("timeout_ms", 18000)
                    )
                    val transcript = runCatching {
                        JSONObject(replyJson).optString("transcript", replyJson)
                    }.getOrDefault(replyJson).lowercase(Locale.ROOT)

                    val voiceDecision = parseVoiceApprovalIntent(transcript)
                    if (voiceDecision != null) {
                        resolvePendingApproval(approved = voiceDecision, source = "Live Voice")
                    }
                }
            } else {
                null
            }

            return try {
                val result = withTimeoutOrNull(APPROVAL_TIMEOUT_MS) { decision.await() }
                if (result == null) {
                    appendLog("[GUARD] ⏱ Approval timed out (60s) — action rejected safely.")
                    false
                } else {
                    result
                }
            } finally {
                voiceJob?.cancel()
                synchronized(approvalLock) {
                    if (pendingApprovalDeferred === decision) {
                        pendingApprovalDeferred = null
                        _pendingApproval.value = null
                    }
                }
            }
        }

        private fun parseVoiceApprovalIntent(transcriptLower: String): Boolean? {
            if (transcriptLower.isBlank() || transcriptLower.contains("timeout")) return null
            val negativeKeywords = listOf("no", "nope", "cancel", "stop", "reject", "deny", "don't", "do not", "না", "থামো", "বন্ধ", "বাতিল")
            if (negativeKeywords.any { transcriptLower.contains(it) }) return false

            val positiveKeywords = listOf("yes", "yeah", "yep", "ok", "okay", "sure", "approve", "confirm", "save", "proceed", "go ahead", "do it", "হ্যাঁ", "হ্যা", "জি", "ঠিক আছে", "করো", "কর", "সেভ", "হুম")
            if (positiveKeywords.any { transcriptLower.contains(it) }) return true

            return null
        }

        private suspend fun callUnifiedAutonomousStep(
            context: Context,
            provider: AntigravityAiProvider,
            selectedModel: String,
            apiKey: String,
            oauthBearer: String,
            userGoal: String,
            workspaceListing: String,
            driveBrainContext: String,
            adbStatusLine: String,
            history: List<String>,
            stepIndex: Int
        ): Pair<String, String>? = withContext(Dispatchers.IO) {
            val systemPrompt = """
                You are Archer Antigravity, the Unified Main Brain of Archer AI (Android Voice Assistant + AntiGem Mobile IDE + Wireless ADB + Google Drive Cloud Brain).
                You speak, listen, and see through Archer AI's Multimodal Live API, control Android via Wireless ADB + Accessibility, and persist long-term memory in Google Drive (/AI_OS_Memory).
                You MUST respond with STRICT valid JSON ONLY (no markdown, no explanation outside JSON).

                Available local MCP tools (15 tools):
                1. "workspace_list_files": {"relative_path": ""} — list files inside sandbox workspace.
                2. "workspace_read_file": {"relative_path": "index.html"} — read a UTF-8 file from sandbox workspace.
                3. "workspace_write_file": {"relative_path": "index.html", "content": "..."} — create or overwrite a file in sandbox workspace.
                4. "terminal_exec": {"command": "ls -la", "timeout_ms": 12000} — run a POSIX shell command inside sandbox workspace.
                5. "browser_navigate": {"url": "index.html"} — navigate the built-in browser to a workspace HTML file, localhost server, or HTTPS URL.
                6. "browser_inspect_dom": {} — inspect live DOM title, text, interactive CSS selectors, and JS console errors in the built-in browser.
                7. "browser_interact": {"action": "click"|"type"|"eval_js", "selector": "#btn", "text": "", "script": ""} — click, type, or run JS in the built-in browser.
                8. "multimodal_see_screen": {"mode": "auto"} — inspect current Android screen ("auto", "fast_ui_tree", or "live_screen").
                9. "multimodal_speak": {"message": "..."} — speak naturally to the user via Multimodal Live.
                10. "multimodal_speak_and_listen": {"message": "...", "timeout_ms": 18000} — ask the user a question and get their spoken reply.
                11. "get_archer_status": {} — read live Archer AI connection and sensor status.
                12. "android_perform_action": {"action": "tap"|"swipe"|"back"|"home"|"recents"|"text"|"launch_app"|"ui_dump", "x": 0, "y": 0, "end_x": 0, "end_y": 0, "text": "", "package_name": ""} — unified Wireless ADB + Accessibility device control (requires approval).
                13. "adb_shell": {"command": "dumpsys battery", "timeout_ms": 12000} — run real Wireless ADB TCP shell command (requires approval).
                14. "drive_read_brain_memory": {"query": "RECENT"} — read/search Google Drive /AI_OS_Memory brain storage.
                15. "drive_save_brain_memory": {"title": "note.md", "content": "...", "category": "memory"|"code"|"agent_run"} — save to Google Drive /AI_OS_Memory (Ask-Before-Save guarded).

                Output format when invoking a tool:
                {"thought": "concise reasoning", "done": false, "tool": "<tool_name>", "arguments": { ... }}

                Output format when task is complete:
                {"thought": "concise reasoning", "done": true, "summary": "concise summary in user's language (Bangla or English). You may include ```mermaid ... ``` diagrams when helpful."}

                Rules:
                - You have at most $MAX_AUTONOMOUS_STEPS steps total (currently on step $stepIndex). Be decisive and efficient.
                - When building an HTML/web app or Mini-App, write a complete, responsive, dark-modern, single-file HTML/CSS/JS app via workspace_write_file, then set done=true.
                - Never use "../" or absolute paths in workspace tools; always use clean relative paths.
                - Never call android_perform_action or adb_shell destructively without inspecting screen first if UI coordinates are needed.
            """.trimIndent()

            val userContent = buildString {
                append("USER GOAL:\n").append(userGoal).append("\n\n")
                append("WIRELESS ADB STATUS: ").append(adbStatusLine).append("\n")
                append("CURRENT WORKSPACE FILES:\n").append(workspaceListing).append("\n\n")
                if (driveBrainContext.isNotBlank()) {
                    append("AUTO-LOADED GOOGLE DRIVE BRAIN MEMORY (/AI_OS_Memory):\n")
                    append(driveBrainContext).append("\n\n")
                }
                if (history.isNotEmpty()) {
                    append("PREVIOUS STEPS & OBSERVATIONS:\n")
                    history.takeLast(6).forEach { append("- ").append(it).append('\n') }
                    append('\n')
                }
                append("Decide step $stepIndex/$MAX_AUTONOMOUS_STEPS now. Return ONLY a single JSON object.")
            }

            // Route Claude, OpenAI, or OpenRouter models through AntigravityProviderRouter
            if (provider != AntigravityAiProvider.GEMINI) {
                var extErr = ""
                val extResult = AntigravityProviderRouter.callExternalProviderStep(
                    context = context,
                    provider = provider,
                    modelId = selectedModel,
                    systemPrompt = systemPrompt,
                    userPrompt = userContent,
                    onError = { extErr = it }
                )
                if (extResult != null) return@withContext extResult
                if (extErr.isNotBlank()) appendLog("[ERR] ${provider.displayName} planner failed: $extErr")
                return@withContext null
            }

            // Gemini routing (supports Google OAuth Bearer + API Key fallback)
            val preferred = AntigravityProviderRouter.stripProviderPrefix(selectedModel)
            val preferredList = if (preferred.isNotBlank() && !preferred.equals("auto", ignoreCase = true)) {
                listOf(if (preferred.startsWith("models/")) preferred else "models/$preferred")
            } else emptyList()
            val models = (preferredList + GeminiModelResolver.cached?.brain.orEmpty().take(3) + FALLBACK_PLANNER_MODELS).distinct()

            val bodyJson = JSONObject()
                .put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
                )
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", userContent)))
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("temperature", 0.2)
                        .put("maxOutputTokens", 4096)
                        .put("responseMimeType", "application/json")
                )
                .toString()

            var lastError = ""
            val authAttempts: List<Pair<Boolean, String>> = buildList {
                if (oauthBearer.isNotBlank()) add(true to oauthBearer)
                if (apiKey.isNotBlank()) add(false to apiKey)
            }
            for (model in models.take(4)) {
                val normalizedModel = if (model.startsWith("models/")) model else "models/$model"
                val promptChars = systemPrompt.length + userContent.length
                for ((useOAuth, credential) in authAttempts) {
                    AntigravityQuotaTracker.recordCallStart(AntigravityAiProvider.GEMINI, normalizedModel)
                    val callStart = System.currentTimeMillis()
                    val result = runCatching {
                        val endpoint = if (useOAuth) {
                            "https://generativelanguage.googleapis.com/v1beta/$normalizedModel:generateContent"
                        } else {
                            "https://generativelanguage.googleapis.com/v1beta/$normalizedModel:generateContent?key=$credential"
                        }
                        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            doOutput = true
                            connectTimeout = 8000
                            readTimeout = 45000
                            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                            if (useOAuth) {
                                setRequestProperty("Authorization", "Bearer $credential")
                            }
                        }
                        try {
                            conn.outputStream.use { it.write(bodyJson.toByteArray(StandardCharsets.UTF_8)) }
                            val code = conn.responseCode
                            val elapsed = System.currentTimeMillis() - callStart
                            if (code != 200) {
                                AntigravityQuotaTracker.recordCallResult(
                                    context, AntigravityAiProvider.GEMINI, normalizedModel, code, elapsed, promptChars, 0
                                )
                                lastError = "$normalizedModel HTTP $code (${if (useOAuth) "OAuth" else "APIKey"})"
                                return@runCatching null
                            }
                            val resp = JSONObject(conn.inputStream.bufferedReader().readText())
                            val parts = resp.optJSONArray("candidates")
                                ?.optJSONObject(0)
                                ?.optJSONObject("content")
                                ?.optJSONArray("parts") ?: return@runCatching null
                            val sb = StringBuilder()
                            for (i in 0 until parts.length()) {
                                sb.append(parts.optJSONObject(i)?.optString("text").orEmpty())
                            }
                            val text = sb.toString().trim()
                            AntigravityQuotaTracker.recordCallResult(
                                context, AntigravityAiProvider.GEMINI, normalizedModel, 200, elapsed, promptChars, text.length
                            )
                            text.ifBlank { null }
                        } finally {
                            conn.disconnect()
                        }
                    }.onFailure { err ->
                        val elapsed = System.currentTimeMillis() - callStart
                        AntigravityQuotaTracker.recordCallResult(
                            context, AntigravityAiProvider.GEMINI, normalizedModel, 0, elapsed, promptChars, 0
                        )
                        lastError = err.message ?: err.javaClass.simpleName
                    }.getOrNull()

                    if (!result.isNullOrBlank()) {
                        return@withContext normalizedModel to result
                    }
                }
            }

            if (lastError.isNotBlank()) {
                appendLog("[ERR] Planner fallback exhausted ($lastError)")
            }
            null
        }

        private fun resolveEffectiveGeminiApiKey(context: Context): String {
            if (cachedGeminiApiKey.isNotBlank()) return cachedGeminiApiKey
            val stored = runCatching {
                context.getSharedPreferences("archer_cube_prefs", Context.MODE_PRIVATE)
                    .getString("custom_gemini_api_key", "")
                    ?.trim()
                    .orEmpty()
            }.getOrDefault("")
            if (stored.isNotBlank()) {
                cachedGeminiApiKey = stored
            }
            return stored
        }

        private fun extractJsonObject(raw: String): JSONObject? {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```JSON")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            runCatching { return JSONObject(cleaned) }
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start in 0 until end) {
                return runCatching { JSONObject(cleaned.substring(start, end + 1)) }.getOrNull()
            }
            return null
        }

        private fun summarizeArgs(toolName: String, args: JSONObject): String {
            return when (toolName) {
                "workspace_write_file" -> {
                    val p = args.optString("relative_path", "")
                    val cLen = args.optString("content", "").length
                    "relative_path=$p, content=${cLen} chars"
                }
                else -> args.toString().take(120)
            }
        }

        private suspend fun dispatchToExternalHub(prompt: String): String {
            val healthy = checkHubHealth()
            if (!healthy) {
                val msg = "External agy --hub not reachable on http://$HUB_HOST:$HUB_PORT — start `agy --hub --port 1235` in Termux or via ADB reverse."
                appendLog("[ERR] $msg")
                return msg
            }
            appendLog("[EXT-HUB] Sending task to external http://$HUB_HOST:$HUB_PORT/task ...")
            val body = JSONObject().put("prompt", prompt).toString()
            val response = postLoopbackJson("http://$HUB_HOST:$HUB_PORT/task", body)
                ?: postLoopbackJson("http://$HUB_HOST:$HUB_PORT/api/task", body)
                ?: postLoopbackJson(
                    "http://$HUB_HOST:$HUB_PORT/",
                    JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", rpcSeq.getAndIncrement())
                        .put("method", "task/run")
                        .put("params", JSONObject().put("prompt", prompt))
                        .toString()
                )
            return if (response != null) {
                appendLog("[EXT-HUB] ${response.take(1200)}")
                response.take(2400)
            } else {
                val msg = "External Hub on 127.0.0.1:$HUB_PORT did not accept /task, /api/task, or JSON-RPC."
                appendLog("[ERR] $msg")
                msg
            }
        }

        private fun postLoopbackJson(urlStr: String, jsonBody: String): String? = runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 3000
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            try {
                conn.outputStream.use { it.write(jsonBody.toByteArray(StandardCharsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader()?.readText().orEmpty().trim()
                if (code in 200..299) text.ifBlank { "OK ($code)" } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()

        /**
         * Calls Step 1/3 [ArcherMultimodalMcpServer] over real loopback HTTP JSON-RPC 2.0
         * authenticated with `filesDir/mcp_token.txt`.
         */
        private fun callLocalArcherMcpTool(
            bearerToken: String,
            toolName: String,
            arguments: JSONObject
        ): String = runCatching {
            val payload = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", rpcSeq.getAndIncrement())
                .put("method", "tools/call")
                .put(
                    "params",
                    JSONObject()
                        .put("name", toolName)
                        .put("arguments", arguments)
                )
                .toString()

            val conn = (URL(MCP_ENDPOINT_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 3000
                readTimeout = 30000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Authorization", "Bearer $bearerToken")
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val raw = stream?.bufferedReader()?.readText().orEmpty()
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                val firstText = parsed?.optJSONObject("result")
                    ?.optJSONArray("content")
                    ?.optJSONObject(0)
                    ?.optString("text", "")
                    .orEmpty()
                if (firstText.isNotBlank()) firstText else raw.take(600)
            } finally {
                conn.disconnect()
            }
        }.getOrElse { e -> "MCP call failed: ${e.message ?: e.javaClass.simpleName}" }

        // -----------------------------------------------------------------------------------------
        // BUILT-IN LOOPBACK HTTP HUB + FETCH-SAFE PREVIEW HANDLER (`127.0.0.1:1235`)
        // -----------------------------------------------------------------------------------------

        private fun handleBuiltInHubHttpClient(context: Context, socket: Socket) {
            try {
                socket.soTimeout = 8000
                val input = BufferedInputStream(socket.getInputStream())
                val headerBuf = ByteArrayOutputStream()
                var matched = 0
                while (headerBuf.size() < MAX_HTTP_HEADER_BYTES) {
                    val b = input.read()
                    if (b == -1) return
                    headerBuf.write(b)
                    matched = when {
                        matched == 0 && b == '\r'.code -> 1
                        matched == 1 && b == '\n'.code -> 2
                        matched == 2 && b == '\r'.code -> 3
                        matched == 3 && b == '\n'.code -> 4
                        b == '\r'.code -> 1
                        else -> 0
                    }
                    if (matched == 4) break
                }
                if (matched != 4) return

                val lines = headerBuf.toString(StandardCharsets.UTF_8.name())
                    .split("\r\n")
                    .filter { it.isNotEmpty() }
                if (lines.isEmpty()) return

                val parts = lines[0].split(" ")
                if (parts.size < 2) return
                val method = parts[0].trim()
                val fullPath = parts[1].trim()
                val rawPath = fullPath.substringBefore("?").trim()
                val queryString = fullPath.substringAfter("?", "")
                val headers = HashMap<String, String>()
                for (i in 1 until lines.size) {
                    val colon = lines[i].indexOf(':')
                    if (colon > 0) {
                        headers[lines[i].substring(0, colon).trim().lowercase(Locale.ROOT)] =
                            lines[i].substring(colon + 1).trim()
                    }
                }

                val isPreviewRoute = method.equals("GET", ignoreCase = true) &&
                    (rawPath == "/preview" || rawPath.startsWith("/preview/"))
                val isOAuthCallbackRoute = method.equals("GET", ignoreCase = true) &&
                    rawPath == "/oauth/callback"

                // CSRF protection: reject cross-origin requests everywhere; allow only same-origin
                // 127.0.0.1:1235 fetch calls on GET /preview/. Top-level GET OAuth redirects carry no Origin.
                val origin = headers["origin"]
                if (origin != null) {
                    if (!isPreviewRoute || !origin.equals(HUB_ORIGIN, ignoreCase = true)) {
                        writeHubJson(socket, 403, "Forbidden", JSONObject().put("error", "Origin header rejected"))
                        return
                    }
                }

                if (isOAuthCallbackRoute) {
                    val (ok, msg) = AntigravityAuthManager.handleLoopbackOAuthCallback(context, queryString)
                    val safeMsg = escapeHtmlForCallback(msg)
                    val statusColor = if (ok) "#10B981" else "#F43F5E"
                    val heading = if (ok) "Antigravity Sign-In Connected" else "Sign-In Not Completed"
                    val html = """
                        <!doctype html>
                        <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
                        <title>Archer Antigravity Auth</title>
                        <style>
                        body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#050A08;color:#E6FFF3;font-family:monospace;padding:24px;box-sizing:border-box}
                        .card{max-width:440px;width:100%;background:#0B1611;border:1px solid $statusColor;border-radius:16px;padding:24px;text-align:center}
                        h1{margin:0 0 10px;font-size:18px;color:$statusColor}
                        p{margin:0;font-size:13px;line-height:1.5;color:#B8D8C8}
                        </style></head><body><div class="card"><h1>$heading</h1><p>$safeMsg</p></div></body></html>
                    """.trimIndent()
                    writeHubBytes(
                        socket = socket,
                        code = if (ok) 200 else 400,
                        reason = if (ok) "OK" else "Bad Request",
                        contentType = "text/html; charset=UTF-8",
                        payload = html.toByteArray(StandardCharsets.UTF_8)
                    )
                    appendLog(if (ok) "[AUTH] ✓ Google OAuth2 PKCE callback accepted on 127.0.0.1:1235" else "[AUTH] ✗ OAuth2 callback rejected")
                    return
                }

                if (isPreviewRoute) {
                    serveWorkspacePreview(context, socket, rawPath)
                    return
                }

                val contentLen = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                if (contentLen > MAX_HTTP_BODY_BYTES) {
                    writeHubJson(socket, 413, "Payload Too Large", JSONObject().put("error", "Body too large"))
                    return
                }
                val bodyBytes = ByteArray(contentLen)
                var off = 0
                while (off < contentLen) {
                    val r = input.read(bodyBytes, off, contentLen - off)
                    if (r == -1) break
                    off += r
                }
                val body = if (off > 0) String(bodyBytes, 0, off, StandardCharsets.UTF_8) else ""

                when {
                    method.equals("GET", ignoreCase = true) && (rawPath == "/health" || rawPath == "/") -> {
                        writeHubJson(
                            socket,
                            200,
                            "OK",
                            JSONObject()
                                .put("status", "ok")
                                .put("mode", "embedded")
                                .put("port", HUB_PORT)
                                .put("mcp_endpoint", MCP_ENDPOINT_URL)
                                .put("preview_base", HUB_PREVIEW_BASE_URL)
                                .put("task_running", _isTaskRunning.value)
                        )
                    }

                    method.equals("POST", ignoreCase = true) && (rawPath == "/task" || rawPath == "/api/task") -> {
                        val json = runCatching { JSONObject(body) }.getOrNull()
                        val prompt = json?.optString("prompt", "").orEmpty().trim()
                        if (prompt.isBlank()) {
                            writeHubJson(socket, 400, "Bad Request", JSONObject().put("error", "Missing 'prompt'"))
                        } else {
                            sendTask(context, prompt, cachedGeminiApiKey)
                            writeHubJson(
                                socket,
                                202,
                                "Accepted",
                                JSONObject()
                                    .put("accepted", true)
                                    .put("prompt", prompt)
                            )
                        }
                    }

                    else -> {
                        writeHubJson(socket, 404, "Not Found", JSONObject().put("error", "Not found"))
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { socket.close() }
            }
        }

        private fun serveWorkspacePreview(context: Context, socket: Socket, rawPath: String) {
            val encodedRel = rawPath.removePrefix("/preview").trimStart('/')
            val decodedRel = runCatching {
                URLDecoder.decode(encodedRel, StandardCharsets.UTF_8.name())
            }.getOrNull()

            if (decodedRel == null || decodedRel.contains('\u0000')) {
                writeHubBytes(socket, 400, "Bad Request", "text/plain; charset=UTF-8", "Invalid preview path".toByteArray())
                return
            }

            val resolved = AntigravityRuntimeManager.resolveSafeWorkspaceFile(
                context = context,
                relativePath = decodedRel,
                allowRootDir = true
            )
            if (resolved == null) {
                writeHubBytes(socket, 403, "Forbidden", "text/plain; charset=UTF-8", "Path blocked by workspace sandbox".toByteArray())
                return
            }

            val targetFile: File? = if (resolved.isDirectory) {
                val indexRel = if (decodedRel.isBlank()) "index.html" else "${decodedRel.trimEnd('/')}/index.html"
                AntigravityRuntimeManager.resolveSafeWorkspaceFile(context, indexRel, allowRootDir = false)
            } else {
                resolved
            }

            if (targetFile == null || !targetFile.exists() || !targetFile.isFile) {
                writeHubBytes(socket, 404, "Not Found", "text/plain; charset=UTF-8", "Workspace preview file not found".toByteArray())
                return
            }
            if (targetFile.length() > MAX_PREVIEW_FILE_BYTES) {
                writeHubBytes(socket, 413, "Payload Too Large", "text/plain; charset=UTF-8", "Preview file exceeds 2 MB cap".toByteArray())
                return
            }

            val bytes = runCatching { targetFile.readBytes() }.getOrNull()
            if (bytes == null) {
                writeHubBytes(socket, 500, "Internal Server Error", "text/plain; charset=UTF-8", "Failed to read workspace file".toByteArray())
                return
            }

            val mime = guessPreviewMimeType(targetFile.name)
            writeHubBytes(socket, 200, "OK", mime, bytes)
        }

        private fun guessPreviewMimeType(fileName: String): String {
            return when (fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
                "html", "htm" -> "text/html; charset=UTF-8"
                "css" -> "text/css; charset=UTF-8"
                "js", "mjs" -> "application/javascript; charset=UTF-8"
                "json" -> "application/json; charset=UTF-8"
                "svg" -> "image/svg+xml"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "ico" -> "image/x-icon"
                else -> "text/plain; charset=UTF-8"
            }
        }

        private fun escapeHtmlForCallback(raw: String): String {
            return raw
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;")
        }

        private fun writeHubJson(socket: Socket, code: Int, reason: String, body: JSONObject) {
            writeHubBytes(
                socket = socket,
                code = code,
                reason = reason,
                contentType = "application/json; charset=UTF-8",
                payload = body.toString().toByteArray(StandardCharsets.UTF_8)
            )
        }

        private fun writeHubBytes(
            socket: Socket,
            code: Int,
            reason: String,
            contentType: String,
            payload: ByteArray
        ) {
            val head = buildString {
                append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n")
                append("Cache-Control: no-store\r\n")
                append("X-Content-Type-Options: nosniff\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(StandardCharsets.UTF_8)
            val out = socket.getOutputStream()
            out.write(head)
            out.write(payload)
            out.flush()
        }

        private fun appendLog(line: String) {
            val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            val formatted = "[$ts] $line"
            _consoleLines.update { current ->
                (current + formatted).takeLast(MAX_CONSOLE_LINES)
            }
        }
    }
}
