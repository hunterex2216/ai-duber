package com.example.service

import android.content.Context
import android.content.Intent
import android.util.Log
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
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

data class ArcherMcpServerState(
    val isRunning: Boolean = false,
    val host: String = ArcherMultimodalMcpServer.LOOPBACK_HOST,
    val port: Int = ArcherMultimodalMcpServer.MCP_PORT,
    val isPortBusy: Boolean = false,
    val statusText: String = "Antigravity MCP: 127.0.0.1:1236",
    val lastError: String = "",
    val handledRequests: Int = 0
)

/**
 * Lightweight local HTTP + JSON-RPC 2.0 MCP Server bound strictly to `127.0.0.1:1236`.
 *
 * Security Guarantees:
 * - Strictly bound to `InetAddress.getLoopbackAddress()` (`127.0.0.1`) on fixed port `1236`.
 * - Persists a cryptographically random 256-bit Bearer token in app-private `context.filesDir/mcp_token.txt`.
 * - Enforces constant-time `Authorization: Bearer <token>` validation on all MCP JSON-RPC requests.
 * - Rejects any HTTP request containing an `Origin` header (`403 Forbidden`) to prevent browser CSRF.
 * - Bounds header & body reads with socket timeouts so stalled local clients cannot block threads.
 */
object ArcherMultimodalMcpServer {

    private const val TAG = "ArcherMultimodalMcp"
    const val LOOPBACK_HOST = "127.0.0.1"
    const val MCP_PORT = 1236
    private const val TOKEN_FILE_NAME = "mcp_token.txt"
    private const val PROTOCOL_VERSION = "2024-11-05"
    private const val MAX_HEADER_BYTES = 16 * 1024
    private const val MAX_BODY_BYTES = 256 * 1024

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serverLock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var cachedToken: String = ""

    @Volatile
    private var appContextRef: Context? = null

    private val _state = MutableStateFlow(ArcherMcpServerState())
    val state: StateFlow<ArcherMcpServerState> = _state.asStateFlow()

    /**
     * Generates (if absent) and persists the private local Bearer token in `context.filesDir/mcp_token.txt`.
     * Never writes the token value to system logs.
     */
    fun getOrCreateBearerToken(context: Context): String {
        appContextRef = context.applicationContext
        val current = cachedToken
        if (current.length >= 32) return current

        synchronized(serverLock) {
            if (cachedToken.length >= 32) return cachedToken
            val tokenFile = File(context.applicationContext.filesDir, TOKEN_FILE_NAME)
            val existing = runCatching {
                if (tokenFile.exists()) tokenFile.readText(StandardCharsets.UTF_8).trim() else ""
            }.getOrDefault("")

            if (existing.length >= 32) {
                cachedToken = existing
                return existing
            }

            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            val generated = bytes.joinToString("") { "%02x".format(it) }
            runCatching {
                tokenFile.writeText(generated, StandardCharsets.UTF_8)
                tokenFile.setReadable(false, false)
                tokenFile.setReadable(true, true)
                tokenFile.setWritable(false, false)
                tokenFile.setWritable(true, true)
            }
            cachedToken = generated
            return generated
        }
    }

