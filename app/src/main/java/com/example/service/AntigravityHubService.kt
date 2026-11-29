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
            "android_perform_action"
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

        fun clearConsole() {
            _consoleLines.value = emptyList()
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
            activeTaskJob = scope.launch {
                _isTaskRunning.value = true
                _activeTaskLabel.value = clean.take(64)
                appendLog("[TASK] ▶ $clean")
                try {
                    if (_isExternalHubMode.value) {
                        dispatchToExternalHub(clean)
                    } else {
                        executeInBuiltInHub(appCtx, clean)
                    }
                } catch (_: CancellationException) {
                    appendLog("[HUB] Task cancelled.")
                } catch (e: Exception) {
                    appendLog("[ERR] Task error: ${e.message ?: e.javaClass.simpleName}")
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

        private suspend fun executeInBuiltInHub(context: Context, prompt: String) {
            val lower = prompt.lowercase(Locale.ROOT).trim()
            val token = ArcherMultimodalMcpServer.getOrCreateBearerToken(context)

            when {
                lower == "/status" || lower == "status" || lower == "get_archer_status" -> {
                    appendLog("[MCP] Calling get_archer_status -> 127.0.0.1:1236/mcp")
                    val res = callLocalArcherMcpTool(token, "get_archer_status", JSONObject())
                    appendLog("[OK] $res")
                }

                lower == "/files" || lower == "/ls" -> {
                    appendLog("[MCP] Calling workspace_list_files -> 127.0.0.1:1236/mcp")
                    val res = callLocalArcherMcpTool(token, "workspace_list_files", JSONObject())
                    appendLog("[OK] $res")
                }

                lower.startsWith("/see") || lower == "see screen" || lower == "multimodal_see_screen" -> {
                    val mode = when {
                        lower.contains("live_screen") -> "live_screen"
                        lower.contains("fast_ui_tree") -> "fast_ui_tree"
                        else -> "auto"
                    }
                    appendLog("[MCP] Calling multimodal_see_screen(mode=$mode) -> 127.0.0.1:1236/mcp")
                    val res = callLocalArcherMcpTool(token, "multimodal_see_screen", JSONObject().put("mode", mode))
                    appendLog("[OK] ${res.take(900)}")
                }

                lower.startsWith("/speak ") -> {
                    val msg = prompt.substringAfter(" ").trim()
                    appendLog("[MCP] Calling multimodal_speak -> 127.0.0.1:1236/mcp")
                    val res = callLocalArcherMcpTool(token, "multimodal_speak", JSONObject().put("message", msg))
                    appendLog("[OK] $res")
                }

                lower.startsWith("/ask ") -> {
                    val msg = prompt.substringAfter(" ").trim()
                    appendLog("[MCP] Calling multimodal_speak_and_listen -> 127.0.0.1:1236/mcp")
                    val res = callLocalArcherMcpTool(
                        token,
                        "multimodal_speak_and_listen",
                        JSONObject().put("message", msg).put("timeout_ms", 20000)
                    )
                    appendLog("[OK] $res")
                }

                lower.startsWith("/sys ") -> {
                    val tokens = prompt.substringAfter(" ").trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                    runCatching {
                        val pb = AntigravityRuntimeManager.buildSandboxProcess(context, tokens)
                        val proc = pb.start()
                        val output = proc.inputStream.bufferedReader().readText().trim().take(1200)
                        proc.waitFor()
                        appendLog("[SANDBOX] ${output.ifBlank { "(no output)" }}")
                    }.onFailure { err ->
                        appendLog("[ERR] ${err.message}")
                    }
                }

                else -> {
                    runAutonomousReActLoop(context, prompt, token)
                }
            }
        }

        private suspend fun runAutonomousReActLoop(
            context: Context,
            userPrompt: String,
            bearerToken: String
        ) {
            val apiKey = resolveEffectiveGeminiApiKey(context)
            if (apiKey.isBlank()) {
                appendLog("[ERR] Gemini API key is not set. Add your API key in Archer AI Settings to run Built-in Autonomous tasks.")
                return
            }

            appendLog("[AGY] Initializing 8-step Autonomous Loop (MCP :1236 + Workspace)...")
            withContext(Dispatchers.IO) {
                runCatching { GeminiModelResolver.resolve(apiKey) }
            }

            val workspaceFiles = AntigravityRuntimeManager.listAllWorkspaceFilesRecursive(context)
                .take(40)
                .joinToString(", ") { it.relativePath }
                .ifBlank { "(empty workspace)" }

            val stepHistory = mutableListOf<String>()
            var completedSummary: String? = null

            for (step in 1..MAX_AUTONOMOUS_STEPS) {
                if (!currentCoroutineContext().isActive) throw CancellationException()

                appendLog("[STEP $step/$MAX_AUTONOMOUS_STEPS] Planning next action...")
                val rawDecision = callGeminiAutonomousStep(
                    apiKey = apiKey,
                    userGoal = userPrompt,
                    workspaceListing = workspaceFiles,
                    history = stepHistory,
                    stepIndex = step
                )

                if (rawDecision.isNullOrBlank()) {
                    appendLog("[ERR] Step $step: Empty or unreachable Gemini planner response.")
                    break
                }

                val decisionJson = extractJsonObject(rawDecision)
                if (decisionJson == null) {
                    appendLog("[ERR] Step $step: Could not parse JSON action from model response.")
                    stepHistory.add("Step $step invalid output: ${rawDecision.take(300)}. Reply ONLY with valid JSON.")
                    continue
                }

                val thought = decisionJson.optString("thought", "").trim()
                val done = decisionJson.optBoolean("done", false)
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

                // Hybrid Ask-Before-Save & Action Guard:
                // 1) Overwriting an EXISTING file via workspace_write_file
                // 2) Performing any live UI action via android_perform_action
                val needsApproval = when (toolName) {
                    "workspace_write_file" -> {
                        val relPath = arguments.optString("relative_path", "").trim()
                        relPath.isNotBlank() && AntigravityRuntimeManager.workspaceFileExists(context, relPath)
                    }
                    "android_perform_action" -> true
                    else -> false
                }

                if (needsApproval) {
                    val approved = requestHybridUserApproval(
                        bearerToken = bearerToken,
                        toolName = toolName,
                        arguments = arguments
                    )
                    if (!approved) {
                        stepHistory.add(
                            "Step $step: User REJECTED execution of $toolName(${summarizeArgs(toolName, arguments)}). " +
                                "Do not retry the exact same rejected action without user consent; finish cleanly or adjust."
                        )
                        continue
                    }
                }

                appendLog("[MCP] Step $step -> $toolName(${summarizeArgs(toolName, arguments)})")
                val observation = callLocalArcherMcpTool(bearerToken, toolName, arguments)
                val compactObs = observation.take(1800)
                appendLog("[STEP $step/$MAX_AUTONOMOUS_STEPS] Result: ${compactObs.replace('\n', ' ').take(240)}")

                stepHistory.add(
                    "Step $step called $toolName(${summarizeArgs(toolName, arguments)}) -> Observation: $compactObs"
                )
            }

            val finalMsg = completedSummary
                ?: "Completed autonomous run (reached max $MAX_AUTONOMOUS_STEPS steps). Check Console or Files & Code tab."
            appendLog("[OK] $finalMsg")

            // If Multimodal Live is active & speaker unmuted, announce the concise summary naturally.
            val liveActiveAndUnmuted = MultimodalAgentBridge.getAttachedLiveService()?.state?.value?.let {
                it.isWebSocketConnected && !it.isSpeakerMuted
            } == true
            if (liveActiveAndUnmuted && finalMsg.isNotBlank()) {
                callLocalArcherMcpTool(
                    bearerToken,
                    "multimodal_speak",
                    JSONObject().put("message", finalMsg.take(260))
                )
            }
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
                        "Approve Android UI Action?",
                        targetDesc,
                        "Agent wants to perform: $targetDesc. Say yes to approve or no to cancel."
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

        private suspend fun callGeminiAutonomousStep(
            apiKey: String,
            userGoal: String,
            workspaceListing: String,
            history: List<String>,
            stepIndex: Int
        ): String? = withContext(Dispatchers.IO) {
            val models = (GeminiModelResolver.cached?.brain.orEmpty().take(3) + FALLBACK_PLANNER_MODELS).distinct()

            val systemPrompt = """
                You are Archer Antigravity, an autonomous Android coding & device-control agent running locally inside Archer AI.
                You MUST respond with STRICT valid JSON ONLY (no markdown, no explanation outside JSON).

                Available local MCP tools:
                1. "workspace_list_files": {"relative_path": ""} — list files inside sandbox workspace.
                2. "workspace_read_file": {"relative_path": "index.html"} — read a UTF-8 file from sandbox workspace.
                3. "workspace_write_file": {"relative_path": "index.html", "content": "..."} — create or overwrite a file in sandbox workspace.
                4. "multimodal_see_screen": {"mode": "auto"} — inspect current Android screen ("auto", "fast_ui_tree", or "live_screen").
                5. "multimodal_speak": {"message": "..."} — speak naturally to the user via Multimodal Live.
                6. "multimodal_speak_and_listen": {"message": "...", "timeout_ms": 18000} — ask the user a question and get their spoken reply.
                7. "get_archer_status": {} — read live Archer AI connection and sensor status.
                8. "android_perform_action": {"action": "tap"|"swipe"|"back"|"home"|"launch_app", "x": 0, "y": 0, "end_x": 0, "end_y": 0, "package_name": ""} — interact with Android UI (requires user approval).

                Output format when invoking a tool:
                {"thought": "concise reasoning", "done": false, "tool": "<tool_name>", "arguments": { ... }}

                Output format when task is complete:
                {"thought": "concise reasoning", "done": true, "summary": "concise summary in user's language (Bangla or English)"}

                Rules:
                - You have at most $MAX_AUTONOMOUS_STEPS steps total (currently on step $stepIndex). Be decisive and efficient.
                - When building an HTML/web app (calculator, dashboard, game, portfolio, tool, etc.), write a complete, responsive, dark-modern, single-file HTML/CSS/JS app (e.g., "index.html" or descriptive "<name>.html") with working interactive JavaScript via workspace_write_file, then set done=true immediately.
                - Never use "../" or absolute paths in workspace tools; always use clean relative paths.
                - Never call android_perform_action without checking screen first (unless launching an app or pressing back/home).
            """.trimIndent()

            val userContent = buildString {
                append("USER GOAL:\n").append(userGoal).append("\n\n")
                append("CURRENT WORKSPACE FILES:\n").append(workspaceListing).append("\n\n")
                if (history.isNotEmpty()) {
                    append("PREVIOUS STEPS & OBSERVATIONS:\n")
                    history.takeLast(6).forEach { append("- ").append(it).append('\n') }
                    append('\n')
                }
                append("Decide step $stepIndex/$MAX_AUTONOMOUS_STEPS now. Return ONLY a single JSON object.")
            }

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
            for (model in models.take(4)) {
                val normalizedModel = if (model.startsWith("models/")) model else "models/$model"
                val result = runCatching {
                    val conn = (URL("https://generativelanguage.googleapis.com/v1beta/$normalizedModel:generateContent?key=$apiKey")
                        .openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 8000
                        readTimeout = 45000
                        setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    }
                    try {
                        conn.outputStream.use { it.write(bodyJson.toByteArray(StandardCharsets.UTF_8)) }
                        val code = conn.responseCode
                        if (code != 200) {
                            lastError = "$normalizedModel HTTP $code"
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
                        sb.toString().trim().ifBlank { null }
                    } finally {
                        conn.disconnect()
                    }
                }.onFailure { err ->
                    lastError = err.message ?: err.javaClass.simpleName
                }.getOrNull()

                if (!result.isNullOrBlank()) {
                    return@withContext result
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

        private suspend fun dispatchToExternalHub(prompt: String) {
            val healthy = checkHubHealth()
            if (!healthy) {
                appendLog("[ERR] External agy --hub not reachable on http://$HUB_HOST:$HUB_PORT — start `agy --hub --port 1235` in Termux or via ADB reverse.")
                return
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
            if (response != null) {
                appendLog("[EXT-HUB] ${response.take(1200)}")
            } else {
                appendLog("[ERR] External Hub on 127.0.0.1:$HUB_PORT did not accept /task, /api/task, or JSON-RPC.")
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
                val rawPath = parts[1].substringBefore("?").trim()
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

                // CSRF protection: reject cross-origin requests everywhere; allow only same-origin
                // 127.0.0.1:1235 fetch calls on GET /preview/.
                val origin = headers["origin"]
                if (origin != null) {
                    if (!isPreviewRoute || !origin.equals(HUB_ORIGIN, ignoreCase = true)) {
                        writeHubJson(socket, 403, "Forbidden", JSONObject().put("error", "Origin header rejected"))
                        return
                    }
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
