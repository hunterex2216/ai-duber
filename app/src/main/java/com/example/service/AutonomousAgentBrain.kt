package com.example.service

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AutonomousBrainMode(val labelBn: String) {
    STANDBY("STANDBY • বসের আদেশের অপেক্ষায়"),
    PLANNING("ব্রেইন পরিকল্পনা করছে..."),
    EXECUTING_TOOL("টার্মিনাল ও টুল চালাচ্ছে..."),
    WAITING_BOSS_APPROVAL("⚠️ বসের অনুমতির অপেক্ষায়"),
    SELF_CORRECTING("ত্রুটি শনাক্ত — নিজেই ঠিক করছে..."),
    COMPLETED("অটোনমাস টাস্ক সম্পন্ন ✓"),
    ABORTED("বসের নির্দেশে বন্ধ হয়েছে"),
    ERROR("ব্রেইন ত্রুটি")
}

data class AutonomousStepTrace(
    val stepIndex: Int,
    val thoughtBn: String,
    val toolName: String,
    val commandPreview: String,
    val observationSnippet: String,
    val exitCode: Int,
    val durationMs: Long,
    val requiredApproval: Boolean = false
)

data class PendingRiskApproval(
    val id: String,
    val toolName: String,
    val actionTitleBn: String,
    val riskReasonBn: String,
    val commandPreview: String
)

data class AutonomousBrainState(
    val mode: AutonomousBrainMode = AutonomousBrainMode.STANDBY,
    val activeGoal: String = "",
    val currentStepIndex: Int = 0,
    val maxSteps: Int = 8,
    val steps: List<AutonomousStepTrace> = emptyList(),
    val pendingApproval: PendingRiskApproval? = null,
    val finalReportBn: String = "",
    val activeModelName: String = "gemini-3.8-flash",
    val totalToolsExecuted: Int = 0,
    val isTerminalOverlayRequested: Boolean = false
) {
    val isActive: Boolean
        get() = mode == AutonomousBrainMode.PLANNING ||
            mode == AutonomousBrainMode.EXECUTING_TOOL ||
            mode == AutonomousBrainMode.WAITING_BOSS_APPROVAL ||
            mode == AutonomousBrainMode.SELF_CORRECTING
}

/**
 * Archer AI v5.0 — Boss-Gated Autonomous ReAct Agent Brain.
 *
 * Core Contract:
 * 1. STRICT BOSS STANDBY GATE: Never runs unprompted in the background. Only executes when explicitly
 *    ordered by the Boss (voice, Home Command, or Agent Terminal).
 * 2. REAL MULTI-STEP REACT LOOP (up to 8 autonomous iterations):
 *    Thought -> Tool Selection -> Terminal/Cloud Execution -> Observation -> Self-Correction -> Final Report.
 * 3. RISK TIER-2 BOSS APPROVAL GATE: Pauses ONLY for risky/destructive actions (`drive_delete`, `msg_reply`,
 *    `purge_local`) and resumes immediately when the Boss approves or adapts when rejected.
 * 4. 100% GOOGLE DRIVE-ONLY: Saves completed run traces and terminal logs straight from RAM to Drive
 *    (`/AI_OS_Memory/Agent_Runs` and `/AI_OS_Memory/Terminal_Logs`) with ZERO local phone files!
 */
