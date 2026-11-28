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
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.BindException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android 14+ Compliant Foreground Service (`foregroundServiceType="dataSync"`) running the
 * Archer Antigravity Engine Hub on `127.0.0.1:1235`.
 *
 * Dual-Mode Architecture:
 * 1. **Built-in Kotlin Hub Mode** (default): Runs a loopback HTTP Hub server on `127.0.0.1:1235`
 *    and dispatches tasks end-to-end using Step 1's local MCP server (`http://127.0.0.1:1236/mcp`
 *    with `filesDir/mcp_token.txt`) plus [AutonomousAgentBrain] & private `linux_root/workspace`.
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
        private const val MCP_ENDPOINT_URL = "http://127.0.0.1:1236/mcp"
        private const val MAX_CONSOLE_LINES = 250
        private const val MAX_HTTP_HEADER_BYTES = 16 * 1024
        private const val MAX_HTTP_BODY_BYTES = 128 * 1024

        private const val ACTION_START_HUB = "com.example.action.START_ANTIGRAVITY_HUB"
        private const val ACTION_STOP_HUB = "com.example.action.STOP_ANTIGRAVITY_HUB"
        private const val EXTRA_EXTERNAL_MODE = "extra_external_mode"
        private const val EXTRA_GEMINI_API_KEY = "extra_gemini_api_key"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val hubLock = Any()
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

        fun stopCurrentTask() {
            val wasRunning = _isTaskRunning.value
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
         * Probes `http://127.0.0.1:1235/health` (or root `/`) strictly on loopback.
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
                            if (ok) {
                                delay(6000L)
                            } else {
                                delay(3500L)
                            }
                        }
                    }
                    return
                }

                // Built-in Hub Mode: bind strictly to 127.0.0.1:1235
                val loopback = InetAddress.getLoopbackAddress()
                val bound = try {
                    ServerSocket(HUB_PORT, 32, loopback)
                } catch (_: BindException) {
                    // Port 1235 is already occupied (likely an external agy --hub running on loopback!)
                    _isHubRunning.value = true
                    _isExternalHubMode.value = true
                    appendLog("[HUB] Port $HUB_PORT already active — auto-attaching in External Hub Mode.")
                    externalHealthJob = scope.launch {
                        checkHubHealth()
                    }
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
                appendLog("[HUB] 🟢 Built-in Antigravity Hub listening on http://$HUB_HOST:$HUB_PORT")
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

        private suspend fun executeInBuiltInHub(context: Context, prompt: String) {
            val lower = prompt.lowercase(Locale.ROOT).trim()
            val token = ArcherMultimodalMcpServer.getOrCreateBearerToken(context)

            when {
                lower == "/status" || lower == "status" || lower == "get_archer_status" -> {
                    appendLog("[MCP] Calling get_archer_status -> 127.0.0.1:1236/mcp")
                    val res = callLocalArcherMcpTool(token, "get_archer_status", JSONObject())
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
                    // Full autonomous coding/agent workflow grounded with live Step 1 MCP status
                    appendLog("[MCP] Grounding context via 127.0.0.1:1236/mcp (get_archer_status)...")
                    val statusSummary = callLocalArcherMcpTool(token, "get_archer_status", JSONObject())
                    appendLog("[MCP] Ready (${statusSummary.length} bytes telemetry).")
                    appendLog("[AGY] Dispatching autonomous task into Archer Brain + Workspace...")

                    val doneSignal = kotlinx.coroutines.CompletableDeferred<String>()
                    AutonomousAgentBrain.launchBossOrder(
                        context = context,
                        bossOrder = prompt,
                        apiKey = cachedGeminiApiKey,
                        openTerminal = false,
                        onCompleted = { report ->
                            if (!doneSignal.isCompleted) doneSignal.complete(report)
                        }
                    )

                    // Mirror live autonomous step progress into the Antigravity console while waiting.
                    val mirrorJob = scope.launch {
                        var lastStepCount = 0
                        while (isActive && !doneSignal.isCompleted) {
                            val st = AutonomousAgentBrain.state.value
                            if (st.steps.size > lastStepCount) {
                                st.steps.drop(lastStepCount).forEach { step ->
                                    appendLog("[STEP ${step.stepIndex}] ${step.toolName}: ${step.thoughtBn.take(140)}")
                                }
                                lastStepCount = st.steps.size
                            }
                            delay(500L)
                        }
                    }

                    val finalReport = try {
                        doneSignal.await()
                    } finally {
                        mirrorJob.cancel()
                    }

                    // Persist a run artifact into private linux_root/workspace if code was generated
                    val codeBuf = AgentTerminalEngine.state.value.activeCodeBuffer
                    val codeName = AgentTerminalEngine.state.value.activeFileName
                    if (codeBuf.isNotBlank() && codeName.isNotBlank()) {
                        val saved = AntigravityRuntimeManager.writeWorkspaceFile(context, codeName, codeBuf)
                        if (saved != null) {
                            appendLog("[WORK] Saved workspace artifact: ${saved.name} (${codeBuf.length} chars)")
                        }
                    }
                    appendLog("[OK] $finalReport")
                }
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
         * Calls Step 1's [ArcherMultimodalMcpServer] over real loopback HTTP JSON-RPC 2.0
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
        // BUILT-IN LOOPBACK HTTP HUB HANDLER (`127.0.0.1:1235`)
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
                val path = parts[1].substringBefore("?").trim()
                val headers = HashMap<String, String>()
                for (i in 1 until lines.size) {
                    val colon = lines[i].indexOf(':')
                    if (colon > 0) {
                        headers[lines[i].substring(0, colon).trim().lowercase(Locale.ROOT)] =
                            lines[i].substring(colon + 1).trim()
                    }
                }

                // Reject browser-originated CSRF requests
                if (headers.containsKey("origin")) {
                    writeHubJson(socket, 403, "Forbidden", JSONObject().put("error", "Origin header rejected"))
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
                    method.equals("GET", ignoreCase = true) && (path == "/health" || path == "/") -> {
                        writeHubJson(
                            socket,
                            200,
                            "OK",
                            JSONObject()
                                .put("status", "ok")
                                .put("mode", "embedded")
                                .put("port", HUB_PORT)
                                .put("mcp_endpoint", MCP_ENDPOINT_URL)
                                .put("task_running", _isTaskRunning.value)
                        )
                    }

                    method.equals("POST", ignoreCase = true) && (path == "/task" || path == "/api/task") -> {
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

        private fun writeHubJson(socket: Socket, code: Int, reason: String, body: JSONObject) {
            val payload = body.toString().toByteArray(StandardCharsets.UTF_8)
            val head = buildString {
                append("HTTP/1.1 ").append(code).append(' ').append(reason).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n")
                append("Content-Length: ").append(payload.size).append("\r\n")
                append("Cache-Control: no-store\r\n")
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