    /**
     * Starts the local MCP server strictly on `127.0.0.1:1236`.
     * Safe to call multiple times (idempotent if already running).
     */
    fun start(context: Context): Boolean {
        val appCtx = context.applicationContext
        val token = getOrCreateBearerToken(appCtx)
        if (token.isBlank()) return false

        synchronized(serverLock) {
            if (serverSocket != null && serverSocket?.isClosed == false && acceptJob?.isActive == true) {
                return true
            }
            stopInternalLocked()

            val loopback = InetAddress.getLoopbackAddress()
            val bound: ServerSocket = try {
                ServerSocket(MCP_PORT, 32, loopback)
            } catch (be: BindException) {
                Log.w(TAG, "Fixed MCP port $MCP_PORT is already in use.")
                _state.update {
                    it.copy(
                        isRunning = false,
                        isPortBusy = true,
                        lastError = "Port $MCP_PORT is busy"
                    )
                }
                return false
            } catch (e: Exception) {
                Log.w(TAG, "Failed to bind MCP server on $LOOPBACK_HOST:$MCP_PORT: ${e.message}")
                _state.update {
                    it.copy(
                        isRunning = false,
                        isPortBusy = false,
                        lastError = e.message ?: "Bind error"
                    )
                }
                return false
            }

            serverSocket = bound
            _state.update {
                it.copy(
                    isRunning = true,
                    host = LOOPBACK_HOST,
                    port = MCP_PORT,
                    isPortBusy = false,
                    statusText = "Antigravity MCP: $LOOPBACK_HOST:$MCP_PORT",
                    lastError = ""
                )
            }

            acceptJob = scope.launch {
                Log.i(TAG, "ArcherMultimodalMcpServer listening strictly on $LOOPBACK_HOST:$MCP_PORT")
                while (isActive) {
                    val client = try {
                        bound.accept()
                    } catch (_: IOException) {
                        break
                    }
                    scope.launch {
                        handleClientConnection(client, token)
                    }
                }
            }
            return true
        }
    }

    /**
     * Cleanly stops the local MCP server and closes the listening socket.
     */
    fun stop() {
        synchronized(serverLock) {
            stopInternalLocked()
        }
        _state.update {
            it.copy(
                isRunning = false,
                isPortBusy = false
            )
        }
        Log.i(TAG, "ArcherMultimodalMcpServer stopped.")
    }

