package com.example.service

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class LocalhostHttpLog(
    val id: Long,
    val timestamp: String,
    val method: String,
    val path: String,
    val statusCode: Int,
    val durationMs: Long
)

data class LocalhostServerState(
    val isRunning: Boolean = false,
    val requestedPort: Int = 8080,
    val activePort: Int = 8080,
    val wasAutoPortSwitched: Boolean = false,
    val portNoticeBn: String = "",
    val baseUrl: String = "http://127.0.0.1:8080",
    val previewUrl: String = "http://127.0.0.1:8080/",
    val hostedFiles: List<String> = emptyList(),
    val customRoutes: List<String> = emptyList(),
    val requestLogs: List<LocalhostHttpLog> = emptyList(),
    val totalRequestsServed: Int = 0
)

/**
 * Real Pure-Kotlin Localhost Web & JSON API Server (`127.0.0.1`).
 *
 * Security & Play-Policy Guarantees:
 * - Strictly bound to `InetAddress.getLoopbackAddress()` (`127.0.0.1`) — never exposed to external LAN/WAN.
 * - Zero dynamic native/DEX code loading.
 * - Automatic Busy-Port Switching: if `preferredPort` is busy, automatically scans `preferredPort+1..preferredPort+25`
 *   and falls back to an OS-assigned ephemeral free port (`0`) so the server never fails on `Address already in use`.
 */
object LocalhostServerEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val logIdGen = java.util.concurrent.atomic.AtomicLong(1L)

    private val virtualFiles = ConcurrentHashMap<String, Pair<String, String>>() // path -> (mimeType, content)
    private val customApiRoutes = ConcurrentHashMap<String, Pair<String, String>>() // path -> (mimeType, payload)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var appContextRef: Context? = null

    private val _state = MutableStateFlow(LocalhostServerState())
    val state: StateFlow<LocalhostServerState> = _state.asStateFlow()

    init {
        seedDefaultDashboard()
    }

    private fun seedDefaultDashboard() {
        val welcomeHtml = """
            <!doctype html>
            <html lang="en">
            <head>
              <meta charset="utf-8"/>
              <meta name="viewport" content="width=device-width,initial-scale=1"/>
              <title>Archer AI • Localhost Runtime</title>
              <style>
                *{box-sizing:border-box}
                body{margin:0;background:#020B06;color:#E6FFF2;font-family:monospace;padding:18px;min-height:100vh;}
                .card{background:#061710;border:1px solid #00FF8855;border-radius:14px;padding:16px;margin-bottom:14px;}
                h1{margin:0 0 8px;color:#00FF88;font-size:18px;letter-spacing:.5px;}
                p{margin:0 0 10px;color:#A7D7C5;font-size:13px;line-height:1.5;}
                .pill{display:inline-block;background:#00FF8822;border:1px solid #00FF88;color:#00FF88;padding:3px 9px;border-radius:999px;font-size:11px;margin-right:6px;}
                button{background:#00FF88;color:#020B06;border:none;border-radius:8px;padding:9px 14px;font-weight:700;font-family:monospace;cursor:pointer;margin-right:8px;margin-top:6px;}
                pre{background:#020805;border:1px solid #143122;border-radius:10px;padding:12px;color:#00F0FF;overflow:auto;font-size:12px;white-space:pre-wrap;}
              </style>
            </head>
            <body>
              <div class="card">
                <h1>⚡ ARCHER AI • ANTIGRAVITY LOCALHOST</h1>
                <p>Live Pure-Kotlin HTTP &amp; API Server running strictly on <strong>127.0.0.1</strong>.</p>
                <span class="pill">LOCALHOST LIVE</span>
                <span class="pill">AUTO-PORT SWITCH</span>
                <span class="pill">MCP + BOT READY</span>
              </div>
              <div class="card">
                <p><strong>Live API Endpoints:</strong></p>
                <button onclick="probe('/api/health')">GET /api/health</button>
                <button onclick="probe('/api/status')">GET /api/status</button>
                <button onclick="probe('/api/bots')">GET /api/bots</button>
                <button onclick="probe('/api/mcp/tools')">GET /api/mcp/tools</button>
                <pre id="out">Tap any endpoint above to inspect live JSON response...</pre>
              </div>
              <script>
                async function probe(path){
                  const out=document.getElementById('out');
                  out.textContent='Fetching '+path+' ...';
                  try{
                    const t0=performance.now();
                    const r=await fetch(path);
                    const txt=await r.text();
                    const ms=Math.round(performance.now()-t0);
                    out.textContent='HTTP '+r.status+' ('+ms+'ms)\n'+txt;
                  }catch(e){ out.textContent='Error: '+e; }
                }
              </script>
            </body>
            </html>
        """.trimIndent()
        virtualFiles["/"] = "text/html; charset=UTF-8" to welcomeHtml
        virtualFiles["/index.html"] = "text/html; charset=UTF-8" to welcomeHtml
        syncHostedLists()
    }

    /**
     * Starts the loopback server on [preferredPort] with automatic busy-port switching.
     */
    @Synchronized
    fun startServer(context: Context, preferredPort: Int = 8080): Pair<Int, String> {
        appContextRef = context.applicationContext
        val safeRequested = preferredPort.coerceIn(1024, 65000)

        // If already running on the exact requested port, keep it alive smoothly
        val existing = serverSocket
        if (existing != null && !existing.isClosed && _state.value.isRunning && _state.value.activePort == safeRequested) {
            return 0 to "🌐 Localhost আগে থেকেই চালু আছে: ${_state.value.baseUrl}"
        }
        stopServerInternal()

        val loopback = InetAddress.getLoopbackAddress()
        var boundSocket: ServerSocket? = null
        var boundPort = safeRequested
        var switched = false

        // 1. Try preferred port, then scan preferred+1..preferred+25 automatically
        for (candidate in safeRequested..(safeRequested + 25).coerceAtMost(65530)) {
            try {
                boundSocket = ServerSocket(candidate, 32, loopback)
                boundPort = candidate
                switched = (candidate != safeRequested)
                break
            } catch (_: BindException) {
                // Busy port — automatically try the next free port!
            } catch (_: IOException) {
                // Continue scanning
            }
        }

        // 2. Final fallback: OS-assigned ephemeral free port (0)
        if (boundSocket == null) {
            try {
                boundSocket = ServerSocket(0, 32, loopback)
                boundPort = boundSocket.localPort
                switched = (boundPort != safeRequested)
            } catch (e: Exception) {
                return 1 to "❌ Localhost চালু করা যায়নি: ${e.message ?: "Socket error"}"
            }
        }

        serverSocket = boundSocket
        val baseUrl = "http://127.0.0.1:$boundPort"
        val noticeBn = if (switched) {
            "⚠️ Port $safeRequested ব্যস্ত ছিল — অটোমেটিক Port $boundPort-এ সুইচ করে চালু হয়েছে!"
        } else {
            "✅ Localhost সার্ভার Port $boundPort-এ লাইভ হয়েছে।"
        }

        _state.update {
            it.copy(
                isRunning = true,
                requestedPort = safeRequested,
                activePort = boundPort,
                wasAutoPortSwitched = switched,
                portNoticeBn = noticeBn,
                baseUrl = baseUrl,
                previewUrl = "$baseUrl/"
            )
        }
        syncHostedLists()

        val socketRef = boundSocket
        acceptJob = scope.launch {
            while (isActive && !socketRef.isClosed) {
                try {
                    val client = socketRef.accept()
                    launch { handleClientSocket(client) }
                } catch (_: IOException) {
                    if (socketRef.isClosed) break
                }
            }
        }

        AgentTerminalEngine.appendLine(
            kind = if (switched) TerminalLineKind.RISK_GATE else TerminalLineKind.SUCCESS,
            text = "🌐 $noticeBn ($baseUrl)",
            actor = "SYS"
        )
        return 0 to "$noticeBn\nURL: $baseUrl"
    }

    @Synchronized
    fun stopServer(): Pair<Int, String> {
        val wasRunning = _state.value.isRunning
        stopServerInternal()
        _state.update {
            it.copy(
                isRunning = false,
                wasAutoPortSwitched = false,
                portNoticeBn = "⏹ Localhost সার্ভার বন্ধ করা হয়েছে।"
            )
        }
        return 0 to if (wasRunning) "⏹ Localhost সার্ভার বন্ধ হয়েছে।" else "Localhost সার্ভার আগে থেকেই বন্ধ ছিল।"
    }

    private fun stopServerInternal() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    /**
     * Publishes HTML/JS/CSS/JSON/Text straight into the live Localhost server and updates the preview URL.
     */
    fun publishFile(
        context: Context,
        fileName: String,
        content: String,
        setAsIndex: Boolean = true,
        autoStartIfStopped: Boolean = true
    ): String {
        val cleanName = fileName.trim().removePrefix("/").ifBlank { "index.html" }
        val lower = cleanName.lowercase(Locale.ROOT)
        val mime = when {
            lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html; charset=UTF-8"
            lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript; charset=UTF-8"
            lower.endsWith(".css") -> "text/css; charset=UTF-8"
            lower.endsWith(".json") -> "application/json; charset=UTF-8"
            lower.endsWith(".svg") -> "image/svg+xml"
            else -> "text/plain; charset=UTF-8"
        }

        val finalContent = if (lower.endsWith(".js") && setAsIndex) {
            // Wrap raw JS in an interactive live preview page for "/" while keeping raw .js at "/<name>"
            virtualFiles["/$cleanName"] = mime to content
            val runnerHtml = """
                <!doctype html><html><head><meta charset="utf-8"/>
                <meta name="viewport" content="width=device-width,initial-scale=1"/>
                <title>$cleanName • Localhost</title>
                <style>body{background:#020B06;color:#00FF88;font-family:monospace;padding:16px;}pre{white-space:pre-wrap;background:#05150E;padding:12px;border-radius:10px;border:1px solid #00FF8844;}</style>
                </head><body><h3>⚡ Running /$cleanName on Localhost</h3><pre id="log"></pre>
                <script>
                  const el=document.getElementById('log');
                  const _log=console.log;
                  console.log=(...a)=>{el.textContent+=a.map(x=>typeof x==='object'?JSON.stringify(x,null,2):String(x)).join(' ')+'\n';_log(...a);};
                  window.onerror=(m,s,l)=>{el.textContent+='[ERR L'+l+'] '+m+'\n';};
                </script>
                <script src="/$cleanName"></script></body></html>
            """.trimIndent()
            virtualFiles["/"] = "text/html; charset=UTF-8" to runnerHtml
            virtualFiles["/index.html"] = "text/html; charset=UTF-8" to runnerHtml
            runnerHtml
        } else {
            virtualFiles["/$cleanName"] = mime to content
            if (setAsIndex && (lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".txt"))) {
                virtualFiles["/"] = mime to content
                if (lower.endsWith(".html") || lower.endsWith(".htm")) {
                    virtualFiles["/index.html"] = mime to content
                }
            }
            content
        }

        if (autoStartIfStopped && !_state.value.isRunning) {
            startServer(context, _state.value.activePort)
        }
        val targetPath = if (setAsIndex && (lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".js"))) {
            "/"
        } else {
            "/$cleanName"
        }
        val fullUrl = "${_state.value.baseUrl}$targetPath"
        _state.update { it.copy(previewUrl = fullUrl) }
        syncHostedLists()
        if (finalContent.isNotEmpty()) {
            AgentTerminalEngine.appendLine(
                kind = TerminalLineKind.SUCCESS,
                text = "🚀 Published '$cleanName' (${content.length} chars) -> $fullUrl",
                actor = "SYS"
            )
        }
        return fullUrl
    }

    fun registerCustomRoute(
        context: Context,
        rawPath: String,
        payload: String,
        autoStart: Boolean = true
    ): Pair<Int, String> {
        val cleanPath = "/" + rawPath.trim().trimStart('/')
        if (cleanPath == "/" || cleanPath.length < 2) {
            return 1 to "Usage: serve route /api/custom {\"ok\":true}"
        }
        val trimmedPayload = payload.trim()
        val isJson = (trimmedPayload.startsWith("{") && trimmedPayload.endsWith("}")) ||
            (trimmedPayload.startsWith("[") && trimmedPayload.endsWith("]"))
        val mime = if (isJson) "application/json; charset=UTF-8" else "text/plain; charset=UTF-8"
        customApiRoutes[cleanPath] = mime to trimmedPayload
        if (autoStart && !_state.value.isRunning) {
            startServer(context, _state.value.activePort)
        }
        syncHostedLists()
        val url = "${_state.value.baseUrl}$cleanPath"
        return 0 to "✅ Custom route ready: $url"
    }

    fun setPreviewUrl(url: String) {
        val clean = url.trim()
        if (clean.startsWith("http://127.0.0.1") || clean.startsWith("http://localhost") || clean.startsWith("https://")) {
            _state.update { it.copy(previewUrl = clean) }
        }
    }

    private fun syncHostedLists() {
        _state.update {
            it.copy(
                hostedFiles = virtualFiles.keys.sorted(),
                customRoutes = customApiRoutes.keys.sorted()
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    //  HTTP/1.1 REQUEST HANDLER (Strictly Localhost 127.0.0.1)
    // ---------------------------------------------------------------------------------------------

    private fun handleClientSocket(socket: Socket) {
        val t0 = System.currentTimeMillis()
        var method = "GET"
        var path = "/"
        var statusCode = 200
        try {
            socket.use { sock ->
                sock.soTimeout = 10_000
                val input = BufferedInputStream(sock.getInputStream())
                val rawHeaderBytes = readHeaders(input) ?: return
                val headerText = String(rawHeaderBytes, StandardCharsets.UTF_8)
                val lines = headerText.split("\r\n")
                val reqLine = lines.firstOrNull().orEmpty().split(" ")
                method = reqLine.getOrNull(0)?.uppercase(Locale.ROOT).orEmpty().ifBlank { "GET" }
                val rawTarget = reqLine.getOrNull(1).orEmpty().ifBlank { "/" }
                path = rawTarget.substringBefore("?")
                val query = rawTarget.substringAfter("?", "")

                var contentLength = 0
                for (i in 1 until lines.size) {
                    val line = lines[i]
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull()?.coerceIn(0, 512 * 1024) ?: 0
                    }
                }
                val bodyText = if (contentLength > 0) {
                    val buf = ByteArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val n = input.read(buf, readTotal, contentLength - readTotal)
                        if (n <= 0) break
                        readTotal += n
                    }
                    String(buf, 0, readTotal, StandardCharsets.UTF_8)
                } else ""

                val (code, mime, responseBody) = routeRequest(method, path, query, bodyText)
                statusCode = code
                val bodyBytes = responseBody.toByteArray(StandardCharsets.UTF_8)
                val statusPhrase = when (code) {
                    200 -> "OK"
                    201 -> "Created"
                    400 -> "Bad Request"
                    404 -> "Not Found"
                    else -> "Internal Server Error"
                }
                val respHeader = buildString {
                    append("HTTP/1.1 $code $statusPhrase\r\n")
                    append("Content-Type: $mime\r\n")
                    append("Content-Length: ${bodyBytes.size}\r\n")
                    append("Cache-Control: no-store\r\n")
                    append("X-Powered-By: Archer-Antigravity-Localhost\r\n")
                    append("Connection: close\r\n\r\n")
                }
                val out = sock.getOutputStream()
                out.write(respHeader.toByteArray(StandardCharsets.UTF_8))
                out.write(bodyBytes)
                out.flush()
            }
        } catch (_: Exception) {
            statusCode = 500
        } finally {
            val dur = System.currentTimeMillis() - t0
            recordHttpLog(method, path, statusCode, dur)
        }
    }

    private fun routeRequest(
        method: String,
        path: String,
        query: String,
        body: String
    ): Triple<Int, String, String> {
        val ctx = appContextRef
        return when {
            path == "/api/health" -> {
                val j = JSONObject()
                    .put("status", "ok")
                    .put("runtime", "Archer AI Antigravity Localhost")
                    .put("port", _state.value.activePort)
                    .put("autoPortSwitched", _state.value.wasAutoPortSwitched)
                    .put("timestamp", System.currentTimeMillis())
                Triple(200, "application/json; charset=UTF-8", j.toString(2))
            }

            path == "/api/status" -> {
                val termSt = AgentTerminalEngine.state.value
                val brainSt = AutonomousAgentBrain.state.value
                val botSt = LocalBotRunnerEngine.state.value
                val mcpSt = McpToolConnectorEngine.state.value
                val adbSt = HybridAdbBridgeEngine.state.value
                val j = JSONObject()
                    .put("localhostUrl", _state.value.baseUrl)
                    .put("activePort", _state.value.activePort)
                    .put("brainMode", brainSt.mode.name)
                    .put("activeWorkspaceFile", termSt.activeFileName)
                    .put("runningBots", botSt.bots.count { it.isRunning })
                    .put("connectedMcpServers", mcpSt.servers.count { it.isConnected })
                    .put("discoveredMcpTools", mcpSt.servers.sumOf { it.tools.size })
                    .put("wirelessAdbConnected", adbSt.isWirelessConnected)
                Triple(200, "application/json; charset=UTF-8", j.toString(2))
            }

            path == "/api/routes" -> {
                val j = JSONObject()
                    .put("hostedFiles", JSONArray(virtualFiles.keys.sorted()))
                    .put("customApiRoutes", JSONArray(customApiRoutes.keys.sorted()))
                Triple(200, "application/json; charset=UTF-8", j.toString(2))
            }

            path == "/api/bots" -> {
                val arr = JSONArray()
                LocalBotRunnerEngine.state.value.bots.forEach { b ->
                    arr.put(
                        JSONObject()
                            .put("id", b.id)
                            .put("name", b.name)
                            .put("type", b.type.name)
                            .put("isRunning", b.isRunning)
                            .put("runCount", b.runCount)
                            .put("lastStatus", b.lastStatusBn)
                    )
                }
                Triple(200, "application/json; charset=UTF-8", JSONObject().put("bots", arr).toString(2))
            }

            path == "/api/mcp/tools" -> {
                val arr = JSONArray()
                McpToolConnectorEngine.state.value.servers.forEach { srv ->
                    srv.tools.forEach { t ->
                        arr.put(
                            JSONObject()
                                .put("server", srv.name)
                                .put("tool", t.name)
                                .put("description", t.description)
                        )
                    }
                }
                Triple(200, "application/json; charset=UTF-8", JSONObject().put("tools", arr).toString(2))
            }

            path == "/api/echo" -> {
                val j = JSONObject()
                    .put("method", method)
                    .put("path", path)
                    .put("query", runCatching { URLDecoder.decode(query, "UTF-8") }.getOrDefault(query))
                    .put("body", body)
                Triple(200, "application/json; charset=UTF-8", j.toString(2))
            }

            path.startsWith("/bot/") -> {
                val botId = path.removePrefix("/bot/").substringBefore("/").trim()
                val resJson = LocalBotRunnerEngine.handleIncomingWebhook(ctx, botId, method, query, body)
                Triple(200, "application/json; charset=UTF-8", resJson)
            }

            customApiRoutes.containsKey(path) -> {
                val (mime, payload) = customApiRoutes[path]!!
                Triple(200, mime, payload)
            }

            virtualFiles.containsKey(path) -> {
                val (mime, content) = virtualFiles[path]!!
                Triple(200, mime, content)
            }

            else -> {
                val notFound = JSONObject()
                    .put("error", "not_found")
                    .put("path", path)
                    .put("tip", "Use 'serve route $path {\"ok\":true}' or 'serve publish' in Archer Terminal.")
                    .toString(2)
                Triple(404, "application/json; charset=UTF-8", notFound)
            }
        }
    }

    private fun readHeaders(input: BufferedInputStream): ByteArray? {
        val out = ByteArrayOutputStream()
        var prev3 = 0
        var prev2 = 0
        var prev1 = 0
        var count = 0
        while (count < 16384) {
            val b = input.read()
            if (b == -1) return if (out.size() > 0) out.toByteArray() else null
            out.write(b)
            count++
            if (prev3 == '\r'.code && prev2 == '\n'.code && prev1 == '\r'.code && b == '\n'.code) {
                return out.toByteArray()
            }
            prev3 = prev2
            prev2 = prev1
            prev1 = b
        }
        return out.toByteArray()
    }

    private fun recordHttpLog(method: String, path: String, statusCode: Int, durationMs: Long) {
        val entry = LocalhostHttpLog(
            id = logIdGen.incrementAndGet(),
            timestamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()),
            method = method,
            path = path,
            statusCode = statusCode,
            durationMs = durationMs
        )
        _state.update {
            it.copy(
                requestLogs = (listOf(entry) + it.requestLogs).take(60),
                totalRequestsServed = it.totalRequestsServed + 1
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    //  CLI COMMAND HANDLER (`serve ...` / `localhost ...`)
    // ---------------------------------------------------------------------------------------------

    fun handleCliCommand(context: Context, args: List<String>): Pair<Int, String> {
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)
        return when (sub) {
            "", "status" -> {
                val st = _state.value
                0 to buildString {
                    appendLine("🌐 LOCALHOST SERVER STATUS (127.0.0.1)")
                    appendLine("  Running  : ${st.isRunning}")
                    appendLine("  URL      : ${st.baseUrl} (Requested: ${st.requestedPort}, Active: ${st.activePort})")
                    if (st.wasAutoPortSwitched) {
                        appendLine("  PortSwap : ${st.portNoticeBn}")
                    }
                    appendLine("  Requests : ${st.totalRequestsServed}")
                    appendLine("  Files    : ${st.hostedFiles.joinToString(", ")}")
                    append("  Routes   : ${if (st.customRoutes.isEmpty()) "(built-in /api/*)" else st.customRoutes.joinToString(", ")}")
                }
            }

            "start", "up", "run" -> {
                val port = rest.firstOrNull()?.toIntOrNull() ?: _state.value.requestedPort
                startServer(context, port)
            }

            "stop", "down" -> stopServer()

            "publish", "deploy" -> {
                val termSt = AgentTerminalEngine.state.value
                val targetName = rest.firstOrNull()?.trim().orEmpty().ifBlank { termSt.activeFileName.ifBlank { "index.html" } }
                val code = termSt.activeCodeBuffer
                if (code.isBlank()) {
                    1 to "RAM ওয়ার্কস্পেসে কোনো কোড নেই — আগে কোড লিখুন বা লোড করুন।"
                } else {
                    val url = publishFile(context, targetName, code, setAsIndex = true, autoStartIfStopped = true)
                    0 to "🚀 '$targetName' লোকালহোস্টে লাইভ হয়েছে: $url"
                }
            }

            "route", "api" -> {
                val path = rest.firstOrNull().orEmpty()
                val payload = rest.drop(1).joinToString(" ").ifBlank { "{\"ok\":true,\"from\":\"archer-localhost\"}" }
                registerCustomRoute(context, path, payload, autoStart = true)
            }

            "routes", "ls" -> {
                val st = _state.value
                0 to buildString {
                    appendLine("🌐 Live Localhost Endpoints (${st.baseUrl}):")
                    appendLine("  • GET /api/health | /api/status | /api/routes | /api/bots | /api/mcp/tools | /api/echo")
                    appendLine("  • Files: ${st.hostedFiles.joinToString(", ")}")
                    if (st.customRoutes.isNotEmpty()) {
                        append("  • Custom: ${st.customRoutes.joinToString(", ")}")
                    }
                }.trimEnd()
            }

            "logs" -> {
                val logs = _state.value.requestLogs.take(15)
                if (logs.isEmpty()) 0 to "কোনো HTTP রিকোয়েস্ট লগ এখনো আসেনি।"
                else 0 to logs.joinToString("\n") { "[${it.timestamp}] ${it.method} ${it.path} -> HTTP ${it.statusCode} (${it.durationMs}ms)" }
            }

            else -> 1 to "Usage: serve start [port] | stop | status | publish [file] | route </api/x> <json> | routes | logs"
        }
    }
}
