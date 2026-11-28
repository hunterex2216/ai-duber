package com.example.service

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

enum class TerminalLineKind {
    COMMAND,
    THOUGHT,
    STDOUT,
    STDERR,
    SYSTEM,
    SUCCESS,
    RISK_GATE
}

data class TerminalLine(
    val id: Long,
    val timestamp: String,
    val kind: TerminalLineKind,
    val actor: String, // "BOSS", "AGENT", "SYS"
    val text: String,
    val exitCode: Int? = null
)

data class TerminalExecutionResult(
    val command: String,
    val exitCode: Int,
    val output: String,
    val durationMs: Long
)

data class SandboxExecutionRequest(
    val requestId: Long,
    val htmlDocument: String,
    val title: String
)

enum class LiveWritePhase(val labelBn: String) {
    IDLE("প্রস্তুত"),
    PLANNING("১. পরিকল্পনা তৈরি হচ্ছে..."),
    WRITING("২. লাইন বাই লাইন লেখা হচ্ছে..."),
    VERIFYING("৩. অডিট ও যাচাই চলছে..."),
    SERVING("৪. লোকালহোস্টে লাইভ হচ্ছে..."),
    DONE("✅ লেখা ও প্রসেস সম্পন্ন")
}

data class LiveWritingProcessState(
    val isActive: Boolean = false,
    val phase: LiveWritePhase = LiveWritePhase.IDLE,
    val targetFileName: String = "",
    val languageOrType: String = "",
    val statusDetailBn: String = "",
    val streamedContent: String = "",
    val linesWritten: Int = 0,
    val totalLines: Int = 0,
    val charsWritten: Int = 0,
    val totalChars: Int = 0
)

data class AgentTerminalState(
    val entries: List<TerminalLine> = emptyList(),
    val isRunningCommand: Boolean = false,
    val activeCommandLabel: String = "",
    val activeFileName: String = "",
    val activeLanguage: String = "",
    val activeCodeBuffer: String = "",
    val lastCodeAuditSummary: String = "",
    val lastCodeAuditIssueCount: Int = 0,
    val pendingSandboxRequest: SandboxExecutionRequest? = null,
    val lastSandboxHtml: String = "",
    val lastSandboxConsoleOutput: String = "",
    val liveWriting: LiveWritingProcessState = LiveWritingProcessState(),
    val lastDriveFlushStatusBn: String = "☁️ 100% RAM + Google Drive-Only (0 B Local)"
)

/**
 * Built-in Full-Stack Agent Terminal Engine (100% RAM + Direct Google Drive Cloud Storage).
 * Play-Policy Compliant: ZERO dynamic native/DEX code loading; uses an isolated WebView JS/HTML sandbox
 * + real multi-language static syntax/security inspector + live Drive, GitHub, Messages, Network & System tools.
 */
object AgentTerminalEngine {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lineIdGen = AtomicLong(1L)
    private val sandboxReqGen = AtomicLong(1L)
    private val pendingSandboxWaiters = ConcurrentHashMap<Long, CompletableDeferred<Pair<Boolean, String>>>()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow(
        AgentTerminalState(
            entries = listOf(
                TerminalLine(
                    id = 0L,
                    timestamp = nowClock(),
                    kind = TerminalLineKind.SYSTEM,
                    actor = "SYS",
                    text = "ARCHER ANTIGRAVITY TERMINAL v6.0 READY • Localhost Auto-Port + Bots + MCP + Hybrid ADB\nType 'help' for CLI commands (serve, bot, mcp, adb, drive, gh, code) or type any Boss order!"
                )
            )
        )
    )
    val state: StateFlow<AgentTerminalState> = _state.asStateFlow()

    @Volatile
    var isSandboxWebViewAttached: Boolean = false