    private fun stopInternalLocked() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    // ---------------------------------------------------------------------------------------------
    // HTTP + JSON-RPC 2.0 TRANSPORT
    // ---------------------------------------------------------------------------------------------

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String
    )

    private suspend fun handleClientConnection(socket: Socket, expectedToken: String) {
        try {
            socket.soTimeout = 10_000
            val req = readHttpRequest(socket) ?: run {
                writeJsonResponse(socket, 400, "Bad Request", JSONObject().put("error", "Malformed HTTP request"))
                return
            }

            // Strict anti-CSRF guard: reject any request carrying a browser Origin header.
            if (req.headers.containsKey("origin")) {
                writeJsonResponse(
                    socket,
                    403,
                    "Forbidden",
                    JSONObject().put("error", "Browser Origin header is not permitted on local MCP server")
                )
                return
            }

            val cleanPath = req.path.substringBefore("?").trim()

            // Diagnostic health probe: GET /health -> {"status":"ok","port":1236}
            if (req.method.equals("GET", ignoreCase = true) && cleanPath == "/health") {
                _state.update { it.copy(handledRequests = it.handledRequests + 1) }
                writeJsonResponse(
                    socket,
                    200,
                    "OK",
                    JSONObject()
                        .put("status", "ok")
                        .put("port", MCP_PORT)
                )
                return
            }

            // All other endpoints require POST + valid Authorization: Bearer <token>
            val authHeader = req.headers["authorization"].orEmpty().trim()
            if (!isAuthorizedBearer(authHeader, expectedToken)) {
                writeJsonResponse(
                    socket,
                    401,
                    "Unauthorized",
                    JSONObject().put("error", "Missing or invalid Bearer token")
                )
                return
            }

            if (!req.method.equals("POST", ignoreCase = true)) {
                writeJsonResponse(
                    socket,
                    405,
                    "Method Not Allowed",
                    JSONObject().put("error", "Use POST for MCP JSON-RPC 2.0 or GET /health")
                )
                return
            }

            if (cleanPath != "/" && cleanPath != "/mcp" && cleanPath != "/rpc") {
                writeJsonResponse(
                    socket,
                    404,
                    "Not Found",
                    JSONObject().put("error", "Unknown endpoint: $cleanPath")
                )
                return
            }

            val rpcJson = runCatching { JSONObject(req.body) }.getOrNull()
            if (rpcJson == null) {
                writeJsonResponse(
                    socket,
                    400,
                    "Bad Request",
                    jsonRpcError(JSONObject.NULL, -32700, "Parse error: invalid JSON payload")
                )
                return
            }

            _state.update { it.copy(handledRequests = it.handledRequests + 1) }
            val responseJson = handleJsonRpcRequest(rpcJson)
            if (responseJson == null) {
                // JSON-RPC notification (no id): return 202 Accepted with empty JSON object.
                writeJsonResponse(socket, 202, "Accepted", JSONObject())
            } else {
                writeJsonResponse(socket, 200, "OK", responseJson)
            }
        } catch (e: Exception) {
            runCatching {
                writeJsonResponse(
                    socket,
                    500,
                    "Internal Server Error",
                    jsonRpcError(JSONObject.NULL, -32603, "Internal server error: ${e.javaClass.simpleName}")
                )
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun isAuthorizedBearer(authHeader: String, expectedToken: String): Boolean {
        if (!authHeader.startsWith("Bearer ", ignoreCase = true)) return false
        val provided = authHeader.substring(7).trim()
        if (provided.isEmpty() || expectedToken.isEmpty()) return false
        return MessageDigest.isEqual(
            provided.toByteArray(StandardCharsets.UTF_8),
            expectedToken.toByteArray(StandardCharsets.UTF_8)
        )
    }

    private suspend fun handleJsonRpcRequest(rpc: JSONObject): JSONObject? {
        val hasId = rpc.has("id") && !rpc.isNull("id")
        val id: Any = if (hasId) rpc.get("id") else JSONObject.NULL
        val method = rpc.optString("method", "").trim()
        val params = rpc.optJSONObject("params") ?: JSONObject()

        return when (method) {
            "initialize" -> {
                val result = JSONObject().apply {
                    put("protocolVersion", PROTOCOL_VERSION)
                    put(
                        "capabilities",
                        JSONObject().put("tools", JSONObject().put("listChanged", false))
                    )
                    put(
                        "serverInfo",
                        JSONObject()
                            .put("name", "archer-multimodal-mcp")
                            .put("version", "1.0.0")
                    )
                }
                jsonRpcResult(id, result)
            }

            "notifications/initialized" -> {
                if (hasId) jsonRpcResult(id, JSONObject()) else null
            }

            "ping" -> jsonRpcResult(id, JSONObject())

            "tools/list" -> jsonRpcResult(id, JSONObject().put("tools", buildToolsDeclaration()))

            "tools/call" -> {
                val toolName = params.optString("name", "").trim()
                val args = params.optJSONObject("arguments") ?: JSONObject()
                executeToolCall(id, toolName, args)
            }

            else -> {
                if (!hasId) null
                else jsonRpcError(id, -32601, "Method not found: $method")
            }
        }
    }

    private fun buildToolsDeclaration(): JSONArray = JSONArray().apply {
        put(
            JSONObject().apply {
                put("name", "multimodal_speak")
                put("description", "Speak a message naturally through Archer AI Multimodal Live voice (Bangla/English) while animating the 3D Holographic Globe.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().put(
                                "message",
                                JSONObject()
                                    .put("type", "string")
                                    .put("description", "The message for Archer AI to speak aloud.")
                            )
                        )
                        put("required", JSONArray().put("message"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "multimodal_speak_and_listen")
                put("description", "Speak a message through Archer AI Multimodal Live, keep the microphone open for the user's spoken reply, and return the captured reply transcript.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().apply {
                                put(
                                    "message",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "The prompt or question to speak aloud to the user.")
                                )
                                put(
                                    "timeout_ms",
                                    JSONObject()
                                        .put("type", "integer")
                                        .put("description", "Optional reply wait timeout in milliseconds (default 20000).")
                                        .put("default", 20000)
                                )
                            }
                        )
                        put("required", JSONArray().put("message"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "multimodal_see_screen")
                put("description", "Inspect the Android screen using FastVisionRouter: fast_ui_tree (millisecond Accessibility tree), live_screen (compact JPEG capture), or auto (UI tree first, auto-attaches JPEG if visual/WebView).")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().put(
                                "mode",
                                JSONObject()
                                    .put("type", "string")
                                    .put("enum", JSONArray().put("auto").put("fast_ui_tree").put("live_screen"))
                                    .put("default", "auto")
                                    .put("description", "Vision routing mode: auto, fast_ui_tree, or live_screen.")
                            )
                        )
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "get_archer_status")
                put("description", "Report live readiness of MultimodalLiveService, PermanentScreenCaptureService, CubeAccessibilityService, and this MCP server.")
                put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject())
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "workspace_list_files")
                put("description", "List files and folders strictly inside Archer AI's private sandbox workspace (filesDir/linux_root/workspace).")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().put(
                                "relative_path",
                                JSONObject()
                                    .put("type", "string")
                                    .put("default", "")
                                    .put("description", "Optional relative subdirectory inside workspace.")
                            )
                        )
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "workspace_read_file")
                put("description", "Read a UTF-8 text or code file strictly inside filesDir/linux_root/workspace (capped at 256 KB).")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().put(
                                "relative_path",
                                JSONObject()
                                    .put("type", "string")
                                    .put("description", "Relative file path inside workspace (e.g. index.html or src/app.js).")
                            )
                        )
                        put("required", JSONArray().put("relative_path"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "workspace_write_file")
                put("description", "Create or write a UTF-8 text/code file strictly inside filesDir/linux_root/workspace.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().apply {
                                put(
                                    "relative_path",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "Relative file path inside workspace (e.g. calculator.html).")
                                )
                                put(
                                    "content",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "Full UTF-8 file content to write.")
                                )
                            }
                        )
                        put("required", JSONArray().put("relative_path").put("content"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "android_perform_action")
                put("description", "Safely perform an Android UI action (tap, swipe, back, home, or launch_app) via CubeAccessibilityService / PackageManager.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().apply {
                                put(
                                    "action",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray().put("tap").put("swipe").put("back").put("home").put("launch_app"))
                                        .put("description", "Android UI action to execute.")
                                )
                                put("x", JSONObject().put("type", "integer").put("description", "X coordinate for tap or swipe start."))
                                put("y", JSONObject().put("type", "integer").put("description", "Y coordinate for tap or swipe start."))
                                put("end_x", JSONObject().put("type", "integer").put("description", "End X coordinate for swipe."))
                                put("end_y", JSONObject().put("type", "integer").put("description", "End Y coordinate for swipe."))
                                put("package_name", JSONObject().put("type", "string").put("description", "Target Android package name for launch_app."))
                            }
                        )
                        put("required", JSONArray().put("action"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "terminal_exec")
                put("description", "Execute a POSIX shell command inside Archer AI's private Linux sandbox (filesDir/linux_root/workspace) and return stdout/stderr + exit code.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().apply {
                                put("command", JSONObject().put("type", "string").put("description", "Shell command to execute inside workspace."))
                                put("timeout_ms", JSONObject().put("type", "integer").put("default", 12000).put("description", "Execution timeout in milliseconds (1500-20000)."))
                            }
                        )
                        put("required", JSONArray().put("command"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "browser_navigate")
                put("description", "Navigate Archer AI's built-in sandboxed browser to a local dev server URL (http://127.0.0.1:<port>/...), workspace HTML file, or HTTPS URL.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().put("url", JSONObject().put("type", "string").put("description", "Target URL or workspace HTML relative path (e.g. index.html)."))
                        )
                        put("required", JSONArray().put("url"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "browser_inspect_dom")
                put("description", "Inspect the live DOM of Archer AI's built-in browser: returns page title, URL, visible text, interactive elements with CSS selectors, and JS console errors.")
                put(
                    "inputSchema",
                    JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject())
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "browser_interact")
                put("description", "Interact with the live page in Archer AI's built-in browser: click an element, type text into an input, or evaluate JavaScript.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().apply {
                                put(
                                    "action",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray().put("click").put("type").put("eval_js"))
                                        .put("description", "Interaction action: click, type, or eval_js.")
                                )
                                put("selector", JSONObject().put("type", "string").put("description", "CSS selector for click or type."))
                                put("text", JSONObject().put("type", "string").put("description", "Text to type for action=type."))
                                put("script", JSONObject().put("type", "string").put("description", "JavaScript body returning a value for action=eval_js."))
                            }
                        )
                        put("required", JSONArray().put("action"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "adb_shell")
                put("description", "Execute a real shell command over Archer AI's Wireless ADB TCP connection (127.0.0.1 or local LAN) and return stdout.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().apply {
                                put("command", JSONObject().put("type", "string").put("description", "ADB shell command to execute (e.g. dumpsys battery, pm list packages -3, input keyevent 4)."))
                                put("timeout_ms", JSONObject().put("type", "integer").put("default", 12000).put("description", "Timeout in milliseconds (2000-25000)."))
                            }
                        )
                        put("required", JSONArray().put("command"))
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "drive_read_brain_memory")
                put("description", "Read live Google Drive (/AI_OS_Memory) brain summary and search persistent cloud memories, past runs, and saved code.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().put("query", JSONObject().put("type", "string").put("default", "RECENT").put("description", "Search keyword or 'RECENT' to read latest Drive Brain memory."))
                        )
                    }
                )
            }
        )
        put(
            JSONObject().apply {
                put("name", "drive_save_brain_memory")
                put("description", "Save a permanent brain memory note, learned preference, or workspace snapshot into Google Drive (/AI_OS_Memory). Always gated by Ask-Before-Save.")
                put(
                    "inputSchema",
                    JSONObject().apply {
                        put("type", "object")
                        put(
                            "properties",
                            JSONObject().apply {
                                put("title", JSONObject().put("type", "string").put("description", "Short descriptive title or filename (e.g. project_notes.md or index.html)."))
                                put("content", JSONObject().put("type", "string").put("description", "UTF-8 memory note or file content to persist in Google Drive /AI_OS_Memory."))
                                put(
                                    "category",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray().put("memory").put("code").put("agent_run"))
                                        .put("default", "memory")
                                        .put("description", "Drive subfolder target: memory, code, or agent_run.")
                                )
                            }
                        )
                        put("required", JSONArray().put("title").put("content"))
                    }
                )
            }
        )
    }

    private suspend fun executeToolCall(
        id: Any,
        toolName: String,
        args: JSONObject
    ): JSONObject {
        return when (toolName) {
            "multimodal_speak" -> {
                val message = args.optString("message", "").trim()
                if (message.isBlank()) {
                    return jsonRpcError(id, -32602, "Invalid params: 'message' is required")
                }
                val ok = MultimodalAgentBridge.speakViaMultimodal(message)
                val payload = JSONObject()
                    .put("spoken", ok)
                    .put("message", message)
                mcpToolResult(id, text = payload.toString(), isError = !ok)
            }

            "multimodal_speak_and_listen" -> {
                val message = args.optString("message", "").trim()
                if (message.isBlank()) {
                    return jsonRpcError(id, -32602, "Invalid params: 'message' is required")
                }
                val timeoutMs = args.optLong("timeout_ms", 20000L).coerceIn(3000L, 120000L)
                val reply = MultimodalAgentBridge.speakAndListenViaMultimodal(message, timeoutMs)
                val timedOut = reply.startsWith("TIMEOUT:")
                val payload = JSONObject()
                    .put("prompt_spoken", message)
                    .put("user_reply", reply)
                    .put("timed_out", timedOut)
                mcpToolResult(id, text = payload.toString(), isError = false)
            }

            "multimodal_see_screen" -> {
                val mode = args.optString("mode", "auto")
                val vision = FastVisionRouter.captureScreen(modeRaw = mode, includeVisualContextDescription = true)
                val content = JSONArray().apply {
                    put(
                        JSONObject()
                            .put("type", "text")
                            .put("text", vision.toJson(includeBase64Field = true).toString())
                    )
                    if (vision.imageAttached && vision.jpegBase64.isNotBlank()) {
                        put(
                            JSONObject()
                                .put("type", "image")
                                .put("data", vision.jpegBase64)
                                .put("mimeType", "image/jpeg")
                        )
                    }
                }
                jsonRpcResult(
                    id,
                    JSONObject()
                        .put("content", content)
                        .put("isError", false)
                )
            }

            "get_archer_status" -> {
                val statusJson = MultimodalAgentBridge.getLiveStatusJson()
                mcpToolResult(id, text = statusJson.toString(2), isError = false)
            }

            "workspace_list_files" -> {
                val ctx = appContextRef ?: return jsonRpcError(id, -32603, "MCP server context unavailable")
                val relPath = args.optString("relative_path", "").trim()
                val entries = AntigravityRuntimeManager.listWorkspaceFiles(ctx, relPath)
                    ?: return mcpToolResult(
                        id,
                        text = JSONObject().put("ok", false).put("error", "Path traversal blocked or invalid path").toString(),
                        isError = true
                    )
                val arr = JSONArray()
                entries.forEach { e ->
                    arr.put(
                        JSONObject()
                            .put("relative_path", e.relativePath)
                            .put("name", e.name)
                            .put("is_directory", e.isDirectory)
                            .put("size_bytes", e.sizeBytes)
                    )
                }
                val out = JSONObject()
                    .put("ok", true)
                    .put("relative_path", relPath)
                    .put("count", entries.size)
                    .put("entries", arr)
                mcpToolResult(id, text = out.toString(), isError = false)
            }

            "workspace_read_file" -> {
                val ctx = appContextRef ?: return jsonRpcError(id, -32603, "MCP server context unavailable")
                val relPath = args.optString("relative_path", "").trim()
                if (relPath.isBlank()) {
                    return jsonRpcError(id, -32602, "Invalid params: 'relative_path' is required")
                }
                val (ok, result) = AntigravityRuntimeManager.readWorkspaceFile(ctx, relPath)
                val out = JSONObject().put("ok", ok).put("relative_path", relPath)
                if (ok) out.put("content", result).put("size_chars", result.length) else out.put("error", result)
                mcpToolResult(id, text = out.toString(), isError = !ok)
            }

            "workspace_write_file" -> {
                val ctx = appContextRef ?: return jsonRpcError(id, -32603, "MCP server context unavailable")
                val relPath = args.optString("relative_path", "").trim()
                if (relPath.isBlank() || !args.has("content")) {
                    return jsonRpcError(id, -32602, "Invalid params: 'relative_path' and 'content' are required")
                }
                val content = args.optString("content", "")
                val written = AntigravityRuntimeManager.writeWorkspaceFile(ctx, relPath, content)
                    ?: return mcpToolResult(
                        id,
                        text = JSONObject()
                            .put("ok", false)
                            .put("error", "Write rejected (invalid/traversal path or exceeds 256 KB limit)")
                            .toString(),
                        isError = true
                    )
                val cleanRel = relPath.trimStart('/', '\\').replace('\\', '/')
                if (cleanRel.endsWith(".html", ignoreCase = true) || cleanRel.endsWith(".htm", ignoreCase = true)) {
                    AntigravityHubService.notifyHtmlWritten(cleanRel)
                }
                val out = JSONObject()
                    .put("ok", true)
                    .put("relative_path", cleanRel)
                    .put("bytes_written", written.length())
                    .put("preview_url", "http://${AntigravityHubService.HUB_HOST}:${AntigravityHubService.HUB_PORT}/preview/$cleanRel")
                mcpToolResult(id, text = out.toString(), isError = false)
            }

            "android_perform_action" -> {
                val ctx = appContextRef ?: return jsonRpcError(id, -32603, "MCP server context unavailable")
                val action = args.optString("action", "").trim().lowercase(Locale.ROOT)
                executeAndroidPerformAction(id, ctx, action, args)
            }

            "terminal_exec" -> {
                val ctx = appContextRef ?: return jsonRpcError(id, -32603, "MCP server context unavailable")
                val command = args.optString("command", "").trim()
                if (command.isBlank()) {
                    return jsonRpcError(id, -32602, "Invalid params: 'command' is required")
                }
                val timeoutMs = args.optLong("timeout_ms", 12_000L).coerceIn(1500L, 20_000L)
                val (exitCode, output) = AntigravityTerminalEngine.execForMcp(ctx, command, timeoutMs)
                val payload = JSONObject()
                    .put("ok", exitCode == 0)
                    .put("exit_code", exitCode)
                    .put("output", output)
                mcpToolResult(id, text = payload.toString(), isError = exitCode != 0)
            }

            "browser_navigate" -> {
                val url = args.optString("url", "").trim()
                if (url.isBlank()) {
                    return jsonRpcError(id, -32602, "Invalid params: 'url' is required")
                }
                val res = AntigravityBrowserBridge.navigate(url)
                mcpToolResult(id, text = res.toString(), isError = !res.optBoolean("ok", false))
            }

            "browser_inspect_dom" -> {
                val res = AntigravityBrowserBridge.inspectDom()
                mcpToolResult(id, text = res.toString(), isError = !res.optBoolean("ok", false))
            }

            "browser_interact" -> {
                val action = args.optString("action", "").trim()
                if (action.isBlank()) {
                    return jsonRpcError(id, -32602, "Invalid params: 'action' is required")
                }
                val res = AntigravityBrowserBridge.interact(
                    action = action,
                    selector = args.optString("selector", ""),
                    text = args.optString("text", ""),
                    script = args.optString("script", "")
                )
                mcpToolResult(id, text = res.toString(), isError = !res.optBoolean("ok", false))
            }

            "adb_shell" -> {
                val command = args.optString("command", "").trim()
                if (command.isBlank()) {
                    return jsonRpcError(id, -32602, "Invalid params: 'command' is required")
                }
                val timeoutMs = args.optLong("timeout_ms", 12_000L).coerceIn(2000L, 25_000L)
                val (ok, output) = AntigravityAdbBridge.execShell(command, timeoutMs)
                val payload = JSONObject()
                    .put("ok", ok)
                    .put("transport", "wireless_adb")
                    .put("output", output)
                mcpToolResult(id, text = payload.toString(), isError = !ok)
            }

            "drive_read_brain_memory" -> {
                val ctx = appContextRef ?: return jsonRpcError(id, -32603, "MCP server context unavailable")
                val query = args.optString("query", "RECENT").trim().ifBlank { "RECENT" }
                val summary = GoogleDriveMemorySyncService.buildLiveCloudBrainContextForPrompt()
                val searchRes = runCatching {
                    GoogleDriveMemorySyncService.searchGoogleDriveMemory(ctx, query, limit = 8)
                }.getOrDefault("")
                val payload = JSONObject()
                    .put("ok", true)
                    .put("drive_connected", GoogleDriveMemorySyncService.state.value.isConnected)
                    .put("brain_summary", summary.take(2000))
                    .put("search_results", searchRes.take(2000))
                mcpToolResult(id, text = payload.toString(), isError = false)
            }

            "drive_save_brain_memory" -> {
                val ctx = appContextRef ?: return jsonRpcError(id, -32603, "MCP server context unavailable")
                val title = args.optString("title", "").trim()
                val content = args.optString("content", "")
                if (title.isBlank() || content.isBlank()) {
                    return jsonRpcError(id, -32602, "Invalid params: 'title' and 'content' are required")
                }
                val category = args.optString("category", "memory").trim().lowercase(Locale.ROOT)
                val subFolder = when (category) {
                    "code" -> GoogleDriveMemorySyncService.SUBFOLDER_CODE
                    "agent_run" -> GoogleDriveMemorySyncService.SUBFOLDER_AGENT_RUNS
                    else -> GoogleDriveMemorySyncService.SUBFOLDER_MEMORIES
                }
                val fileName = if (title.contains('.')) title else "${title.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.md"
                val ok = GoogleDriveMemorySyncService.backupGeneratedFileToDrive(
                    context = ctx,
                    fileName = fileName,
                    mimeType = if (fileName.endsWith(".html", true)) "text/html" else "text/plain",
                    contentBytes = content.toByteArray(StandardCharsets.UTF_8),
                    summaryDescription = "Antigravity Brain ($category): $title",
                    targetSubFolder = subFolder
                )
                val payload = JSONObject()
                    .put("ok", ok)
                    .put("file_name", fileName)
                    .put("drive_folder", "/${GoogleDriveMemorySyncService.AI_OS_MEMORY_FOLDER_NAME}/$subFolder")
                    .put("message", if (ok) "Saved to Google Drive /AI_OS_Memory/$subFolder/$fileName" else "Saved locally — will sync to Google Drive once connected.")
                mcpToolResult(id, text = payload.toString(), isError = false)
            }

            else -> jsonRpcError(id, -32602, "Unknown MCP tool: $toolName")
        }
    }

    private suspend fun executeAndroidPerformAction(
        id: Any,
        ctx: Context,
        action: String,
        args: JSONObject
    ): JSONObject {
        val (ok, transport, detail) = AntigravityAdbBridge.performUnifiedDeviceAction(
            context = ctx,
            action = action,
            x = args.optInt("x", -1),
            y = args.optInt("y", -1),
            endX = args.optInt("end_x", -1),
            endY = args.optInt("end_y", -1),
            text = args.optString("text", ""),
            packageName = args.optString("package_name", "")
        )
        val resultJson = JSONObject()
            .put("ok", ok)
            .put("action", action)
            .put("transport", transport)
            .put("detail", detail)
        return mcpToolResult(id, text = resultJson.toString(), isError = !ok)
    }

    private fun mcpToolResult(id: Any, text: String, isError: Boolean): JSONObject {
        val content = JSONArray().put(
            JSONObject()
                .put("type", "text")
                .put("text", text)
        )
        return jsonRpcResult(
            id,
            JSONObject()
                .put("content", content)
                .put("isError", isError)
        )
    }

    private fun jsonRpcResult(id: Any, result: JSONObject): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun jsonRpcError(id: Any, code: Int, message: String): JSONObject = JSONObject().apply {
        put("jsonrpc", "2.0")
        put("id", id)
        put(
            "error",
            JSONObject()
                .put("code", code)
                .put("message", message)
        )
    }

    private fun readHttpRequest(socket: Socket): ParsedHttpRequest? {
        val input = BufferedInputStream(socket.getInputStream())
        val headerBuf = ByteArrayOutputStream()
        var matched = 0
        while (headerBuf.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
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
        if (matched != 4) return null

        val headerText = headerBuf.toString(StandardCharsets.UTF_8.name())
        val lines = headerText.split("\r\n").filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null

        val requestLineParts = lines[0].split(" ")
        if (requestLineParts.size < 2) return null
        val method = requestLineParts[0].trim()
        val path = requestLineParts[1].trim()

        val headers = HashMap<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon > 0) {
                val key = line.substring(0, colon).trim().lowercase(Locale.ROOT)
                val value = line.substring(colon + 1).trim()
                headers[key] = value
            }
        }

        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        if (contentLength > MAX_BODY_BYTES) return null

        val bodyBytes = ByteArray(contentLength)
        var offset = 0
        while (offset < contentLength) {
            val read = input.read(bodyBytes, offset, contentLength - offset)
            if (read == -1) break
            offset += read
        }

        val body = if (offset > 0) String(bodyBytes, 0, offset, StandardCharsets.UTF_8) else ""
        return ParsedHttpRequest(method = method, path = path, headers = headers, body = body)
    }

    private fun writeJsonResponse(
        socket: Socket,
        statusCode: Int,
        statusMessage: String,
        jsonBody: JSONObject
    ) {
        val payload = jsonBody.toString().toByteArray(StandardCharsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 ").append(statusCode).append(' ').append(statusMessage).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n")
            append("Content-Length: ").append(payload.size).append("\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)

        val out = socket.getOutputStream()
        out.write(headers)
        out.write(payload)
        out.flush()
    }
}
