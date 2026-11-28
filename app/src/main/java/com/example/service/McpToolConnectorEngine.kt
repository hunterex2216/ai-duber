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
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class McpDiscoveredTool(
    val serverId: String,
    val serverName: String,
    val name: String,
    val description: String,
    val inputSchemaJson: String = "{}"
)

data class McpServerProfile(
    val id: String,
    val name: String,
    val endpointUrl: String,
    val isBuiltIn: Boolean = false,
    val hasAuthToken: Boolean = false,
    val isConnected: Boolean = false,
    val sessionId: String = "",
    val protocolVersion: String = "2024-11-05",
    val statusBn: String = "ডিসকানেক্টেড",
    val tools: List<McpDiscoveredTool> = emptyList()
)

data class McpConnectorState(
    val servers: List<McpServerProfile> = emptyList(),
    val isBusy: Boolean = false,
    val lastToolOutput: String = ""
)

/**
 * Real Model Context Protocol (MCP) JSON-RPC 2.0 Client (Streamable HTTP + SSE support)
 * plus Built-in Local Archer MCP Server so external and local MCP tools work seamlessly
 * in both CLI (`mcp ...`) and Autonomous Agent Brain (`mcp_call`).
 *
 * Security:
 * - Strictly validates `http://` or `https://` endpoint URLs.
 * - Optional Bearer/API tokens are stored encrypted in Android Keystore via [AntigravitySecretVault].
 */
object McpToolConnectorEngine {
    private const val PREFS_NAME = "archer_mcp_servers_v1"
    private const val KEY_SERVERS_JSON = "mcp_servers_json"

    private val rpcIdGen = AtomicInteger(100)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var initialized = false

    private val _state = MutableStateFlow(McpConnectorState(servers = listOf(buildBuiltInArcherServer())))
    val state: StateFlow<McpConnectorState> = _state.asStateFlow()