    private fun nowClock(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    fun appendLine(
        kind: TerminalLineKind,
        text: String,
        actor: String = "SYS",
        exitCode: Int? = null
    ) {
        val clean = text.trimEnd()
        if (clean.isBlank()) return
        val entry = TerminalLine(
            id = lineIdGen.incrementAndGet(),
            timestamp = nowClock(),
            kind = kind,
            actor = actor,
            text = clean,
            exitCode = exitCode
        )
        _state.update { st ->
            st.copy(entries = (st.entries + entry).takeLast(220))
        }
    }

    fun clearConsole() {
        _state.update {
            it.copy(
                entries = listOf(
                    TerminalLine(
                        id = lineIdGen.incrementAndGet(),
                        timestamp = nowClock(),
                        kind = TerminalLineKind.SYSTEM,
                        actor = "SYS",
                        text = "Terminal cleared (RAM buffer reset • 0 B local disk used)."
                    )
                )
            )
        }
    }

    fun loadCodeIntoRamWorkspace(fileName: String, code: String, languageHint: String = "") {
        val detectedLang = languageHint.ifBlank { detectLanguageFromFileName(fileName, code) }
        val linesCount = if (code.isEmpty()) 0 else code.lines().size
        _state.update {
            it.copy(
                activeFileName = fileName,
                activeLanguage = detectedLang,
                activeCodeBuffer = code,
                liveWriting = it.liveWriting.copy(
                    targetFileName = fileName,
                    languageOrType = detectedLang,
                    streamedContent = code,
                    linesWritten = linesCount,
                    totalLines = linesCount,
                    charsWritten = code.length,
                    totalChars = code.length
                )
            )
        }
        if (detectedLang == "HTML" || detectedLang == "JavaScript") {
            _state.update { it.copy(lastSandboxHtml = wrapRunnableHtml(code, detectedLang)) }
        }
    }

    fun updateLiveWritePhase(
        phase: LiveWritePhase,
        targetFileName: String = _state.value.liveWriting.targetFileName,
        languageOrType: String = _state.value.liveWriting.languageOrType,
        statusDetailBn: String = ""
    ) {
        _state.update { st ->
            st.copy(
                liveWriting = st.liveWriting.copy(
                    isActive = phase != LiveWritePhase.IDLE && phase != LiveWritePhase.DONE,
                    phase = phase,
                    targetFileName = targetFileName.ifBlank { st.liveWriting.targetFileName },
                    languageOrType = languageOrType.ifBlank { st.liveWriting.languageOrType },
                    statusDetailBn = statusDetailBn.ifBlank { phase.labelBn }
                )
            )
        }
    }

    /**
     * Streams newly authored code, HTML apps, bot scripts, or any written content progressively
     * line-by-line so the user sees the full Antigravity live writing process in real time!
     */
    suspend fun streamWriteIntoWorkspace(
        fileName: String,
        content: String,
        languageHint: String = "",
        detailBn: String = ""
    ) {
        val detectedLang = languageHint.ifBlank { detectLanguageFromFileName(fileName, content) }
        val allLines = content.lines()
        val totalLines = allLines.size
        val totalChars = content.length
        _state.update {
            it.copy(
                activeFileName = fileName,
                activeLanguage = detectedLang,
                liveWriting = LiveWritingProcessState(
                    isActive = true,
                    phase = LiveWritePhase.WRITING,
                    targetFileName = fileName,
                    languageOrType = detectedLang,
                    statusDetailBn = detailBn.ifBlank { "✍️ '$fileName' ($detectedLang) লেখা চলছে..." },
                    streamedContent = "",
                    linesWritten = 0,
                    totalLines = totalLines,
                    charsWritten = 0,
                    totalChars = totalChars
                )
            )
        }

        // Progressive line batching capped to ~1.4s total so even large files stream smoothly without lag
        val batches = 16.coerceAtMost(totalLines.coerceAtLeast(1))
        val linesPerBatch = ((totalLines + batches - 1) / batches).coerceAtLeast(1)
        val built = StringBuilder()
        var currentLine = 0
        while (currentLine < totalLines) {
            val end = (currentLine + linesPerBatch).coerceAtMost(totalLines)
            for (i in currentLine until end) {
                if (i > 0) built.append('\n')
                built.append(allLines[i])
            }
            currentLine = end
            val snapshot = built.toString()
            _state.update { st ->
                st.copy(
                    activeCodeBuffer = snapshot,
                    liveWriting = st.liveWriting.copy(
                        isActive = true,
                        phase = LiveWritePhase.WRITING,
                        streamedContent = snapshot,
                        linesWritten = currentLine,
                        totalLines = totalLines,
                        charsWritten = snapshot.length,
                        totalChars = totalChars
                    )
                )
            }
            delay(65L)
        }

        loadCodeIntoRamWorkspace(fileName, content, detectedLang)
        _state.update { st ->
            st.copy(
                liveWriting = st.liveWriting.copy(
                    isActive = false,
                    phase = LiveWritePhase.DONE,
                    statusDetailBn = "✅ '$fileName' ($totalLines লাইন, $totalChars অক্ষর) লেখা সম্পন্ন!"
                )
            )
        }
    }

    fun submitSandboxResult(requestId: Long, success: Boolean, consoleOutput: String) {
        _state.update {
            it.copy(
                lastSandboxConsoleOutput = consoleOutput,
                pendingSandboxRequest = if (it.pendingSandboxRequest?.requestId == requestId) null else it.pendingSandboxRequest
            )
        }
        pendingSandboxWaiters.remove(requestId)?.complete(success to consoleOutput)
    }

    /**
     * Executes any built-in Agent Terminal command and returns structured exitCode + stdout/stderr.
     * Used by BOTH the Boss interactively AND the Autonomous ReAct Brain!
     */
    suspend fun executeCommand(
        context: Context,
        rawCommand: String,
        initiatedBy: String = "BOSS"
    ): TerminalExecutionResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val trimmed = rawCommand.trim()
        if (trimmed.isBlank()) {
            return@withContext TerminalExecutionResult("", 0, "", 0L)
        }

        val promptPrefix = if (initiatedBy == "AGENT") "agent@archer:~$" else "boss@archer:~$"
        appendLine(TerminalLineKind.COMMAND, "$promptPrefix $trimmed", actor = initiatedBy)
        _state.update { it.copy(isRunningCommand = true, activeCommandLabel = trimmed.take(48)) }

        val parts = tokenizeCommand(trimmed)
        val cmd = parts.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val args = parts.drop(1)

        var exitCode = 0
        val output: String = try {
            when (cmd) {
                "help", "?" -> buildHelpText()

                "clear", "cls" -> {
                    clearConsole()
                    "Console cleared."
                }

                "drive" -> handleDriveCommand(context, args).also { (ec, _) -> exitCode = ec }.second

                "gh", "github" -> handleGitHubCommand(args).also { (ec, _) -> exitCode = ec }.second

                "msg", "messages", "notif" -> handleMessageCommand(context, args).also { (ec, _) -> exitCode = ec }.second

                "code" -> handleCodeCommand(context, args).also { (ec, _) -> exitCode = ec }.second

                "run" -> handleRunCommand(args).also { (ec, _) -> exitCode = ec }.second

                "check" -> {
                    val fileArg = args.joinToString(" ").trim()
                    handleCodeCheck(context, fileArg).also { (ec, _) -> exitCode = ec }.second
                }

                "net", "curl", "ping" -> {
                    val subArgs = if (cmd == "curl") listOf("get") + args else if (cmd == "ping") listOf("ping") + args else args
                    handleNetworkCommand(subArgs).also { (ec, _) -> exitCode = ec }.second
                }

                "sys", "status" -> {
                    val subArgs = if (cmd == "status") listOf("status") else args
                    handleSystemCommand(context, subArgs).also { (ec, _) -> exitCode = ec }.second
                }

                "serve", "localhost", "server" -> {
                    LocalhostServerEngine.handleCliCommand(context, args).also { (ec, _) -> exitCode = ec }.second
                }

                "bot", "bots" -> {
                    LocalBotRunnerEngine.handleCliCommand(context, args).also { (ec, _) -> exitCode = ec }.second
                }

                "mcp" -> {
                    McpToolConnectorEngine.handleCliCommand(context, args).also { (ec, _) -> exitCode = ec }.second
                }

                "adb" -> {
                    HybridAdbBridgeEngine.handleCliCommand(context, args).also { (ec, _) -> exitCode = ec }.second
                }

                "shell" -> {
                    HybridAdbBridgeEngine.handleCliCommand(context, listOf("shell") + args).also { (ec, _) -> exitCode = ec }.second
                }

                "tasks", "task" -> {
                    val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
                    when (sub) {
                        "stop" -> {
                            val tid = args.getOrNull(1).orEmpty()
                            if (tid.isBlank()) {
                                exitCode = 1
                                "Usage: tasks stop <taskId>"
                            } else {
                                AutonomousAgentBrain.stopBackgroundTask(tid)
                            }
                        }
                        "stopall", "stop-all" -> AutonomousAgentBrain.stopAllTasksAndTimers()
                        else -> AutonomousAgentBrain.listTasksSummary()
                    }
                }

                "timers", "timer" -> {
                    val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
                    when (sub) {
                        "set", "add" -> {
                            val secs = args.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 60
                            val label = args.drop(2).joinToString(" ").ifBlank { "রিমাইন্ডার" }
                            AutonomousAgentBrain.startCountdownTimer(context, secs, label)
                        }
                        "cancel", "stop" -> AutonomousAgentBrain.cancelTimer(args.drop(1).joinToString(" "))
                        else -> AutonomousAgentBrain.listTimersSummary()
                    }
                }

                "stopall" -> AutonomousAgentBrain.stopAllTasksAndTimers()

                "flush" -> {
                    val res = flushTerminalLogToGoogleDrive(context)
                    exitCode = if (res.first) 0 else 1
                    res.second
                }

                else -> {
                    exitCode = 127
                    "Unknown CLI command: '$cmd'. Type 'help' for commands (serve, bot, mcp, adb, drive, gh, code) or write any Boss order for the Autonomous Agent."
                }
            }
        } catch (e: Exception) {
            exitCode = 1
            "Exception: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            _state.update { it.copy(isRunningCommand = false, activeCommandLabel = "") }
        }

        val dur = System.currentTimeMillis() - startMs
        if (cmd != "clear" && cmd != "cls") {
            appendLine(
                kind = if (exitCode == 0) TerminalLineKind.STDOUT else TerminalLineKind.STDERR,
                text = output,
                actor = initiatedBy,
                exitCode = exitCode
            )
        }
        TerminalExecutionResult(trimmed, exitCode, output, dur)
    }

