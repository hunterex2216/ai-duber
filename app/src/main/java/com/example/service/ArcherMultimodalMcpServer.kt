package com.example.service

import android.content.Context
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

    private val _state = MutableStateFlow(ArcherMcpServerState())
    val state: StateFlow<ArcherMcpServerState> = _state.asStateFlow()

    /**
     * Generates (if absent) and persists the private local Bearer token in `context.filesDir/mcp_token.txt`.
     * Never writes the token value to system logs.
     */
    fun getOrCreateBearerToken(context: Context): String {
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

            else -> jsonRpcError(id, -32602, "Unknown MCP tool: $toolName")
        }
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