    private fun buildBuiltInArcherServer(): McpServerProfile = McpServerProfile(
        id = "archer-local",
        name = "archer-local",
        endpointUrl = "internal://archer-mcp",
        isBuiltIn = true,
        isConnected = true,
        statusBn = "🟢 বিল্ট-ইন লোকাল MCP প্রস্তুত (4 টুল)",
        tools = listOf(
            McpDiscoveredTool(
                serverId = "archer-local",
                serverName = "archer-local",
                name = "localhost_status",
                description = "Inspect Archer Localhost server port, hosted files & routes",
                inputSchemaJson = "{}"
            ),
            McpDiscoveredTool(
                serverId = "archer-local",
                serverName = "archer-local",
                name = "device_diagnostics",
                description = "Read live phone RAM, battery, storage footprint & ADB bridge status",
                inputSchemaJson = "{}"
            ),
            McpDiscoveredTool(
                serverId = "archer-local",
                serverName = "archer-local",
                name = "drive_vault_search",
                description = "Search files and memories inside Google Drive /AI_OS_Memory",
                inputSchemaJson = "{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\"}}}"
            ),
            McpDiscoveredTool(
                serverId = "archer-local",
                serverName = "archer-local",
                name = "http_probe",
                description = "Perform an HTTP GET health check on any https:// or 127.0.0.1 URL",
                inputSchemaJson = "{\"type\":\"object\",\"properties\":{\"url\":{\"type\":\"string\"}}}"
            )
        )
    )

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val raw = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_SERVERS_JSON, "[]").orEmpty()
            val savedExternal = parseServers(appCtx, raw)
            _state.update { it.copy(servers = listOf(buildBuiltInArcherServer()) + savedExternal) }
            initialized = true
        }
    }

    fun addServer(
        context: Context,
        name: String,
        endpointUrl: String,
        authToken: String = ""
    ): Pair<Int, String> {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val cleanUrl = endpointUrl.trim()
        if (!cleanUrl.startsWith("http://", ignoreCase = true) && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            return 1 to "❌ MCP URL অবশ্যই http:// বা https:// দিয়ে শুরু হতে হবে।"
        }
        val cleanName = name.trim().replace(Regex("\\s+"), "-").ifBlank { "mcp-${System.currentTimeMillis() % 1000}" }
        val id = "mcp_${cleanName.lowercase(Locale.ROOT)}_${System.currentTimeMillis() % 10000}"
        val cleanToken = authToken.trim()
        if (cleanToken.isNotBlank()) {
            AntigravitySecretVault.saveSecret(appCtx, "mcp_auth_$id", cleanToken)
        }
        val profile = McpServerProfile(
            id = id,
            name = cleanName,
            endpointUrl = cleanUrl,
            isBuiltIn = false,
            hasAuthToken = cleanToken.isNotBlank(),
            statusBn = "সংযুক্তির অপেক্ষায় — Connect চাপুন"
        )
        _state.update { st ->
            st.copy(servers = st.servers.filterNot { it.name.equals(cleanName, ignoreCase = true) && !it.isBuiltIn } + profile)
        }
        persistExternalServers(appCtx)
        return 0 to "✅ MCP সার্ভার '$cleanName' যুক্ত হয়েছে ($cleanUrl) — কানেক্ট করতে: mcp connect $cleanName"
    }

    fun removeServer(context: Context, idOrName: String): Pair<Int, String> {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val target = findServer(idOrName) ?: return 1 to "MCP সার্ভার '$idOrName' পাওয়া যায়নি।"
        if (target.isBuiltIn) return 1 to "বিল্ট-ইন 'archer-local' MCP সার্ভার মুছে ফেলা যাবে না।"
        AntigravitySecretVault.deleteSecret(appCtx, "mcp_auth_${target.id}")
        _state.update { st -> st.copy(servers = st.servers.filterNot { it.id == target.id }) }
        persistExternalServers(appCtx)
        return 0 to "🗑 MCP সার্ভার '${target.name}' মুছে ফেলা হয়েছে।"
    }

    /**
     * Performs real MCP JSON-RPC 2.0 handshake (`initialize` -> `notifications/initialized` -> `tools/list`).
     */
    suspend fun connectAndDiscoverTools(context: Context, idOrName: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val srv = findServer(idOrName) ?: return@withContext 1 to "MCP সার্ভার '$idOrName' পাওয়া যায়নি।"
        if (srv.isBuiltIn) {
            return@withContext 0 to "🟢 'archer-local' MCP প্রস্তুত (${srv.tools.size}টি টুল)।"
        }

        _state.update { it.copy(isBusy = true) }
        updateServer(srv.id) { it.copy(statusBn = "🔌 MCP Handshake চলছে...") }
        val token = AntigravitySecretVault.readSecret(appCtx, "mcp_auth_${srv.id}")

        try {
            // 1. JSON-RPC initialize
            val initParams = JSONObject()
                .put("protocolVersion", "2024-11-05")
                .put("capabilities", JSONObject().put("tools", JSONObject()))
                .put("clientInfo", JSONObject().put("name", "archer-ai-terminal").put("version", "6.0.0"))
            val initRes = sendJsonRpc(srv.endpointUrl, token, "", "initialize", initParams)
            val sessionId = initRes.second

            // 2. notifications/initialized (best-effort notification)
            runCatching {
                sendJsonRpcNotification(srv.endpointUrl, token, sessionId, "notifications/initialized")
            }

            // 3. tools/list
            val listRes = sendJsonRpc(srv.endpointUrl, token, sessionId, "tools/list", JSONObject())
            val resultObj = listRes.first?.optJSONObject("result")
            val toolsArr = resultObj?.optJSONArray("tools") ?: JSONArray()

            val discovered = buildList {
                for (i in 0 until toolsArr.length()) {
                    val t = toolsArr.optJSONObject(i) ?: continue
                    val tName = t.optString("name").trim()
                    if (tName.isBlank()) continue
                    add(
                        McpDiscoveredTool(
                            serverId = srv.id,
                            serverName = srv.name,
                            name = tName,
                            description = t.optString("description", "MCP tool"),
                            inputSchemaJson = t.optJSONObject("inputSchema")?.toString() ?: "{}"
                        )
                    )
                }
            }

            val finalSession = listRes.second.ifBlank { sessionId }
            val connectedOk = (initRes.first != null || listRes.first != null)
            if (!connectedOk) {
                updateServer(srv.id) {
                    it.copy(isConnected = false, statusBn = "❌ সার্ভার থেকে সঠিক MCP JSON-RPC রেসপন্স আসেনি")
                }
                return@withContext 1 to "❌ MCP '${srv.name}' কানেক্ট ব্যর্থ — URL বা Auth Token যাচাই করুন।"
            }

            updateServer(srv.id) {
                it.copy(
                    isConnected = true,
                    sessionId = finalSession,
                    tools = discovered,
                    statusBn = "🟢 কানেক্টেড • ${discovered.size}টি টুল পাওয়া গেছে"
                )
            }
            persistExternalServers(appCtx)

            val summary = buildString {
                appendLine("🟢 MCP '${srv.name}' কানেক্টেড (${discovered.size} tools discovered):")
                discovered.take(15).forEach { appendLine("  • ${it.name} — ${it.description.take(80)}") }
            }.trimEnd()
            0 to summary
        } catch (e: Exception) {
            updateServer(srv.id) {
                it.copy(isConnected = false, statusBn = "❌ ত্রুটি: ${e.message?.take(60) ?: "সংযোগ ব্যর্থ"}")
            }
            1 to "❌ MCP কানেকশন ত্রুটি (${srv.name}): ${e.message ?: e.javaClass.simpleName}"
        } finally {
            _state.update { it.copy(isBusy = false) }
        }
    }

    /**
     * Invokes any discovered MCP tool (either built-in `archer-local` or connected external MCP server).
     */
    suspend fun callTool(
        context: Context,
        serverIdOrName: String,
        toolName: String,
        argumentsJson: String = "{}"
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        ensureInitialized(appCtx)
        val srv = findServer(serverIdOrName)
            ?: _state.value.servers.firstOrNull { s -> s.tools.any { it.name.equals(toolName, ignoreCase = true) } }
            ?: return@withContext 1 to "❌ MCP সার্ভার '$serverIdOrName' বা টুল '$toolName' পাওয়া যায়নি।"

        val argsObj = runCatching {
            if (argumentsJson.isBlank()) JSONObject() else JSONObject(argumentsJson)
        }.getOrElse { JSONObject() }

        if (srv.isBuiltIn) {
            val out = executeBuiltInMcpTool(appCtx, toolName, argsObj)
            _state.update { it.copy(lastToolOutput = out.second) }
            return@withContext out
        }

        _state.update { it.copy(isBusy = true) }
        try {
            val token = AntigravitySecretVault.readSecret(appCtx, "mcp_auth_${srv.id}")
            val params = JSONObject()
                .put("name", toolName)
                .put("arguments", argsObj)
            val (respJson, _) = sendJsonRpc(srv.endpointUrl, token, srv.sessionId, "tools/call", params)
            if (respJson == null) {
                return@withContext 1 to "❌ MCP টুল '$toolName' থেকে রেসপন্স আসেনি।"
            }
            val errObj = respJson.optJSONObject("error")
            if (errObj != null) {
                val msg = "❌ MCP Error (${errObj.optInt("code")}): ${errObj.optString("message")}"
                _state.update { it.copy(lastToolOutput = msg) }
                return@withContext 1 to msg
            }
            val result = respJson.optJSONObject("result")
            val contentArr = result?.optJSONArray("content")
            val formatted = if (contentArr != null && contentArr.length() > 0) {
                buildString {
                    for (i in 0 until contentArr.length()) {
                        val c = contentArr.optJSONObject(i) ?: continue
                        val txt = c.optString("text").ifBlank { c.toString(2) }
                        appendLine(txt)
                    }
                }.trimEnd()
            } else {
                result?.toString(2) ?: respJson.toString(2)
            }
            val isToolError = result?.optBoolean("isError", false) == true
            _state.update { it.copy(lastToolOutput = formatted) }
            (if (isToolError) 1 else 0) to "🔌 [MCP ${srv.name}/$toolName]:\n$formatted"
        } catch (e: Exception) {
            val msg = "❌ MCP Call Exception: ${e.message ?: e.javaClass.simpleName}"
            _state.update { it.copy(lastToolOutput = msg) }
            1 to msg
        } finally {
            _state.update { it.copy(isBusy = false) }
        }
    }

    private suspend fun executeBuiltInMcpTool(ctx: Context, toolName: String, args: JSONObject): Pair<Int, String> {
        return when (toolName.lowercase(Locale.ROOT)) {
            "localhost_status" -> LocalhostServerEngine.handleCliCommand(ctx, listOf("status"))
            "device_diagnostics" -> {
                val sysRes = AgentTerminalEngine.executeCommand(ctx, "sys status", initiatedBy = "AGENT")
                val adbRes = HybridAdbBridgeEngine.handleCliCommand(ctx, listOf("devices"))
                0 to "${sysRes.output}\n${adbRes.second}"
            }
            "drive_vault_search" -> {
                val q = args.optString("query").trim()
                val res = GoogleDriveMemorySyncService.searchGoogleDriveMemory(ctx, q.ifBlank { "memory" }, 8)
                0 to res
            }
            "http_probe" -> {
                val url = args.optString("url").trim()
                if (!url.startsWith("http://127.0.0.1") && !url.startsWith("https://")) {
                    1 to "Only https:// or http://127.0.0.1 URLs are allowed in http_probe."
                } else {
                    val req = Request.Builder().url(url).get().build()
                    runCatching {
                        httpClient.newCall(req).execute().use { r ->
                            0 to "HTTP ${r.code} ${r.message}\n${r.body?.string().orEmpty().take(500)}"
                        }
                    }.getOrElse { 1 to "Probe failed: ${it.message}" }
                }
            }
            else -> 1 to "Unknown built-in MCP tool '$toolName'"
        }
    }

    /**
     * Generates a compact manifest of all connected MCP servers & tools for [AutonomousAgentBrain].
     */
    fun buildAgentMcpToolManifest(): String {
        val connected = _state.value.servers.filter { it.isConnected && it.tools.isNotEmpty() }
        if (connected.isEmpty()) return "None connected."
        return buildString {
            connected.forEach { srv ->
                val list = srv.tools.take(12).joinToString(", ") { "${it.name}(${it.description.take(45)})" }
                appendLine("- Server '${srv.name}': $list")
            }
        }.trimEnd()
    }

    private fun sendJsonRpc(
        url: String,
        authToken: String,
        sessionId: String,
        method: String,
        params: JSONObject
    ): Pair<JSONObject?, String> {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", rpcIdGen.incrementAndGet())
            .put("method", method)
            .put("params", params)
            .toString()

        val reqBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))

        if (authToken.isNotBlank()) {
            val headerVal = if (authToken.startsWith("Bearer ", ignoreCase = true)) authToken else "Bearer $authToken"
            reqBuilder.header("Authorization", headerVal)
        }
        if (sessionId.isNotBlank()) {
            reqBuilder.header("Mcp-Session-Id", sessionId)
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val respSession = resp.header("Mcp-Session-Id").orEmpty()
            val body = resp.body?.string().orEmpty().trim()
            if (!resp.isSuccessful || body.isBlank()) return null to respSession
            val parsed = parseJsonOrSse(body)
            return parsed to respSession
        }
    }

    private fun sendJsonRpcNotification(url: String, authToken: String, sessionId: String, method: String) {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", method)
            .toString()
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody("application/json; charset=UTF-8".toMediaType()))
        if (authToken.isNotBlank()) {
            val headerVal = if (authToken.startsWith("Bearer ", ignoreCase = true)) authToken else "Bearer $authToken"
            reqBuilder.header("Authorization", headerVal)
        }
        if (sessionId.isNotBlank()) {
            reqBuilder.header("Mcp-Session-Id", sessionId)
        }
        httpClient.newCall(reqBuilder.build()).execute().close()
    }

    private fun parseJsonOrSse(raw: String): JSONObject? {
        runCatching { return JSONObject(raw) }
        // Support MCP Streamable HTTP SSE frames (`data: {...}`)
        raw.lines().reversed().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("data:")) {
                val jsonPart = trimmed.removePrefix("data:").trim()
                if (jsonPart.startsWith("{")) {
                    runCatching { return JSONObject(jsonPart) }
                }
            }
        }
        return null
    }

    private fun findServer(idOrName: String): McpServerProfile? {
        val clean = idOrName.trim()
        return _state.value.servers.firstOrNull {
            it.id.equals(clean, ignoreCase = true) || it.name.equals(clean, ignoreCase = true)
        }
    }

    private fun updateServer(id: String, transform: (McpServerProfile) -> McpServerProfile) {
        _state.update { st ->
            st.copy(servers = st.servers.map { if (it.id == id) transform(it) else it })
        }
    }

    private fun persistExternalServers(ctx: Context) {
        val arr = JSONArray()
        _state.value.servers.filterNot { it.isBuiltIn }.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("name", s.name)
                    .put("endpointUrl", s.endpointUrl)
                    .put("hasAuthToken", s.hasAuthToken)
            )
        }
        ctx.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SERVERS_JSON, arr.toString()).apply()
    }

    private fun parseServers(ctx: Context, raw: String): List<McpServerProfile> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                val url = o.optString("endpointUrl")
                if (id.isBlank() || url.isBlank()) continue
                add(
                    McpServerProfile(
                        id = id,
                        name = o.optString("name", id),
                        endpointUrl = url,
                        isBuiltIn = false,
                        hasAuthToken = AntigravitySecretVault.readSecret(ctx, "mcp_auth_$id").isNotBlank(),
                        statusBn = "সেভ করা আছে — Connect চাপুন"
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    // ---------------------------------------------------------------------------------------------
    //  CLI COMMAND HANDLER (`mcp ...`)
    // ---------------------------------------------------------------------------------------------

    suspend fun handleCliCommand(context: Context, args: List<String>): Pair<Int, String> {
        ensureInitialized(context)
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)
        return when (sub) {
            "", "list", "ls" -> {
                val servers = _state.value.servers
                0 to buildString {
                    appendLine("🔌 MCP TOOL SERVERS (${servers.size}):")
                    servers.forEach { s ->
                        val icon = if (s.isConnected) "🟢" else "⚪"
                        appendLine("  $icon ${s.name} -> ${s.endpointUrl} (${s.tools.size} tools) [${s.statusBn}]")
                    }
                }.trimEnd()
            }

            "add" -> {
                val name = rest.getOrNull(0).orEmpty()
                val url = rest.getOrNull(1).orEmpty()
                val token = rest.getOrNull(2).orEmpty()
                if (name.isBlank() || url.isBlank()) {
                    1 to "Usage: mcp add <name> <https://mcp-url> [optional_token]"
                } else {
                    addServer(context, name, url, token)
                }
            }

            "connect", "sync" -> {
                val name = rest.firstOrNull().orEmpty()
                if (name.isBlank()) 1 to "Usage: mcp connect <server_name>"
                else connectAndDiscoverTools(context, name)
            }

            "tools" -> {
                val filter = rest.firstOrNull().orEmpty()
                val targets = if (filter.isBlank()) _state.value.servers else _state.value.servers.filter {
                    it.name.equals(filter, ignoreCase = true)
                }
                val allTools = targets.flatMap { it.tools }
                if (allTools.isEmpty()) 0 to "কোনো MCP টুল পাওয়া যায়নি। আগে 'mcp connect <server>' চালান।"
                else 0 to buildString {
                    appendLine("🛠️ DISCOVERED MCP TOOLS (${allTools.size}):")
                    allTools.forEach { t -> appendLine("  • [${t.serverName}] ${t.name} — ${t.description.take(80)}") }
                }.trimEnd()
            }

            "call", "run" -> {
                val srv = rest.getOrNull(0).orEmpty()
                val tool = rest.getOrNull(1).orEmpty()
                val jsonArgs = rest.drop(2).joinToString(" ").ifBlank { "{}" }
                if (srv.isBlank() || tool.isBlank()) {
                    1 to "Usage: mcp call <server_name> <tool_name> [{\"arg\":\"val\"}]"
                } else {
                    callTool(context, srv, tool, jsonArgs)
                }
            }

            "remove", "rm", "delete" -> {
                val name = rest.firstOrNull().orEmpty()
                if (name.isBlank()) 1 to "Usage: mcp remove <server_name>" else removeServer(context, name)
            }

            else -> 1 to "Usage: mcp list | add <name> <url> [token] | connect <name> | tools [name] | call <srv> <tool> [json] | remove <name>"
        }
    }
}