object AutonomousAgentBrain {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AutonomousBrainState())
    val state: StateFlow<AutonomousBrainState> = _state.asStateFlow()

    @Volatile
    private var activeRunJob: Job? = null

    @Volatile
    private var pendingApprovalDeferred: CompletableDeferred<Boolean>? = null

    private val FALLBACK_MODELS = listOf(
        "models/gemini-3.8-flash",
        "models/gemini-3.5-flash-lite",
        "models/gemini-4-argon",
        "models/gemini-2.5-flash"
    )

    fun requestOpenTerminalOverlay() {
        _state.update { it.copy(isTerminalOverlayRequested = true) }
    }

    fun consumeTerminalOverlayRequest() {
        _state.update { it.copy(isTerminalOverlayRequested = false) }
    }

    fun approvePendingRiskAction() {
        val d = pendingApprovalDeferred
        pendingApprovalDeferred = null
        _state.update { it.copy(pendingApproval = null) }
        AgentTerminalEngine.appendLine(
            kind = TerminalLineKind.SUCCESS,
            text = "✅ বস ঝুঁকিপূর্ণ কাজের অনুমতি দিয়েছেন — অটোনমাস রান চালিয়ে যাচ্ছি...",
            actor = "BOSS"
        )
        d?.complete(true)
    }

    fun rejectPendingRiskAction() {
        val d = pendingApprovalDeferred
        pendingApprovalDeferred = null
        _state.update { it.copy(pendingApproval = null) }
        AgentTerminalEngine.appendLine(
            kind = TerminalLineKind.STDERR,
            text = "🚫 বস এই ঝুঁকিপূর্ণ কাজটি বাতিল করেছেন — নিরাপদ বিকল্প দেখা হচ্ছে।",
            actor = "BOSS"
        )
        d?.complete(false)
    }

    fun abortCurrentRun() {
        pendingApprovalDeferred?.complete(false)
        pendingApprovalDeferred = null
        activeRunJob?.cancel()
        activeRunJob = null
        AgentTerminalEngine.appendLine(
            kind = TerminalLineKind.STDERR,
            text = "⛔ বসের নির্দেশে অটোনমাস এজেন্ট রান সাথে সাথে থামানো হয়েছে (STANDBY)।",
            actor = "BOSS"
        )
        _state.update {
            it.copy(
                mode = AutonomousBrainMode.ABORTED,
                pendingApproval = null,
                finalReportBn = "জি স্যার, আপনার নির্দেশে অটোনমাস এজেন্ট থামানো হয়েছে।"
            )
        }
    }

    /**
     * Launches an explicit Boss-ordered Autonomous ReAct Run asynchronously.
     */
    fun launchBossOrder(
        context: Context,
        bossOrder: String,
        apiKey: String,
        openTerminal: Boolean = true,
        onCompleted: (String) -> Unit = {}
    ) {
        val appCtx = context.applicationContext
        val cleanGoal = bossOrder.trim()
        if (cleanGoal.isBlank()) return

        activeRunJob?.cancel()
        activeRunJob = scope.launch {
            val report = executeBossOrderBlocking(
                context = appCtx,
                bossOrder = cleanGoal,
                apiKey = apiKey,
                openTerminal = openTerminal
            )
            withContext(Dispatchers.Main) {
                onCompleted(report)
            }
        }
    }

    /**
     * Suspending entry point for both Voice Tools (`autonomous_agent`) and UI/Terminal launches.
     */
    suspend fun executeBossOrderBlocking(
        context: Context,
        bossOrder: String,
        apiKey: String,
        openTerminal: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cleanGoal = bossOrder.trim()
        if (cleanGoal.isBlank()) return@withContext "কোনো আদেশ দেওয়া হয়নি।"

        // Biometric Boss Voice Security Check (if spoof detected, block!)
        val bioSt = VoiceBiometricsEngine.state.value
        if (bioSt.isSuspectedSpoof) {
            val blocked = "🚫 সিকিউরিটি ব্লক: রেকর্ডেড/স্পিকার ভয়েস শনাক্ত হয়েছে, অটোনমাস এজেন্ট চালানো যাবে না।"
            AgentTerminalEngine.appendLine(TerminalLineKind.STDERR, blocked, actor = "SYS")
            return@withContext blocked
        }

        val maxSteps = 8
        _state.value = AutonomousBrainState(
            mode = AutonomousBrainMode.PLANNING,
            activeGoal = cleanGoal,
            currentStepIndex = 0,
            maxSteps = maxSteps,
            steps = emptyList(),
            pendingApproval = null,
            finalReportBn = "",
            activeModelName = GeminiModelResolver.cached?.brain?.firstOrNull() ?: "models/gemini-3.8-flash",
            totalToolsExecuted = 0,
            isTerminalOverlayRequested = openTerminal
        )

        AgentTerminalEngine.appendLine(
            kind = TerminalLineKind.SYSTEM,
            text = "🤖 [BOSS ORDER ACCEPTED] Autonomous ReAct Loop Started\n🎯 Goal: $cleanGoal",
            actor = "AGENT"
        )

        val scratchpad = StringBuilder()
        val traces = mutableListOf<AutonomousStepTrace>()
        var finalAnswer = ""
        var toolsExecuted = 0

        try {
            if (apiKey.isBlank()) {
                val noKeyMsg = "⚠️ Gemini API Key সেট করা নেই — টার্মিনালের ম্যানুয়াল কমান্ডগুলো (drive ls, msg list, code check, run js) সরাসরি চালাতে পারবেন, আর ফুল অটোনমাস ব্রেইনের জন্য API Key দিন।"
                AgentTerminalEngine.appendLine(TerminalLineKind.STDERR, noKeyMsg, actor = "SYS")
                _state.update { it.copy(mode = AutonomousBrainMode.ERROR, finalReportBn = noKeyMsg) }
                return@withContext noKeyMsg
            }

            // Ensure latest models resolved
            if (GeminiModelResolver.cached == null) {
                runCatching { GeminiModelResolver.resolve(apiKey) }
            }

            for (step in 1..maxSteps) {
                _state.update {
                    it.copy(
                        mode = if (traces.lastOrNull()?.exitCode?.let { ec -> ec != 0 } == true) {
                            AutonomousBrainMode.SELF_CORRECTING
                        } else {
                            AutonomousBrainMode.PLANNING
                        },
                        currentStepIndex = step
                    )
                }

                val decision = requestNextReActStep(
                    apiKey = apiKey,
                    goal = cleanGoal,
                    stepIndex = step,
                    maxSteps = maxSteps,
                    scratchpad = scratchpad.toString()
                )

                if (decision == null) {
                    val err = "ব্রেইন মডেল থেকে রেসপন্স পাওয়া যায়নি (নেটওয়ার্ক বা API সীমা পরীক্ষা করুন)।"
                    AgentTerminalEngine.appendLine(TerminalLineKind.STDERR, err, actor = "AGENT")
                    _state.update { it.copy(mode = AutonomousBrainMode.ERROR, finalReportBn = err) }
                    return@withContext err
                }

                val thoughtBn = decision.optString("thought_bn").ifBlank { decision.optString("thought", "ধাপ বিশ্লেষণ করছি...") }
                val toolName = decision.optString("tool").trim().lowercase(Locale.ROOT)
                val argsObj = decision.optJSONObject("args") ?: JSONObject()
                val isDone = decision.optBoolean("is_done", false) || toolName == "finish" || toolName.isBlank()

                AgentTerminalEngine.appendLine(
                    kind = TerminalLineKind.THOUGHT,
                    text = "🧠 [Step $step/$maxSteps] $thoughtBn",
                    actor = "AGENT"
                )

                if (isDone) {
                    finalAnswer = decision.optString("final_answer_bn")
                        .ifBlank { decision.optString("final_answer") }
                        .ifBlank { thoughtBn }
                    break
                }

                // Risk Tier-2 Check: Pause for explicit Boss confirmation ONLY on risky/destructive actions!
                val riskCheck = evaluateRiskTier2(toolName, argsObj)
                var requiredApproval = false
                if (riskCheck != null) {
                    requiredApproval = true
                    val approved = awaitBossRiskApproval(
                        toolName = toolName,
                        actionTitleBn = riskCheck.first,
                        riskReasonBn = riskCheck.second,
                        commandPreview = riskCheck.third
                    )
                    if (!approved) {
                        val rejectedObs = "BOSS_REJECTED_ACTION: Boss explicitly denied executing '$toolName'. Do NOT retry this destructive action; either use a safe read-only alternative or finish cleanly and report."
                        scratchpad.appendLine("STEP $step | TOOL: $toolName | STATUS: REJECTED_BY_BOSS")
                        scratchpad.appendLine("OBSERVATION: $rejectedObs\n")
                        val trace = AutonomousStepTrace(
                            stepIndex = step,
                            thoughtBn = thoughtBn,
                            toolName = toolName,
                            commandPreview = riskCheck.third,
                            observationSnippet = "বস অনুমতি দেননি (স্কিপ করা হয়েছে)",
                            exitCode = 1,
                            durationMs = 0L,
                            requiredApproval = true
                        )
                        traces.add(trace)
                        _state.update { it.copy(steps = traces.toList()) }
                        continue
                    }
                }

                _state.update { it.copy(mode = AutonomousBrainMode.EXECUTING_TOOL) }

                val t0 = System.currentTimeMillis()
                val (cmdPreview, exitCode, obsOutput) = dispatchToolToTerminal(appCtx, toolName, argsObj)
                val dur = System.currentTimeMillis() - t0
                toolsExecuted++

                val trace = AutonomousStepTrace(
                    stepIndex = step,
                    thoughtBn = thoughtBn,
                    toolName = toolName,
                    commandPreview = cmdPreview,
                    observationSnippet = obsOutput.take(260),
                    exitCode = exitCode,
                    durationMs = dur,
                    requiredApproval = requiredApproval
                )
                traces.add(trace)
                _state.update {
                    it.copy(
                        steps = traces.toList(),
                        totalToolsExecuted = toolsExecuted
                    )
                }

                scratchpad.appendLine("STEP $step | TOOL: $toolName ($cmdPreview) | EXIT_CODE: $exitCode")
                scratchpad.appendLine("OBSERVATION:\n${obsOutput.take(2200)}\n")
            }

            if (finalAnswer.isBlank()) {
                finalAnswer = buildFallbackSummaryBn(cleanGoal, traces)
            }

            AgentTerminalEngine.appendLine(
                kind = TerminalLineKind.SUCCESS,
                text = "✅ [AUTONOMOUS COMPLETE] $finalAnswer",
                actor = "AGENT",
                exitCode = 0
            )

            _state.update {
                it.copy(
                    mode = AutonomousBrainMode.COMPLETED,
                    finalReportBn = finalAnswer,
                    pendingApproval = null
                )
            }

            // 100% Google Drive-Only: Persist completed run trace + terminal log straight from RAM to Drive!
            saveAutonomousRunReportToDriveOnly(appCtx, cleanGoal, finalAnswer, traces)

            finalAnswer
        } catch (ce: CancellationException) {
            _state.update { it.copy(mode = AutonomousBrainMode.ABORTED, pendingApproval = null) }
            throw ce
        } catch (e: Exception) {
            val err = "অটোনমাস ব্রেইন ত্রুটি: ${e.message ?: "অজানা সমস্যা"}"
            AgentTerminalEngine.appendLine(TerminalLineKind.STDERR, err, actor = "AGENT", exitCode = 1)
            _state.update { it.copy(mode = AutonomousBrainMode.ERROR, finalReportBn = err, pendingApproval = null) }
            err
        }
    }

    private fun evaluateRiskTier2(toolName: String, args: JSONObject): Triple<String, String, String>? {
        return when (toolName) {
            "drive_delete" -> {
                val target = args.optString("file_name").ifBlank { args.optString("target") }
                Triple(
                    "Google Drive ফাইল ডিলিট অনুমতি",
                    "এজেন্ট আপনার Google Drive থেকে '$target' ফাইলটি Trash-এ সরাতে চায়।",
                    "drive rm $target"
                )
            }
            "msg_reply" -> {
                val sender = args.optString("sender")
                val text = args.optString("message")
                Triple(
                    "বাইরের মেসেজ রিপ্লাই অনুমতি",
                    "এজেন্ট '$sender'-কে রিপ্লাই পাঠাতে চায়: \"${text.take(90)}\"",
                    "msg reply $sender | $text"
                )
            }
            "purge_local" -> Triple(
                "লোকাল ডাটা ক্লিন অনুমতি",
                "এজেন্ট ফোনের সব পুরোনো লোকাল ক্যাশ ও লোকাল ডাটাবেস মুছে 0 B করবে (ড্রাইভের ডাটা নিরাপদ থাকবে)।",
                "drive purge-local"
            )
            "terminal_exec" -> {
                val raw = args.optString("command").lowercase(Locale.ROOT)
                when {
                    raw.startsWith("drive rm") || raw.startsWith("drive delete") -> Triple(
                        "Drive ফাইল ডিলিট অনুমতি",
                        "টার্মিনাল কমান্ড Drive ফাইল মুছবে: $raw",
                        raw
                    )
                    raw.startsWith("msg reply") -> Triple(
                        "মেসেজ রিপ্লাই অনুমতি",
                        "টার্মিনাল কমান্ড বাইরের মেসেজ রিপ্লাই পাঠাবে: $raw",
                        raw
                    )
                    else -> null
                }
            }
            else -> null
        }
    }

    private suspend fun awaitBossRiskApproval(
        toolName: String,
        actionTitleBn: String,
        riskReasonBn: String,
        commandPreview: String
    ): Boolean {
        val deferred = CompletableDeferred<Boolean>()
        pendingApprovalDeferred = deferred
        val req = PendingRiskApproval(
            id = "risk_${System.currentTimeMillis()}",
            toolName = toolName,
            actionTitleBn = actionTitleBn,
            riskReasonBn = riskReasonBn,
            commandPreview = commandPreview
        )
        _state.update {
            it.copy(
                mode = AutonomousBrainMode.WAITING_BOSS_APPROVAL,
                pendingApproval = req,
                isTerminalOverlayRequested = true
            )
        }
        AgentTerminalEngine.appendLine(
            kind = TerminalLineKind.RISK_GATE,
            text = "⚠️ [BOSS APPROVAL REQUIRED] $actionTitleBn\n   $riskReasonBn\n   Command: $commandPreview",
            actor = "SYS"
        )
        return deferred.await()
    }

    private suspend fun dispatchToolToTerminal(
        context: Context,
        toolName: String,
        args: JSONObject
    ): Triple<String, Int, String> {
        return when (toolName) {
            "drive_ls" -> {
                val folder = args.optString("folder").trim()
                val cmd = if (folder.isBlank()) "drive ls" else "drive ls $folder"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "drive_search" -> {
                val q = args.optString("query").trim()
                val cmd = "drive search $q"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "drive_read" -> {
                val file = args.optString("file_name").ifBlank { args.optString("target") }.trim()
                val cmd = "drive cat \"$file\""
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "drive_write" -> {
                val file = args.optString("file_name").ifBlank { "archer_code.js" }.trim()
                val folder = args.optString("folder").ifBlank { GoogleDriveMemorySyncService.SUBFOLDER_CODE }.trim()
                val content = args.optString("content").ifBlank { AgentTerminalEngine.state.value.activeCodeBuffer }
                val cmd = "drive write $folder/$file (${content.length} chars)"
                AgentTerminalEngine.appendLine(TerminalLineKind.COMMAND, "agent@archer:~$ $cmd", actor = "AGENT")
                val (ok, msg) = GoogleDriveMemorySyncService.writeCloudTextFile(
                    context = context,
                    subFolderName = folder,
                    fileName = file,
                    content = content,
                    description = "Autonomous Agent Brain v5.0 Cloud Output"
                )
                AgentTerminalEngine.appendLine(
                    if (ok) TerminalLineKind.SUCCESS else TerminalLineKind.STDERR,
                    msg,
                    actor = "AGENT",
                    exitCode = if (ok) 0 else 1
                )
                Triple(cmd, if (ok) 0 else 1, msg)
            }

            "drive_delete" -> {
                val file = args.optString("file_name").ifBlank { args.optString("target") }.trim()
                val cmd = "drive rm \"$file\""
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "github_repo" -> {
                val repo = args.optString("repo").trim()
                val cmd = "gh repo $repo"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "github_ls" -> {
                val repo = args.optString("repo").trim()
                val path = args.optString("path").trim()
                val cmd = if (path.isBlank()) "gh ls $repo" else "gh ls $repo $path"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "github_read" -> {
                val repo = args.optString("repo").trim()
                val path = args.optString("path").trim()
                val cmd = "gh cat $repo $path"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "code_patch" -> {
                val fileName = args.optString("file_name").ifBlank {
                    AgentTerminalEngine.state.value.activeFileName.ifBlank { "patched_code.js" }
                }
                val language = args.optString("language").trim()
                val code = args.optString("code")
                val cmd = "code patch $fileName (${code.lines().size} lines)"
                AgentTerminalEngine.appendLine(TerminalLineKind.COMMAND, "agent@archer:~$ $cmd", actor = "AGENT")
                AgentTerminalEngine.loadCodeIntoRamWorkspace(fileName, code, language)
                val audit = AgentTerminalEngine.checkCodeStatic(fileName, code, language)
                val out = "⚡ Patched '$fileName' in RAM Workspace.\n${audit.second}"
                AgentTerminalEngine.appendLine(
                    if (audit.first == 0) TerminalLineKind.SUCCESS else TerminalLineKind.STDERR,
                    out,
                    actor = "AGENT",
                    exitCode = if (audit.first == 0) 0 else 1
                )
                Triple(cmd, if (audit.first == 0) 0 else 1, out)
            }

            "code_check" -> {
                val file = args.optString("file_name").trim()
                val cmd = if (file.isBlank()) "code check" else "code check \"$file\""
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "code_run" -> {
                val inlineJs = args.optString("js_code").trim()
                val cmd = if (inlineJs.isNotBlank()) "run js $inlineJs" else "code run"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "msg_check" -> {
                val q = args.optString("query").trim()
                val cmd = if (q.isBlank()) "msg list" else "msg search $q"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "msg_reply" -> {
                val sender = args.optString("sender").trim()
                val text = args.optString("message").trim()
                val cmd = "msg reply $sender | $text"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "net_check" -> {
                val url = args.optString("url").trim()
                val host = args.optString("host").trim()
                val cmd = if (url.isNotBlank()) "net get $url" else "net ping $host"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "sys_check" -> {
                val sub = args.optString("sub").ifBlank { "status" }
                val cmd = "sys $sub"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "purge_local" -> {
                val cmd = "drive purge-local"
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            "terminal_exec" -> {
                val cmd = args.optString("command").trim()
                val r = AgentTerminalEngine.executeCommand(context, cmd, initiatedBy = "AGENT")
                Triple(cmd, r.exitCode, r.output)
            }

            else -> Triple(toolName, 1, "Unknown autonomous tool '$toolName'")
        }
    }

    private fun requestNextReActStep(
        apiKey: String,
        goal: String,
        stepIndex: Int,
        maxSteps: Int,
        scratchpad: String
    ): JSONObject? {
        val termSt = AgentTerminalEngine.state.value
        val driveSt = GoogleDriveMemorySyncService.state.value
        val bioSt = VoiceBiometricsEngine.state.value
        val models = (GeminiModelResolver.cached?.brain.orEmpty().take(3) + FALLBACK_MODELS).distinct()

        val systemPrompt = """
            You are ARCHER AI v5.0 — a true Boss-Gated Autonomous ReAct Software & Operations Agent with your own built-in Terminal and 100% Google Drive-Only Cloud Brain.
            
            STRICT RULES:
            1. You ONLY act on the Boss's explicit order. Address the Boss respectfully in Bangla as '${bioSt.recommendedBanglaAddress}'.
            2. Plan and execute real tools step-by-step using your built-in Terminal. NEVER fabricate file contents, code outputs, or messages—ALWAYS call the real tool first and inspect the observation!
            3. If `code_check` or `code_run` returns errors (EXIT_CODE != 0), self-correct by calling `code_patch` with the fixed code, then re-verify with `code_check` / `code_run`, and save the fixed code to Google Drive (`drive_write`).
            4. 100% Google Drive-Only policy: NEVER store data locally on the phone. Always use `drive_write` (saves directly from RAM to Google Drive).
            5. Respond ONLY with a valid raw JSON object (no markdown fences) matching this exact schema:
               {
                 "thought_bn": "Short clear Bangla explanation of what you are reasoning/doing in this step",
                 "tool": "one of: drive_ls, drive_search, drive_read, drive_write, drive_delete, github_repo, github_ls, github_read, code_patch, code_check, code_run, msg_check, msg_reply, net_check, sys_check, purge_local, terminal_exec, finish",
                 "args": { ... tool specific args ... },
                 "is_done": false,
                 "final_answer_bn": "Only fill when is_done is true or tool is finish: crisp verified Bangla report for the Boss"
               }
            
            AVAILABLE TOOLS & ARGS:
            - drive_ls: {"folder": "optional e.g. Argon4_Code, Memories, Terminal_Logs, Agent_Runs"}
            - drive_search: {"query": "keyword"}
            - drive_read: {"file_name": "exact or partial filename on Drive"}
            - drive_write: {"file_name": "name.ext", "folder": "Argon4_Code", "content": "full text/code"}
            - drive_delete: {"file_name": "name.ext"}  (Risk Tier-2: Boss approval required)
            - github_repo: {"repo": "owner/repo"}
            - github_ls: {"repo": "owner/repo", "path": "optional dir"}
            - github_read: {"repo": "owner/repo", "path": "path/to/file"}
            - code_patch: {"file_name": "name.ext", "language": "HTML|JavaScript|JSON|Kotlin|Python", "code": "complete fixed code"}
            - code_check: {"file_name": "optional filename or empty for current RAM workspace"}
            - code_run: {"js_code": "optional inline JS or empty to run current RAM code in sandbox"}
            - msg_check: {"query": "optional sender/keyword or empty for all live notifications/messages"}
            - msg_reply: {"sender": "name", "message": "reply text"}  (Risk Tier-2: Boss approval required)
            - net_check: {"url": "https://..."} or {"host": "domain.com"}
            - sys_check: {"sub": "status|storage|apps"}
            - purge_local: {}  (Risk Tier-2: Boss approval required)
            - terminal_exec: {"command": "any CLI command"}
            - finish: {} (set is_done=true and write final_answer_bn)
        """.trimIndent()

        val userPrompt = buildString {
            appendLine("BOSS ORDER: $goal")
            appendLine("STEP: $stepIndex / $maxSteps")
            appendLine("DRIVE CONNECTED: ${driveSt.isConnected} (${driveSt.linkedEmail})")
            appendLine("ACTIVE RAM CODE WORKSPACE: ${termSt.activeFileName.ifBlank { "empty" }} (${termSt.activeLanguage}, ${termSt.activeCodeBuffer.length} chars)")
            if (scratchpad.isNotBlank()) {
                appendLine("\nPREVIOUS STEPS & TOOL OBSERVATIONS:\n$scratchpad")
            } else {
                appendLine("\nNo tools executed yet. Pick the best first real tool to fulfill the Boss's order.")
            }
        }

        for (model in models.take(4)) {
            runCatching {
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))))
                    .put(
                        "generationConfig",
                        JSONObject()
                            .put("temperature", 0.15)
                            .put("maxOutputTokens", 2048)
                            .put("responseMimeType", "application/json")
                    )

                val conn = URL("https://generativelanguage.googleapis.com/v1beta/$model:generateContent?key=$apiKey")
                    .openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 8000
                conn.readTimeout = 35000
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                if (conn.responseCode == 200) {
                    val rawResp = conn.inputStream.bufferedReader().readText()
                    val respObj = JSONObject(rawResp)
                    val parts = respObj.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                    val text = buildString {
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                append(parts.optJSONObject(i)?.optString("text").orEmpty())
                            }
                        }
                    }.trim()
                    val parsed = parseJsonObjectRelaxed(text)
                    if (parsed != null) {
                        _state.update { it.copy(activeModelName = model.removePrefix("models/")) }
                        return parsed
                    }
                }
            }
        }
        return null
    }

    private fun parseJsonObjectRelaxed(raw: String): JSONObject? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        runCatching { return JSONObject(cleaned) }
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start >= 0 && end > start) {
            runCatching { return JSONObject(cleaned.substring(start, end + 1)) }
        }
        return null
    }

    private fun buildFallbackSummaryBn(goal: String, traces: List<AutonomousStepTrace>): String {
        val okCount = traces.count { it.exitCode == 0 }
        return "জি স্যার, '$goal' আদেশটির জন্য ${traces.size}টি অটোনমাস ধাপ চালানো হয়েছে ($okCount টি সফল)। বিস্তারিত আউটপুট টার্মিনালে ও Google Drive-এ সংরক্ষিত আছে।"
    }

    private suspend fun saveAutonomousRunReportToDriveOnly(
        context: Context,
        goal: String,
        finalAnswer: String,
        traces: List<AutonomousStepTrace>
    ) {
        if (!GoogleDriveMemorySyncService.state.value.isConnected) return
        val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        val runJson = JSONObject().apply {
            put("timestamp", stamp)
            put("goal", goal)
            put("finalReportBn", finalAnswer)
            put("model", _state.value.activeModelName)
            put("storagePolicy", "100_PERCENT_GOOGLE_DRIVE_ONLY_ZERO_LOCAL")
            put("steps", JSONArray().apply {
                traces.forEach { t ->
                    put(JSONObject().apply {
                        put("step", t.stepIndex)
                        put("thoughtBn", t.thoughtBn)
                        put("tool", t.toolName)
                        put("command", t.commandPreview)
                        put("exitCode", t.exitCode)
                        put("durationMs", t.durationMs)
                        put("observation", t.observationSnippet)
                    })
                }
            })
        }
        GoogleDriveMemorySyncService.writeCloudTextFile(
            context = context,
            subFolderName = GoogleDriveMemorySyncService.SUBFOLDER_AGENT_RUNS,
            fileName = "agent_run_$stamp.json",
            content = runJson.toString(2),
            description = "Archer Autonomous Brain Run: ${goal.take(80)}"
        )
        AgentTerminalEngine.flushTerminalLogToGoogleDrive(context)
    }
}