    private suspend fun handleDriveCommand(context: Context, args: List<String>): Pair<Int, String> {
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)
        return when (sub) {
            "", "status" -> {
                val st = GoogleDriveMemorySyncService.state.value
                val foot = GoogleDriveMemorySyncService.measureLocalMobileFootprintBytes(context)
                0 to buildString {
                    appendLine("☁️ GOOGLE DRIVE CLOUD VAULT STATUS")
                    appendLine("  Connected : ${st.isConnected && !st.needsReconnect} (${st.linkedEmail.ifBlank { "Not Linked" }})")
                    appendLine("  Root Path : /${st.driveFolderName} (${st.subFolderNames.size} subfolders)")
                    appendLine("  Drive-Only: ${if (st.strictDriveOnlyMode) "100% ENFORCED" else "OFF"}")
                    appendLine("  Local Disk: ${GoogleDriveMemorySyncService.formatHumanBytes(foot)}")
                    append("  Synced    : Memories=${st.backedUpMemoriesCount}, Chats=${st.backedUpConversationsCount}, Files=${st.backedUpScreenshotsAndFilesCount}")
                }
            }

            "ls", "list" -> {
                val folder = rest.firstOrNull().orEmpty()
                val items = GoogleDriveMemorySyncService.listCloudFilesInSubFolder(context, folder, "", 25)
                if (items.isEmpty()) {
                    val st = GoogleDriveMemorySyncService.state.value
                    if (!st.isConnected) {
                        1 to "Google Drive কানেক্ট করা নেই। আগে হোম স্ক্রিন বা Drive প্যানেল থেকে কানেক্ট করুন।"
                    } else {
                        0 to "📁 /AI_OS_Memory/${folder.ifBlank { "*" }} — কোনো ফাইল পাওয়া যায়নি।"
                    }
                } else {
                    0 to buildString {
                        appendLine("📁 Google Drive /AI_OS_Memory/${folder.ifBlank { "ALL" }} (${items.size} files):")
                        items.forEachIndexed { idx, it ->
                            appendLine("  ${idx + 1}. ${it.name}  [${it.subFolderName}]  (${it.createdTime.take(16)})")
                        }
                    }.trimEnd()
                }
            }

            "search", "find" -> {
                val q = rest.joinToString(" ").trim()
                if (q.isBlank()) return 1 to "Usage: drive search <keyword>"
                val res = GoogleDriveMemorySyncService.searchGoogleDriveMemory(context, q, 12)
                0 to res
            }

            "cat", "read", "pull", "open" -> {
                val target = rest.joinToString(" ").trim()
                if (target.isBlank()) return 1 to "Usage: drive cat <filename>"
                val pair = GoogleDriveMemorySyncService.readCloudTextFile(context, target)
                    ?: return 1 to "Drive-এ '$target' ফাইল পাওয়া যায়নি বা Drive কানেক্ট নেই।"
                val (fileName, content) = pair
                loadCodeIntoRamWorkspace(fileName, content)
                val preview = if (content.length > 2600) content.take(2600) + "\n... [${content.length} chars loaded into RAM]" else content
                0 to "☁️ Loaded '$fileName' (${content.lines().size} lines, ${content.length} chars) into RAM Workspace:\n$preview"
            }

            "write", "save", "push" -> {
                if (rest.isEmpty()) return 1 to "Usage: drive write <filename> <content>"
                val fileName = rest.first()
                val content = if (rest.size > 1) rest.drop(1).joinToString(" ") else _state.value.activeCodeBuffer
                if (content.isBlank()) return 1 to "লিখার মতো কোনো কনটেন্ট বা কোড বাফার নেই।"
                val (ok, msg) = GoogleDriveMemorySyncService.writeCloudTextFile(
                    context = context,
                    subFolderName = GoogleDriveMemorySyncService.SUBFOLDER_CODE,
                    fileName = fileName,
                    content = content,
                    description = "Written via Archer Agent Terminal"
                )
                (if (ok) 0 else 1) to msg
            }

            "rm", "delete", "trash" -> {
                val target = rest.joinToString(" ").trim()
                if (target.isBlank()) return 1 to "Usage: drive rm <filename>"
                val (ok, msg) = GoogleDriveMemorySyncService.deleteCloudFileToTrash(context, target)
                (if (ok) 0 else 1) to msg
            }

            "purge-local", "clean", "purge" -> {
                val report = GoogleDriveMemorySyncService.purgeAllLocalMobileDataStrictly(context, syncBeforePurge = true)
                0 to report
            }

            else -> 1 to "Unknown drive subcommand '$sub'. Try: drive status | ls [folder] | cat <file> | write <file> <text> | rm <file> | purge-local"
        }
    }

    private fun handleGitHubCommand(args: List<String>): Pair<Int, String> {
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)
        if (rest.isEmpty()) {
            return 1 to "Usage: gh repo <owner/repo> | gh ls <owner/repo> [path] | gh cat <owner/repo> <path> | gh issues <owner/repo> | gh commits <owner/repo>"
        }
        val repo = rest.first().removePrefix("https://github.com/").trim('/')
        return when (sub) {
            "repo", "info" -> {
                val json = httpGetText("https://api.github.com/repos/$repo") ?: return 1 to "GitHub repo '$repo' পড়া যায়নি।"
                val o = JSONObject(json)
                0 to buildString {
                    appendLine("🐙 GitHub Repo: ${o.optString("full_name", repo)}")
                    appendLine("  Description : ${o.optString("description", "N/A")}")
                    appendLine("  Language    : ${o.optString("language", "N/A")} • ⭐ ${o.optInt("stargazers_count")} • Forks ${o.optInt("forks_count")}")
                    appendLine("  Default Br  : ${o.optString("default_branch", "main")} • Open Issues: ${o.optInt("open_issues_count")}")
                    append("  Updated     : ${o.optString("updated_at")}")
                }
            }

            "ls", "list" -> {
                val path = rest.drop(1).joinToString("/").trim('/')
                val url = "https://api.github.com/repos/$repo/contents" + (if (path.isNotBlank()) "/$path" else "")
                val raw = httpGetText(url) ?: return 1 to "GitHub path '$repo/$path' পাওয়া যায়নি।"
                val arr = JSONArray(raw)
                0 to buildString {
                    appendLine("🐙 $repo/${path.ifBlank { "" }} (${arr.length()} items):")
                    for (i in 0 until minOf(arr.length(), 40)) {
                        val item = arr.getJSONObject(i)
                        val icon = if (item.optString("type") == "dir") "📁" else "📄"
                        appendLine("  $icon ${item.optString("path")} (${item.optLong("size")} B)")
                    }
                }.trimEnd()
            }

            "cat", "read", "pull" -> {
                val path = rest.drop(1).joinToString("/").trim('/')
                if (path.isBlank()) return 1 to "Usage: gh cat <owner/repo> <file_path>"
                val metaRaw = httpGetText("https://api.github.com/repos/$repo/contents/$path")
                    ?: return 1 to "GitHub file '$repo/$path' পাওয়া যায়নি।"
                val obj = JSONObject(metaRaw)
                val downloadUrl = obj.optString("download_url")
                val codeText = if (downloadUrl.isNotBlank()) {
                    httpGetText(downloadUrl)
                } else {
                    val b64 = obj.optString("content").replace("\n", "")
                    if (b64.isNotBlank()) String(android.util.Base64.decode(b64, android.util.Base64.DEFAULT), Charsets.UTF_8) else null
                } ?: return 1 to "GitHub file content ডাউনলোড করা যায়নি।"

                val fileName = path.substringAfterLast('/')
                loadCodeIntoRamWorkspace(fileName, codeText)
                val snippet = if (codeText.length > 2400) codeText.take(2400) + "\n... [${codeText.length} chars in RAM]" else codeText
                0 to "🐙 Pulled '$fileName' from $repo into RAM (${codeText.lines().size} lines):\n$snippet"
            }

            "commits" -> {
                val raw = httpGetText("https://api.github.com/repos/$repo/commits?per_page=8")
                    ?: return 1 to "Commits পড়া যায়নি।"
                val arr = JSONArray(raw)
                0 to buildString {
                    appendLine("🐙 Recent Commits ($repo):")
                    for (i in 0 until arr.length()) {
                        val c = arr.getJSONObject(i)
                        val sha = c.optString("sha").take(7)
                        val commit = c.optJSONObject("commit")
                        val msg = commit?.optString("message")?.lines()?.firstOrNull().orEmpty()
                        val author = commit?.optJSONObject("author")?.optString("name").orEmpty()
                        appendLine("  • [$sha] $msg — $author")
                    }
                }.trimEnd()
            }

            "issues" -> {
                val raw = httpGetText("https://api.github.com/repos/$repo/issues?per_page=10")
                    ?: return 1 to "Issues পড়া যায়নি।"
                val arr = JSONArray(raw)
                if (arr.length() == 0) return 0 to "🐙 $repo: কোনো ওপেন ইস্যু নেই।"
                0 to buildString {
                    appendLine("🐙 Open Issues ($repo):")
                    for (i in 0 until arr.length()) {
                        val iss = arr.getJSONObject(i)
                        appendLine("  #${iss.optInt("number")} ${iss.optString("title")} [${iss.optString("state")}]")
                    }
                }.trimEnd()
            }

            else -> 1 to "Unknown gh subcommand '$sub'. Try: repo | ls | cat | commits | issues"
        }
    }

    private fun handleMessageCommand(context: Context, args: List<String>): Pair<Int, String> {
        NotificationReplyBus.syncPermissionState(context)
        val hub = NotificationReplyBus.state.value
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)

        if (!hub.isListenerConnected && hub.messages.isEmpty()) {
            return 1 to "⚠️ Notification Access চালু নেই — লাইভ WhatsApp/SMS/Telegram মেসেজ চেক করতে Settings থেকে Notification Access অন করুন।"
        }

        return when (sub) {
            "", "list", "unread", "summary" -> {
                if (hub.messages.isEmpty()) {
                    0 to "📩 এই মুহূর্তে কোনো নতুন মেসেজ বা নোটিফিকেশন জমা নেই (Listener: Active)।"
                } else {
                    val fmt = SimpleDateFormat("hh:mm a", Locale.US)
                    0 to buildString {
                        appendLine("📩 লাইভ মেসেজ ও নোটিফিকেশন (${hub.messages.size} টি):")
                        hub.messages.take(15).forEachIndexed { idx, m ->
                            val otpTag = if (m.extractedOtpCode.isNotBlank()) " [OTP: ${m.extractedOtpCode}]" else ""
                            val replyTag = if (m.canReplyInline) " ↩" else ""
                            appendLine("  ${idx + 1}. [${m.appLabel}] ${m.senderOrTitle} (${fmt.format(Date(m.timestamp))})$otpTag$replyTag")
                            appendLine("     ${m.messageBody.take(160)}")
                        }
                    }.trimEnd()
                }
            }

            "otp" -> {
                if (hub.pendingOtpCode.isBlank()) {
                    0 to "🔐 সাম্প্রতিক কোনো OTP কোড পাওয়া যায়নি।"
                } else {
                    0 to "🔐 সর্বশেষ OTP: ${hub.pendingOtpCode} (অ্যাপ: ${hub.pendingOtpSourceApp}, প্রেরক: ${hub.pendingOtpSender})"
                }
            }

            "search", "find" -> {
                val q = rest.joinToString(" ").trim().lowercase(Locale.ROOT)
                if (q.isBlank()) return 1 to "Usage: msg search <sender_or_keyword>"
                val matched = hub.messages.filter {
                    it.senderOrTitle.lowercase(Locale.ROOT).contains(q) ||
                        it.messageBody.lowercase(Locale.ROOT).contains(q) ||
                        it.appLabel.lowercase(Locale.ROOT).contains(q)
                }
                if (matched.isEmpty()) {
                    0 to "📩 '$q' দিয়ে কোনো মেসেজ পাওয়া যায়নি।"
                } else {
                    0 to buildString {
                        appendLine("📩 '$q' ম্যাচ (${matched.size} টি):")
                        matched.take(10).forEachIndexed { i, m ->
                            appendLine("  ${i + 1}. [${m.appLabel}] ${m.senderOrTitle}: ${m.messageBody.take(180)}")
                        }
                    }.trimEnd()
                }
            }

            "reply" -> {
                val joined = rest.joinToString(" ")
                val splitIdx = joined.indexOf('|')
                if (splitIdx <= 0) {
                    return 1 to "Usage: msg reply <sender_name> | <reply_message>"
                }
                val sender = joined.substring(0, splitIdx).trim()
                val text = joined.substring(splitIdx + 1).trim()
                val (ok, resultMsg) = NotificationReplyBus.sendInlineReply(context, sender, text)
                (if (ok) 0 else 1) to resultMsg
            }

            else -> 1 to "Unknown msg subcommand '$sub'. Try: msg list | msg unread | msg search <q> | msg otp | msg reply <sender> | <text>"
        }
    }

    private suspend fun handleCodeCommand(context: Context, args: List<String>): Pair<Int, String> {
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)
        return when (sub) {
            "show", "" -> {
                val st = _state.value
                if (st.activeCodeBuffer.isBlank()) {
                    0 to "RAM কোড বাফার খালি। 'drive cat <file>' বা 'gh cat <owner/repo> <path>' দিয়ে কোড আনুন।"
                } else {
                    val numbered = st.activeCodeBuffer.lines().take(80).mapIndexed { i, l ->
                        String.format(Locale.US, "%3d | %s", i + 1, l)
                    }.joinToString("\n")
                    0 to "📄 Active RAM File: ${st.activeFileName} (${st.activeLanguage}, ${st.activeCodeBuffer.lines().size} lines)\n$numbered"
                }
            }

            "check", "lint", "audit" -> handleCodeCheck(context, rest.joinToString(" ").trim())

            "run", "exec" -> {
                val st = _state.value
                if (st.activeCodeBuffer.isBlank()) {
                    1 to "রান করার মতো কোনো কোড RAM-এ নেই। আগে 'drive cat <file>' বা 'gh cat ...' দিয়ে কোড আনুন।"
                } else {
                    runCodeInSandbox(st.activeCodeBuffer, st.activeLanguage, st.activeFileName)
                }
            }

            "save" -> {
                val st = _state.value
                val targetName = rest.firstOrNull()?.takeIf { it.isNotBlank() }
                    ?: st.activeFileName.ifBlank { "archer_script_${System.currentTimeMillis() % 10000}.js" }
                if (st.activeCodeBuffer.isBlank()) return 1 to "সেভ করার মতো কোনো কোড নেই।"
                val (ok, msg) = GoogleDriveMemorySyncService.writeCloudTextFile(
                    context = context,
                    subFolderName = GoogleDriveMemorySyncService.SUBFOLDER_CODE,
                    fileName = targetName,
                    content = st.activeCodeBuffer,
                    description = "Saved from Archer Agent Terminal (${st.activeLanguage})"
                )
                (if (ok) 0 else 1) to msg
            }

            else -> 1 to "Unknown code subcommand '$sub'. Try: code show | code check | code run | code save [name]"
        }
    }

    private suspend fun handleCodeCheck(context: Context, optionalFile: String): Pair<Int, String> {
        if (optionalFile.isNotBlank() && optionalFile != "code") {
            val pulled = GoogleDriveMemorySyncService.readCloudTextFile(context, optionalFile)
            if (pulled != null) {
                loadCodeIntoRamWorkspace(pulled.first, pulled.second)
            }
        }
        val st = _state.value
        val code = st.activeCodeBuffer
        if (code.isBlank()) {
            return 1 to "চেক করার মতো কোনো কোড RAM বাফারে নেই। আগে 'drive cat <file>' বা 'gh cat <owner/repo> <path>' চালান।"
        }
        val report = checkCodeStatic(st.activeFileName.ifBlank { "snippet" }, code, st.activeLanguage)
        _state.update {
            it.copy(
                lastCodeAuditSummary = report.second,
                lastCodeAuditIssueCount = report.first
            )
        }
        return (if (report.first == 0) 0 else 1) to report.second
    }

    private suspend fun handleRunCommand(args: List<String>): Pair<Int, String> {
        if (args.isEmpty()) {
            val st = _state.value
            return if (st.activeCodeBuffer.isNotBlank()) {
                runCodeInSandbox(st.activeCodeBuffer, st.activeLanguage, st.activeFileName)
            } else {
                1 to "Usage: run js <code> | run json <json> | run html"
            }
        }
        val mode = args.first().lowercase(Locale.ROOT)
        val payload = args.drop(1).joinToString(" ").trim()
        return when (mode) {
            "js", "javascript" -> {
                val script = payload.ifBlank { _state.value.activeCodeBuffer }
                if (script.isBlank()) return 1 to "Usage: run js console.log(2 + 2)"
                runCodeInSandbox(script, "JavaScript", "inline.js")
            }

            "json" -> {
                val raw = payload.ifBlank { _state.value.activeCodeBuffer }
                if (raw.isBlank()) return 1 to "Usage: run json {\"ok\":true}"
                runCatching {
                    val pretty = if (raw.trim().startsWith("[")) JSONArray(raw).toString(2) else JSONObject(raw).toString(2)
                    0 to "✅ Valid JSON:\n${pretty.take(1800)}"
                }.getOrElse { e ->
                    1 to "❌ Invalid JSON Syntax: ${e.message}"
                }
            }

            "html", "web" -> {
                val html = payload.ifBlank { _state.value.activeCodeBuffer }
                if (html.isBlank()) return 1 to "RAM-এ কোনো HTML কোড নেই।"
                runCodeInSandbox(html, "HTML", _state.value.activeFileName.ifBlank { "index.html" })
            }

            else -> {
                // Treat entire args as inline JS expression/statement
                runCodeInSandbox(args.joinToString(" "), "JavaScript", "inline.js")
            }
        }
    }

    /**
     * Executes JS or HTML safely inside the isolated embedded Android WebView Sandbox (Play-Policy compliant,
     * zero dynamic DEX/SO loading), capturing real `console.log`, `console.error`, return values & runtime errors!
     */
    suspend fun runCodeInSandbox(code: String, language: String, fileName: String): Pair<Int, String> {
        val lang = language.ifBlank { detectLanguageFromFileName(fileName, code) }
        if (lang == "JSON") {
            return runCatching {
                val pretty = if (code.trim().startsWith("[")) JSONArray(code).toString(2) else JSONObject(code).toString(2)
                0 to "✅ JSON Validated (${code.length} chars):\n${pretty.take(1500)}"
            }.getOrElse { e -> 1 to "❌ JSON Parse Error: ${e.message}" }
        }
        if (lang != "JavaScript" && lang != "HTML") {
            val audit = checkCodeStatic(fileName, code, lang)
            val status = if (audit.first == 0) 0 else 1
            return status to "🔎 [$lang] Static Analysis & Verification Complete (Android sandbox runs JS/HTML natively):\n${audit.second}"
        }

        val wrappedHtml = wrapRunnableHtml(code, lang)
        val reqId = sandboxReqGen.incrementAndGet()
        val deferred = CompletableDeferred<Pair<Boolean, String>>()
        pendingSandboxWaiters[reqId] = deferred

        _state.update {
            it.copy(
                lastSandboxHtml = wrappedHtml,
                pendingSandboxRequest = SandboxExecutionRequest(reqId, wrappedHtml, fileName)
            )
        }

        val res = withTimeoutOrNull(5500L) { deferred.await() }
        pendingSandboxWaiters.remove(reqId)

        return if (res != null) {
            val (ok, logs) = res
            (if (ok) 0 else 1) to buildString {
                appendLine(if (ok) "⚡ Sandbox Execution Passed ($fileName):" else "❌ Sandbox Runtime Error ($fileName):")
                append(logs.ifBlank { "(Executed cleanly with no console output)" })
            }
        } else {
            // If WebView Sandbox tab/modal is currently closed, run static + lightweight verification & stage HTML ready
            val audit = checkCodeStatic(fileName, code, lang)
            val ok = audit.first == 0
            (if (ok) 0 else 1) to buildString {
                appendLine("⚡ Sandbox Staged ($fileName) — টার্মিনালের 'কোড ও স্যান্ডবক্স' ট্যাবে লাইভ রান প্রস্তুত।")
                append(audit.second)
            }
        }
    }

    /**
     * Real multi-language static syntax, bracket balance, JSON, HTML & security inspector.
     */
    fun checkCodeStatic(fileName: String, code: String, language: String): Pair<Int, String> {
        val issues = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val lines = code.lines()
        val lang = language.ifBlank { detectLanguageFromFileName(fileName, code) }

        if (lang == "JSON") {
            runCatching {
                if (code.trim().startsWith("[")) JSONArray(code) else JSONObject(code)
            }.onFailure { e ->
                issues.add("JSON syntax error: ${e.message}")
            }
        }

        // 1. Bracket / Brace / Paren balance check (skipping simple string literals)
        val stack = ArrayDeque<Pair<Char, Int>>()
        val pairs = mapOf(')' to '(', '}' to '{', ']' to '[')
        lines.forEachIndexed { lineIdx, rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("//") || trimmed.startsWith("#")) return@forEachIndexed
            var inSingle = false
            var inDouble = false
            var escaped = false
            for (ch in rawLine) {
                if (escaped) { escaped = false; continue }
                if (ch == '\\') { escaped = true; continue }
                if (ch == '\'' && !inDouble) { inSingle = !inSingle; continue }
                if (ch == '"' && !inSingle) { inDouble = !inDouble; continue }
                if (inSingle || inDouble) continue
                when (ch) {
                    '(', '{', '[' -> stack.addLast(ch to (lineIdx + 1))
                    ')', '}', ']' -> {
                        val expected = pairs[ch]
                        if (stack.isEmpty() || stack.last().first != expected) {
                            issues.add("Line ${lineIdx + 1}: Unexpected closing '$ch'")
                        } else {
                            stack.removeLast()
                        }
                    }
                }
            }
        }
        if (stack.isNotEmpty()) {
            val unclosed = stack.last()
            issues.add("Line ${unclosed.second}: Unclosed '${unclosed.first}'")
        }

        // 2. HTML structural checks
        if (lang == "HTML") {
            val lower = code.lowercase(Locale.ROOT)
            if (lower.contains("<script") && !lower.contains("</script>")) {
                issues.add("HTML Error: Unclosed <script> tag")
            }
            if (lower.contains("<style") && !lower.contains("</style>")) {
                issues.add("HTML Error: Unclosed <style> tag")
            }
            if (!lower.contains("viewport")) {
                warnings.add("Suggestion: Add <meta name=\"viewport\"> for mobile responsiveness")
            }
        }

        // 3. Security & common bug checks
        lines.forEachIndexed { idx, l ->
            if (l.contains("AIzaSy") || l.contains("sk-proj-") || l.contains("ghp_")) {
                issues.add("Line ${idx + 1}: Security risk — hardcoded API key/token detected!")
            }
            if (l.contains("eval(") && lang == "JavaScript") {
                warnings.add("Line ${idx + 1}: Avoid eval() for safer sandbox execution")
            }
            if (l.contains("TODO") || l.contains("FIXME")) {
                warnings.add("Line ${idx + 1}: Unresolved TODO/FIXME marker")
            }
        }

        val summary = buildString {
            appendLine("🔍 Code Audit: $fileName [$lang • ${lines.size} lines • ${code.length} chars]")
            if (issues.isEmpty()) {
                appendLine("  ✅ 0 Critical Syntax/Security Errors found!")
            } else {
                appendLine("  ❌ ${issues.size} Error(s) found:")
                issues.take(10).forEach { appendLine("    • $it") }
            }
            if (warnings.isNotEmpty()) {
                appendLine("  ⚠️ ${warnings.size} Warning(s):")
                warnings.take(6).forEach { appendLine("    • $it") }
            }
        }.trimEnd()
        return issues.size to summary
    }

    private fun handleNetworkCommand(args: List<String>): Pair<Int, String> {
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val target = args.drop(1).joinToString(" ").trim()
        if (target.isBlank()) return 1 to "Usage: net ping <host> | net get <https://url>"

        return when (sub) {
            "ping" -> {
                val host = target.removePrefix("https://").removePrefix("http://").substringBefore("/")
                val t0 = System.currentTimeMillis()
                val addr = InetAddress.getByName(host)
                val reachable = addr.isReachable(3000)
                val ms = System.currentTimeMillis() - t0
                0 to "🌐 PING $host (${addr.hostAddress}): reachable=$reachable • time=${ms}ms"
            }

            "get", "curl", "http" -> {
                val url = if (target.startsWith("http://") || target.startsWith("https://")) target else "https://$target"
                val t0 = System.currentTimeMillis()
                val req = Request.Builder().url(url).header("User-Agent", "ArcherAgentTerminal/5.0").get().build()
                httpClient.newCall(req).execute().use { resp ->
                    val ms = System.currentTimeMillis() - t0
                    val body = resp.body?.string().orEmpty().take(700)
                    val code = resp.code
                    (if (code in 200..399) 0 else 1) to buildString {
                        appendLine("🌐 HTTP $code ${resp.message} (${ms}ms) • ${resp.header("Content-Type").orEmpty()}")
                        if (body.isNotBlank()) append(body)
                    }.trimEnd()
                }
            }

            else -> 1 to "Usage: net ping <host> | net get <url>"
        }
    }

    private fun handleSystemCommand(context: Context, args: List<String>): Pair<Int, String> {
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)
        return when (sub) {
            "", "status" -> {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val mi = ActivityManager.MemoryInfo()
                am?.getMemoryInfo(mi)
                val availMb = mi.availMem / (1024L * 1024L)
                val totalMb = mi.totalMem / (1024L * 1024L)
                val batIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val batPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
                val foot = GoogleDriveMemorySyncService.measureLocalMobileFootprintBytes(context)
                val driveSt = GoogleDriveMemorySyncService.state.value
                val bioSt = VoiceBiometricsEngine.state.value
                0 to buildString {
                    appendLine("⚙️ ARCHER OS SYSTEM DIAGNOSTICS")
                    appendLine("  RAM Free   : ${availMb}MB / ${totalMb}MB")
                    appendLine("  Battery    : ${if (batPct >= 0) "$batPct%" else "N/A"}")
                    appendLine("  Drive-Only : ${if (driveSt.isConnected) "CONNECTED (${driveSt.linkedEmail})" else "DISCONNECTED"}")
                    appendLine("  Local Disk : ${GoogleDriveMemorySyncService.formatHumanBytes(foot)} (Strict 0 B Mode: ${driveSt.strictDriveOnlyMode})")
                    append("  Speaker    : ${bioSt.activeSpeakerName} (${bioSt.detectedGender.labelBn} • Live ${bioSt.antiSpoofLivenessScore}%)")
                }
            }

            "storage", "disk" -> {
                val foot = GoogleDriveMemorySyncService.measureLocalMobileFootprintBytes(context)
                0 to "💾 Mobile Storage Footprint: ${GoogleDriveMemorySyncService.formatHumanBytes(foot)}\n" +
                    "☁️ Cloud Vault: /AI_OS_Memory (${if (GoogleDriveMemorySyncService.state.value.isConnected) "ACTIVE" else "NOT CONNECTED"})\n" +
                    "Tip: Run 'drive purge-local' to wipe any residual local files."
            }

            "apps" -> {
                val q = rest.joinToString(" ").trim()
                val apps = runCatching { InstalledAppsIndex.list(context) }.getOrDefault(emptyList())
                val filtered = if (q.isBlank()) apps.take(25) else apps.filter {
                    it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true)
                }.take(25)
                0 to buildString {
                    appendLine("📱 Installed Apps (${filtered.size} shown / ${apps.size} total):")
                    filtered.forEach { appendLine("  • ${it.label} (${it.pkg})") }
                }.trimEnd()
            }

            else -> 1 to "Unknown sys subcommand '$sub'. Try: sys status | sys storage | sys apps [query]"
        }
    }

    /**
     * Flushes the RAM terminal transcript directly to Google Drive `/AI_OS_Memory/Terminal_Logs/` (0 B local).
     */
    suspend fun flushTerminalLogToGoogleDrive(context: Context): Pair<Boolean, String> {
        val entries = _state.value.entries
        if (entries.isEmpty()) return true to "কোনো টার্মিনাল লগ নেই।"
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        val content = entries.joinToString("\n") {
            val ec = it.exitCode?.let { code -> " [EXIT $code]" } ?: ""
            "[${it.timestamp}] [${it.actor}/${it.kind}]$ec ${it.text}"
        }
        val res = GoogleDriveMemorySyncService.writeCloudTextFile(
            context = context,
            subFolderName = GoogleDriveMemorySyncService.SUBFOLDER_TERMINAL_LOGS,
            fileName = "terminal_log_$stamp.log",
            content = content,
            description = "Archer Agent Terminal RAM-to-Drive Log"
        )
        _state.update { it.copy(lastDriveFlushStatusBn = res.second) }
        return res
    }

    fun flushTerminalLogAsync(context: Context) {
        scope.launch { flushTerminalLogToGoogleDrive(context) }
    }

    private fun httpGetText(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "ArcherAgentTerminal/5.0")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private fun detectLanguageFromFileName(fileName: String, code: String): String {
        val low = fileName.lowercase(Locale.ROOT)
        return when {
            low.endsWith(".html") || low.endsWith(".htm") || code.contains("<!doctype html", true) || code.contains("<html", true) -> "HTML"
            low.endsWith(".js") || low.endsWith(".mjs") || low.endsWith(".ts") -> "JavaScript"
            low.endsWith(".json") -> "JSON"
            low.endsWith(".kt") || low.endsWith(".kts") -> "Kotlin"
            low.endsWith(".py") -> "Python"
            low.endsWith(".css") -> "CSS"
            low.endsWith(".xml") -> "XML"
            else -> "Text"
        }
    }

    private fun wrapRunnableHtml(code: String, lang: String): String {
        val bridgeScript = """
            <script>
            (function() {
              var __logs = [];
              var __hasErr = false;
              function fmt(a) {
                try { return typeof a === 'object' ? JSON.stringify(a) : String(a); } catch(e) { return String(a); }
              }
              var origLog = console.log, origErr = console.error, origWarn = console.warn;
              console.log = function() {
                var s = Array.prototype.slice.call(arguments).map(fmt).join(' ');
                __logs.push(s);
                if (origLog) origLog.apply(console, arguments);
              };
              console.warn = function() {
                var s = '[WARN] ' + Array.prototype.slice.call(arguments).map(fmt).join(' ');
                __logs.push(s);
                if (origWarn) origWarn.apply(console, arguments);
              };
              console.error = function() {
                __hasErr = true;
                var s = '[ERR] ' + Array.prototype.slice.call(arguments).map(fmt).join(' ');
                __logs.push(s);
                if (origErr) origErr.apply(console, arguments);
              };
              window.onerror = function(msg, src, line) {
                __hasErr = true;
                __logs.push('[RUNTIME ERROR line ' + line + '] ' + msg);
              };
              window.__archerFlushSandbox = function() {
                return JSON.stringify({ ok: !__hasErr, logs: __logs.join('\n') });
              };
            })();
            </script>
        """.trimIndent()

        return if (lang == "HTML") {
            if (code.contains("<head>", ignoreCase = true)) {
                code.replaceFirst(Regex("<head>", RegexOption.IGNORE_CASE), "<head>\n$bridgeScript")
            } else {
                "<!DOCTYPE html><html><head><meta charset=\"UTF-8\">$bridgeScript</head><body>$code</body></html>"
            }
        } else {
            val safeJs = code.replace("</script>", "<\\/script>")
            """
            <!DOCTYPE html>
            <html>
            <head>
              <meta charset="UTF-8" />
              <style>
                body { background: #020403; color: #00FF7F; font-family: monospace; padding: 14px; font-size: 13px; }
                pre { white-space: pre-wrap; word-break: break-word; }
              </style>
              $bridgeScript
            </head>
            <body>
              <div style="opacity:0.75;margin-bottom:8px;">⚡ ARCHER JS SANDBOX</div>
              <pre id="out"></pre>
              <script>
                try {
                  var __res = (function() {
                    $safeJs
                  })();
                  if (typeof __res !== 'undefined') console.log('=> ' + (typeof __res === 'object' ? JSON.stringify(__res) : __res));
                } catch (e) {
                  console.error(e && e.stack ? e.stack : String(e));
                }
                var snap = JSON.parse(window.__archerFlushSandbox());
                document.getElementById('out').textContent = snap.logs || '(Executed with no console output)';
              </script>
            </body>
            </html>
            """.trimIndent()
        }
    }

    private fun tokenizeCommand(raw: String): List<String> {
        val result = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var quoteChar = '"'
        for (ch in raw) {
            when {
                inQuotes && ch == quoteChar -> inQuotes = false
                !inQuotes && (ch == '"' || ch == '\'') -> { inQuotes = true; quoteChar = ch }
                !inQuotes && ch.isWhitespace() -> {
                    if (cur.isNotEmpty()) {
                        result.add(cur.toString())
                        cur.setLength(0)
                    }
                }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotEmpty()) result.add(cur.toString())
        return result
    }

    private fun buildHelpText(): String = """
        ⚡ ARCHER ANTIGRAVITY AGENT TERMINAL v6.0 — COMMAND REFERENCE
        ─────────────────────────────────────────────────────────────
        🌐 LOCALHOST SERVER (127.0.0.1 • AUTO BUSY-PORT SWITCH):
          serve start [port]         Start server (auto-switches if port busy!)
          serve stop | status        Stop or inspect active localhost port/URL
          serve publish [file]       Publish RAM code/HTML straight to Localhost
          serve route </api/x> <js>  Create a live custom JSON/text endpoint
          serve routes | logs        List active routes or live HTTP requests

        🤖 BOT RUNNER & CRON SCHEDULER:
          bot list                   List Telegram, Webhook & Scheduled bots
          bot create cron <n> <cmd>  Create recurring background task bot
          bot create webhook <n> <c> Create localhost /bot/<id> webhook bot
          bot start|stop|run <id>    Start, stop or run any bot immediately
          bot logs                   Inspect recent live bot execution logs

        🔌 MCP (MODEL CONTEXT PROTOCOL) TOOLS:
          mcp list                   Show built-in & external MCP servers
          mcp add <n> <url> [tok]    Add Streamable HTTP/SSE MCP server
          mcp connect <name>         Handshake & auto-discover MCP tools
          mcp tools [name]           List all discovered MCP tools
          mcp call <srv> <tool> [{}] Invoke any MCP tool with JSON args

        📱 HYBRID ADB & SYSTEM BRIDGE:
          adb devices                Show local device, Accessibility & Wireless ADB
          adb connect <ip:port>      Connect Wireless Debugging / TCP ADB
          adb shell <cmd>            Run Wireless ADB or safe local shell cmd
          adb prop [key] | battery   Inspect Android properties & battery
          adb packages [q] | logcat  List installed packages or recent logcat
          adb tap|swipe|input|keyevent|launch   Hybrid device control bridge

        ☁️ GOOGLE DRIVE & GITHUB & CODE:
          drive status | ls | search | cat | write | rm | purge-local
          gh repo|ls|cat|commits|issues <owner/repo>
          code show | check | run | save    •    run js <code> | run json <j>
          msg list | unread | otp | reply   •    net ping|get  •  sys status

        🧠 ANTIGRAVITY AUTONOMOUS AGENT:
          Type any Bangla/English order directly or 'agent <order>'!
    """.trimIndent()
}
