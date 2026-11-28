package com.example.service

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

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

enum class MissionPlanStepStatus {
    PENDING,
    RUNNING,
    DONE,
    FAILED
}

data class MissionPlanStep(
    val index: Int,
    val titleBn: String,
    val status: MissionPlanStepStatus = MissionPlanStepStatus.PENDING
)

data class JarvisBackgroundTask(
    val id: String,
    val goal: String,
    val status: String = "RUNNING", // RUNNING, DONE, STOPPED, ERROR
    val startedAt: String = "",
    val summaryBn: String = ""
)

data class JarvisTimerItem(
    val id: String,
    val label: String,
    val remainingSeconds: Int,
    val totalSeconds: Int
)

/**
 * Unified Bridge connecting the Autonomous Agent Brain to ALL device/app capabilities
 * (Screen Automation, Accessibility, Routines, Web Search, Image Studio, Memory, Hardware,
 * Notifications, Voice Biometrics, and Multimodal Live API Audio Output).
 */
interface AgentPlatformBridge {
    suspend fun executePhoneOrScreenAction(
        goal: String,
        targetApp: String,
        recipient: String,
        message: String,
        autoSend: Boolean
    ): String

    suspend fun readLiveScreenSnapshot(): String
    suspend fun installApp(appName: String, isUpdate: Boolean): String
    suspend fun runSmartRoutine(routineId: String): String
    suspend fun webSearch(query: String, useMaps: Boolean, url: String): String
    suspend fun generateImage(prompt: String, editExisting: Boolean): String
    suspend fun memoryOp(op: String, title: String, content: String, category: String, query: String): String
    suspend fun hardwareControl(op: String, value: String, label: String): String
    suspend fun notificationAssist(mode: String, appOrSender: String, replyText: String): String
    suspend fun voiceBiometrics(op: String, speakerName: String, role: String, genderHint: String, lockEnabled: String): String
    suspend fun voiceSettings(voice: String, micBoost: String, audioRoute: String, personality: String, customRule: String): String
    suspend fun sendGeneratedFile(recipient: String, fileName: String, sendAsZip: Boolean, caption: String): String
    fun confirmPendingSave(shouldSave: Boolean): String
    fun selfHealOrUpdate(mode: String, title: String, spec: String): String
    fun speakViaLiveApi(text: String)
    fun showStatusReply(text: String)
    fun stopAllExternalMacros()
}

data class AutonomousBrainState(
    val mode: AutonomousBrainMode = AutonomousBrainMode.STANDBY,
    val activeGoal: String = "",
    val currentStepIndex: Int = 0,
    val maxSteps: Int = 8,
    val missionPlan: List<MissionPlanStep> = emptyList(),
    val livePreviewUrl: String = "",
    val steps: List<AutonomousStepTrace> = emptyList(),
    val pendingApproval: PendingRiskApproval? = null,
    val finalReportBn: String = "",
    val activeModelName: String = "gemini-3.8-flash",
    val totalToolsExecuted: Int = 0,
    val isTerminalOverlayRequested: Boolean = false,
    val activeTasks: List<JarvisBackgroundTask> = emptyList(),
    val activeTimers: List<JarvisTimerItem> = emptyList()
) {
    val isActive: Boolean
        get() = mode == AutonomousBrainMode.PLANNING ||
            mode == AutonomousBrainMode.EXECUTING_TOOL ||
            mode == AutonomousBrainMode.WAITING_BOSS_APPROVAL ||
            mode == AutonomousBrainMode.SELF_CORRECTING ||
            activeTasks.any { it.status == "RUNNING" }
}

/**
 * Archer AI v6.5 — Unified Jarvis/AntiGem Autonomous Agent Brain.
 *
 * Core Contract:
 * 1. Multimodal Live API handles ONLY listening and speaking; this Agent handles ALL thinking,
 *    answering, phone/screen control, coding, terminal, Drive, GitHub, localhost, bots, MCP, ADB & timers.
 * 2. Quick turns return an immediate verified answer for the Live API to speak aloud.
 * 3. Multi-step / heavy jobs launch as tracked background tasks, immediately speak "ওকে, আমি কাজ শুরু করছি।"
 *    via Live API, and deliver the final result back through Live API when complete.
 */
object AutonomousAgentBrain {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AutonomousBrainState())
    val state: StateFlow<AutonomousBrainState> = _state.asStateFlow()

    @Volatile
    private var activeRunJob: Job? = null

    @Volatile
    private var pendingApprovalDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    var platformBridge: AgentPlatformBridge? = null
        private set

    private val taskSeq = AtomicInteger(1)
    private val timerSeq = AtomicInteger(1)
    private val backgroundTaskJobs = ConcurrentHashMap<String, Job>()
    private val timerJobs = ConcurrentHashMap<String, Job>()

    fun registerPlatformBridge(bridge: AgentPlatformBridge) {
        platformBridge = bridge
    }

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
                finalReportBn = "জি স্যার, আপনার নির্দেশে কাজ থামানো হয়েছে।"
            )
        }
    }

    fun stopAllTasksAndTimers(): String {
        abortCurrentRun()
        backgroundTaskJobs.values.forEach { runCatching { it.cancel() } }
        backgroundTaskJobs.clear()
        timerJobs.values.forEach { runCatching { it.cancel() } }
        timerJobs.clear()
        platformBridge?.stopAllExternalMacros()
        _state.update { st ->
            st.copy(
                activeTasks = st.activeTasks.map { t ->
                    if (t.status == "RUNNING") t.copy(status = "STOPPED", summaryBn = "থামানো হয়েছে") else t
                },
                activeTimers = emptyList()
            )
        }
        return "ওকে, চলমান সব কাজ এবং টাইমার বন্ধ করে দিয়েছি।"
    }

    fun stopBackgroundTask(taskId: String): String {
        val job = backgroundTaskJobs.remove(taskId.trim()) ?: return "টাস্ক '$taskId' চালু নেই।"
        job.cancel()
        _state.update { st ->
            st.copy(activeTasks = st.activeTasks.map { t ->
                if (t.id == taskId.trim()) t.copy(status = "STOPPED", summaryBn = "বসের নির্দেশে বন্ধ") else t
            })
        }
        return "টাস্ক '$taskId' বন্ধ করে দিয়েছি।"
    }

    fun listTasksSummary(): String {
        val tasks = _state.value.activeTasks
        if (tasks.isEmpty()) return "বর্তমানে কোনো ব্যাকগ্রাউন্ড টাস্ক নেই।"
        return buildString {
            appendLine("📋 চলমান ও সাম্প্রতিক টাস্ক (${tasks.size}টি):")
            tasks.takeLast(8).reversed().forEach { t ->
                appendLine("  • [${t.id}] (${t.status}) ${t.goal.take(60)} — ${t.summaryBn.take(60)}")
            }
        }.trimEnd()
    }

    fun startCountdownTimer(context: Context, seconds: Int, label: String): String {
        val safeSec = seconds.coerceIn(3, 86_400)
        val cleanLabel = label.trim().ifBlank { "রিমাইন্ডার" }
        val id = "tmr-${timerSeq.getAndIncrement()}"
        val item = JarvisTimerItem(id = id, label = cleanLabel, remainingSeconds = safeSec, totalSeconds = safeSec)
        _state.update { it.copy(activeTimers = (it.activeTimers + item).takeLast(10)) }
        val job = scope.launch {
            var rem = safeSec
            while (rem > 0) {
                delay(1000L)
                rem--
                _state.update { st ->
                    st.copy(activeTimers = st.activeTimers.map { if (it.id == id) it.copy(remainingSeconds = rem) else it })
                }
            }
            timerJobs.remove(id)
            _state.update { st -> st.copy(activeTimers = st.activeTimers.filterNot { it.id == id }) }
            val doneMsg = "⏰ সময় শেষ হয়েছে: '$cleanLabel' ($safeSec সেকেন্ড পূর্ণ হয়েছে)।"
            AgentTerminalEngine.appendLine(TerminalLineKind.SUCCESS, doneMsg, actor = "AGENT")
            platformBridge?.showStatusReply(doneMsg)
            platformBridge?.speakViaLiveApi(doneMsg)
        }
        timerJobs[id] = job
        val minText = if (safeSec >= 60 && safeSec % 60 == 0) "${safeSec / 60} মিনিট" else "$safeSec সেকেন্ড"
        return "ওকে, '$cleanLabel'-এর জন্য $minText-এর টাইমার সেট করেছি।"
    }

    fun listTimersSummary(): String {
        val timers = _state.value.activeTimers
        if (timers.isEmpty()) return "কোনো অ্যাক্টিভ টাইমার নেই।"
        return timers.joinToString("\n") { "⏱️ [${it.id}] ${it.label}: বাকি ${it.remainingSeconds}s" }
    }

    fun cancelTimer(idOrLabel: String): String {
        val q = idOrLabel.trim()
        val target = _state.value.activeTimers.firstOrNull {
            q.isBlank() || it.id.equals(q, true) || it.label.contains(q, true)
        } ?: return "বাতিল করার মতো কোনো টাইমার পাওয়া যায়নি।"
        timerJobs.remove(target.id)?.cancel()
        _state.update { st -> st.copy(activeTimers = st.activeTimers.filterNot { it.id == target.id }) }
        return "টাইমার '${target.label}' বাতিল করেছি।"
    }

    /**
     * Unified Jarvis/AntiGem Entry Point for BOTH Multimodal Live Voice AND Text Chat.
     * - Quick turns (conversation, screen read, status, battery, timer, memory search, voice settings, stop)
     *   run synchronously and return the exact Agent answer for Live API to speak immediately.
     * - Heavy/multi-step jobs (coding, localhost, apps/messages, Drive, GitHub, bots, MCP, ADB, web research)
     *   start in the background, immediately say "ওকে, আমি কাজ শুরু করছি।", and deliver the final result
     *   back via Live API when complete!
     */
    suspend fun handleVoiceOrChatTurn(
        context: Context,
        goal: String,
        apiKey: String,
        requestedMode: String = "AUTO",
        fromVoice: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank()) return@withContext "বলুন, কী কাজ করতে হবে?"

        val low = cleanGoal.lowercase(Locale.ROOT)
        val isExplicitStop = low == "stop" || low == "থামো" || low == "সব বন্ধ করো" || low == "কাজ থামাও"
        if (isExplicitStop) {
            return@withContext "AGENT_ANSWER: ${stopAllTasksAndTimers()}"
        }

        val wantsBackground = when (requestedMode.uppercase(Locale.ROOT)) {
            "SYNC" -> false
            "BACKGROUND" -> true
            else -> shouldRunAsBackgroundTask(low)
        }

        if (wantsBackground) {
            val openTerm = low.contains("টার্মিনাল") || low.contains("terminal") ||
                low.contains("কোড") || low.contains("code") || low.contains("html") ||
                low.contains("ওয়েব") || low.contains("website") || low.contains("localhost") ||
                low.contains("লোকালহোস্ট") || low.contains("adb") || low.contains("mcp") ||
                low.contains("বট") || low.contains("bot") || low.contains("github") ||
                low.contains("drive") || low.contains("ড্রাইভ")
            launchBackgroundJarvisTask(
                context = appCtx,
                bossOrder = cleanGoal,
                apiKey = apiKey,
                openTerminal = openTerm,
                speakStartCue = !fromVoice
            )
            return@withContext "TASK_STARTED_SPEAK_EXACTLY: ওকে, আমি কাজ শুরু করছি।"
        }

        val answer = executeBossOrderBlocking(
            context = appCtx,
            bossOrder = cleanGoal,
            apiKey = apiKey,
            openTerminal = false
        )
        platformBridge?.showStatusReply(answer)
        if (!fromVoice) {
            platformBridge?.speakViaLiveApi(answer)
        }
        "AGENT_ANSWER: $answer"
    }

    private fun shouldRunAsBackgroundTask(low: String): Boolean {
        val quickSignals = listOf(
            "স্ক্রিনে কী", "স্ক্রিন দেখ", "কি আছে স্ক্রিনে", "what is on screen", "read screen",
            "কয়টা বাজে", "সময়", "সময়", "ব্যাটারি", "battery", "কে কথা বল", "who am i",
            "টাইমার", "timer", "মিনিট পর", "সেকেন্ড পর", "থামো", "বন্ধ করো",
            "হ্যালো", "কেমন আছ", "hello", "hi ", "কে তুমি", "নাম কি", "ধন্যবাদ", "thanks",
            "টর্চ", "flashlight", "ফ্ল্যাশলাইট", "ভলিউম", "volume", "ব্রাইটনেস", "brightness",
            "ভয়েস চেঞ্জ", "voice change", "মাইক", "মিউট", "মনে আছে", "সার্চ মেমোরি"
        )
        if (quickSignals.any { low.contains(it) } &&
            !low.contains("কোড") && !low.contains("বানাও") && !low.contains("তৈরি") &&
            !low.contains("ডাউনলোড") && !low.contains("ইনস্টল")
        ) {
            return false
        }
        val backgroundSignals = listOf(
            "বানাও", "তৈরি কর", "লিখো", "কোড", "code", "html", "css", "js", "python",
            "ওয়েবসাইট", "website", "app", "অ্যাপ", "ইনস্টল", "install", "আপডেট", "update",
            "পাঠাও", "মেসেজ", "whatsapp", "হোয়াটসঅ্যাপ", "telegram", "টেলিগ্রাম", "মেসেঞ্জার",
            "কল কর", "ড্রাইভ", "drive", "github", "গিটহাব", "টার্মিনাল", "terminal",
            "লোকালহোস্ট", "localhost", "serve", "bot", "বট", "mcp", "adb", "রুটিন", "routine",
            "ছবি", "image", "খুঁজে বের", "সার্চ কর", "রিসার্চ", "চেক কর", "ঠিক কর", "ফিক্স"
        )
        return backgroundSignals.any { low.contains(it) } || low.length > 120
    }

    fun launchBackgroundJarvisTask(
        context: Context,
        bossOrder: String,
        apiKey: String,
        openTerminal: Boolean = false,
        speakStartCue: Boolean = true
    ): String {
        val appCtx = context.applicationContext
        val cleanGoal = bossOrder.trim()
        val taskId = "task-${taskSeq.getAndIncrement()}"
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val initialTask = JarvisBackgroundTask(
            id = taskId,
            goal = cleanGoal,
            status = "RUNNING",
            startedAt = stamp,
            summaryBn = "কাজ চলছে..."
        )
        _state.update { it.copy(activeTasks = (it.activeTasks + initialTask).takeLast(12)) }
        if (speakStartCue) {
            val cue = "ওকে, আমি কাজ শুরু করছি।"
            platformBridge?.showStatusReply(cue)
            platformBridge?.speakViaLiveApi(cue)
        }
        val job = scope.launch {
            try {
                val report = executeBossOrderBlocking(
                    context = appCtx,
                    bossOrder = cleanGoal,
                    apiKey = apiKey,
                    openTerminal = openTerminal
                )
                backgroundTaskJobs.remove(taskId)
                _state.update { st ->
                    st.copy(activeTasks = st.activeTasks.map { t ->
                        if (t.id == taskId) t.copy(status = "DONE", summaryBn = report.take(120)) else t
                    })
                }
                platformBridge?.showStatusReply(report)
                platformBridge?.speakViaLiveApi(report)
            } catch (ce: CancellationException) {
                backgroundTaskJobs.remove(taskId)
                _state.update { st ->
                    st.copy(activeTasks = st.activeTasks.map { t ->
                        if (t.id == taskId) t.copy(status = "STOPPED", summaryBn = "বাতিল করা হয়েছে") else t
                    })
                }
            } catch (e: Exception) {
                backgroundTaskJobs.remove(taskId)
                val err = "কাজটি করতে গিয়ে সমস্যা হয়েছে: ${e.message ?: "অজানা ত্রুটি"}"
                _state.update { st ->
                    st.copy(activeTasks = st.activeTasks.map { t ->
                        if (t.id == taskId) t.copy(status = "ERROR", summaryBn = err.take(120)) else t
                    })
                }
                platformBridge?.showStatusReply(err)
                platformBridge?.speakViaLiveApi(err)
            }
        }
        backgroundTaskJobs[taskId] = job
        return taskId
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
            missionPlan = listOf(
                MissionPlanStep(1, "আদেশ বিশ্লেষণ ও Antigravity প্ল্যান তৈরি", MissionPlanStepStatus.RUNNING),
                MissionPlanStep(2, "প্রয়োজনীয় কোড / টুল / সার্ভার প্রস্তুত করা", MissionPlanStepStatus.PENDING),
                MissionPlanStep(3, "যাচাই ও চূড়ান্ত ফলাফল প্রদর্শন", MissionPlanStepStatus.PENDING)
            ),
            livePreviewUrl = "",
            steps = emptyList(),
            pendingApproval = null,
            finalReportBn = "",
            activeModelName = GeminiModelResolver.cached?.brain?.firstOrNull() ?: "models/gemini-3.8-flash",
            totalToolsExecuted = 0,
            isTerminalOverlayRequested = openTerminal
        )
        AgentTerminalEngine.updateLiveWritePhase(
            phase = LiveWritePhase.PLANNING,
            statusDetailBn = "🧠 '$cleanGoal' — এর জন্য ধাপভিত্তিক প্ল্যান তৈরি হচ্ছে..."
        )

        AgentTerminalEngine.appendLine(
            kind = TerminalLineKind.SYSTEM,
            text = "🤖 [ANTIGRAVITY AGENT STARTED]\n🎯 Goal: $cleanGoal",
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
                val isDone = decision.optBoolean("is_done", false) ||
                    toolName == "finish" ||
                    toolName == "answer_direct" ||
                    toolName.isBlank()

                // Capture structured upfront Mission Plan checklist on step 1 if model supplied plan_steps_bn
                val planArr = decision.optJSONArray("plan_steps_bn")
                if (step == 1 && planArr != null && planArr.length() > 0) {
                    val dynamicPlan = buildList {
                        for (i in 0 until planArr.length().coerceAtMost(6)) {
                            val title = planArr.optString(i).trim()
                            if (title.isNotBlank()) {
                                add(
                                    MissionPlanStep(
                                        index = i + 1,
                                        titleBn = title,
                                        status = if (i == 0) MissionPlanStepStatus.RUNNING else MissionPlanStepStatus.PENDING
                                    )
                                )
                            }
                        }
                    }
                    if (dynamicPlan.isNotEmpty()) {
                        _state.update { it.copy(missionPlan = dynamicPlan) }
                    }
                } else {
                    advanceMissionPlanRunning(step)
                }

                AgentTerminalEngine.appendLine(
                    kind = TerminalLineKind.THOUGHT,
                    text = "🧠 [Step $step/$maxSteps] $thoughtBn",
                    actor = "AGENT"
                )

                if (isDone) {
                    finalAnswer = decision.optString("final_answer_bn")
                        .ifBlank { decision.optString("final_answer") }
                        .ifBlank { argsObj.optString("answer_bn") }
                        .ifBlank { argsObj.optString("answer") }
                        .ifBlank { thoughtBn }
                    _state.update { st ->
                        st.copy(
                            missionPlan = st.missionPlan.map { p ->
                                if (p.status != MissionPlanStepStatus.FAILED) p.copy(status = MissionPlanStepStatus.DONE) else p
                            }
                        )
                    }
                    AgentTerminalEngine.updateLiveWritePhase(
                        phase = LiveWritePhase.DONE,
                        statusDetailBn = "✅ সব ধাপ সম্পন্ন হয়েছে"
                    )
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
            "adb_exec" -> {
                val cmd = args.optString("command").trim()
                val low = cmd.lowercase(Locale.ROOT)
                val isMutating = low.startsWith("tap") || low.startsWith("swipe") || low.startsWith("input") ||
                    low.startsWith("keyevent") || low.startsWith("launch") ||
                    (low.startsWith("shell") && (low.contains("rm ") || low.contains("pm uninstall") || low.contains("reboot") || low.contains("settings put")))
                if (isMutating) {
                    Triple(
                        "ADB ডিভাইস কন্ট্রোল অনুমতি",
                        "এজেন্ট আপনার ডিভাইসে এই ADB কমান্ডটি চালাতে চায়: adb $cmd",
                        "adb $cmd"
                    )
                } else null
            }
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
                    raw.startsWith("adb tap") || raw.startsWith("adb swipe") || raw.startsWith("adb input") || raw.startsWith("adb keyevent") -> Triple(
                        "ADB ডিভাইস কন্ট্রোল অনুমতি",
                        "টার্মিনাল কমান্ড ফোনে অ্যাকশন চালাবে: $raw",
                        raw
                    )
                    else -> null
                }
            }
            else -> null
        }
    }

    private fun advanceMissionPlanRunning(stepIndex: Int) {
        _state.update { st ->
            if (st.missionPlan.isEmpty()) return@update st
            val targetIdx = (stepIndex - 1).coerceIn(0, st.missionPlan.lastIndex)
            st.copy(
                missionPlan = st.missionPlan.mapIndexed { idx, p ->
                    when {
                        idx < targetIdx && p.status != MissionPlanStepStatus.FAILED -> p.copy(status = MissionPlanStepStatus.DONE)
                        idx == targetIdx -> p.copy(status = MissionPlanStepStatus.RUNNING)
                        else -> p
                    }
                }
            )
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

            "code_patch", "write_live_content" -> {
                val fileName = args.optString("file_name").ifBlank {
                    AgentTerminalEngine.state.value.activeFileName.ifBlank { "archer_output.html" }
                }
                val language = args.optString("language").trim()
                val code = args.optString("code").ifBlank { args.optString("content") }
                val cmd = "write $fileName (${code.lines().size} lines)"
                AgentTerminalEngine.appendLine(TerminalLineKind.COMMAND, "agent@archer:~$ $cmd", actor = "AGENT")
                // Stream live line-by-line so Boss sees the exact writing process in real time!
                AgentTerminalEngine.streamWriteIntoWorkspace(
                    fileName = fileName,
                    content = code,
                    languageHint = language,
                    detailBn = "✍️ '$fileName' লাইন বাই লাইন লেখা চলছে..."
                )
                AgentTerminalEngine.updateLiveWritePhase(
                    phase = LiveWritePhase.VERIFYING,
                    targetFileName = fileName,
                    statusDetailBn = "🔍 '$fileName' সিনট্যাক্স ও নিরাপত্তা অডিট চলছে..."
                )
                val audit = AgentTerminalEngine.checkCodeStatic(fileName, code, language)
                AgentTerminalEngine.updateLiveWritePhase(
                    phase = LiveWritePhase.DONE,
                    targetFileName = fileName,
                    statusDetailBn = "✅ '$fileName' লেখা ও অডিট সম্পন্ন (${code.lines().size} লাইন)"
                )
                val out = "⚡ Live-wrote '$fileName' (${code.lines().size} lines, ${code.length} chars).\n${audit.second}"
                AgentTerminalEngine.appendLine(
                    if (audit.first == 0) TerminalLineKind.SUCCESS else TerminalLineKind.STDERR,
                    out,
                    actor = "AGENT",
                    exitCode = if (audit.first == 0) 0 else 1
                )
                Triple(cmd, if (audit.first == 0) 0 else 1, out)
            }

            "localhost_serve" -> {
                val action = args.optString("action").ifBlank { "publish" }.lowercase(Locale.ROOT)
                val port = args.optInt("port", LocalhostServerEngine.state.value.requestedPort)
                val fileName = args.optString("file_name").ifBlank { AgentTerminalEngine.state.value.activeFileName.ifBlank { "index.html" } }
                val content = args.optString("content")
                val routePath = args.optString("route_path").trim()
                val routePayload = args.optString("route_payload").trim()
                AgentTerminalEngine.updateLiveWritePhase(
                    phase = LiveWritePhase.SERVING,
                    targetFileName = fileName,
                    statusDetailBn = "🌐 লোকালহোস্ট (127.0.0.1) সার্ভার চালু ও পাবলিশ হচ্ছে..."
                )
                val (ec, out) = when (action) {
                    "start" -> LocalhostServerEngine.startServer(context, port)
                    "stop" -> LocalhostServerEngine.stopServer()
                    "route" -> LocalhostServerEngine.registerCustomRoute(context, routePath, routePayload, autoStart = true)
                    else -> {
                        val finalBody = content.ifBlank { AgentTerminalEngine.state.value.activeCodeBuffer }
                        if (finalBody.isBlank()) {
                            LocalhostServerEngine.startServer(context, port)
                        } else {
                            if (content.isNotBlank()) {
                                AgentTerminalEngine.streamWriteIntoWorkspace(fileName, finalBody)
                            }
                            if (!LocalhostServerEngine.state.value.isRunning) {
                                LocalhostServerEngine.startServer(context, port)
                            }
                            val url = LocalhostServerEngine.publishFile(context, fileName, finalBody, setAsIndex = true, autoStartIfStopped = true)
                            _state.update { it.copy(livePreviewUrl = url) }
                            0 to "🚀 Published '$fileName' live at $url (${LocalhostServerEngine.state.value.portNoticeBn})"
                        }
                    }
                }
                if (LocalhostServerEngine.state.value.isRunning) {
                    _state.update { it.copy(livePreviewUrl = LocalhostServerEngine.state.value.previewUrl) }
                }
                AgentTerminalEngine.updateLiveWritePhase(phase = LiveWritePhase.DONE, statusDetailBn = "✅ লোকালহোস্ট প্রস্তুত")
                Triple("serve $action", ec, out)
            }

            "bot_control" -> {
                val cmd = args.optString("command").ifBlank { "list" }.trim()
                val r = AgentTerminalEngine.executeCommand(context, "bot $cmd", initiatedBy = "AGENT")
                Triple("bot $cmd", r.exitCode, r.output)
            }

            "mcp_call" -> {
                val server = args.optString("server").ifBlank { "archer-local" }.trim()
                val tool = args.optString("tool_name").ifBlank { args.optString("tool") }.trim()
                val toolArgsJson = args.optJSONObject("arguments")?.toString() ?: args.optString("arguments", "{}")
                val cmd = "mcp call $server $tool"
                AgentTerminalEngine.appendLine(TerminalLineKind.COMMAND, "agent@archer:~$ $cmd $toolArgsJson", actor = "AGENT")
                val (ec, out) = McpToolConnectorEngine.callTool(context, server, tool, toolArgsJson)
                AgentTerminalEngine.appendLine(if (ec == 0) TerminalLineKind.STDOUT else TerminalLineKind.STDERR, out, actor = "AGENT", exitCode = ec)
                Triple(cmd, ec, out)
            }

            "adb_exec" -> {
                val subCmd = args.optString("command").ifBlank { "devices" }.trim()
                val r = AgentTerminalEngine.executeCommand(context, "adb $subCmd", initiatedBy = "AGENT")
                Triple("adb $subCmd", r.exitCode, r.output)
            }

            "workspace_list" -> {
                val out = AntigravityFileAgent.listFiles(context)
                AgentTerminalEngine.appendLine(TerminalLineKind.STDOUT, out, actor = "AGENT", exitCode = 0)
                Triple("workspace_list", 0, out)
            }

            "workspace_read" -> {
                val p = args.optString("path").ifBlank { "index.html" }
                val startLine = args.optInt("start_line", 1)
                val endLine = args.optInt("end_line", 250)
                val out = AntigravityFileAgent.readFile(context, p, startLine, endLine)
                Triple("workspace_read $p", if (out.startsWith("Read error") || out.startsWith("File not found")) 1 else 0, out)
            }

            "workspace_write" -> {
                val p = args.optString("path").ifBlank { "index.html" }
                val content = args.optString("content", "")
                val expectedHash = args.optString("expected_hash", "")
                val out = AntigravityFileAgent.writeFile(context, p, content, expectedHash)
                val ec = if (out.startsWith("REJECTED") || out.startsWith("Write error")) 1 else 0
                AgentTerminalEngine.appendLine(if (ec == 0) TerminalLineKind.STDOUT else TerminalLineKind.STDERR, out, actor = "AGENT", exitCode = ec)
                Triple("workspace_write $p", ec, out)
            }

            "workspace_edit" -> {
                val p = args.optString("path").ifBlank { "index.html" }
                val target = args.optString("target", "")
                val replacement = args.optString("replacement", "")
                val out = AntigravityFileAgent.editFile(context, p, target, replacement)
                val ec = if (out.startsWith("REJECTED") || out.startsWith("Edit error") || out.startsWith("File not found")) 1 else 0
                AgentTerminalEngine.appendLine(if (ec == 0) TerminalLineKind.STDOUT else TerminalLineKind.STDERR, out, actor = "AGENT", exitCode = ec)
                Triple("workspace_edit $p", ec, out)
            }

            "workspace_grep" -> {
                val q = args.optString("query", "")
                val out = AntigravityFileAgent.grepFiles(context, q)
                Triple("workspace_grep $q", 0, out)
            }

            "workspace_checkpoint" -> {
                val op = args.optString("op").ifBlank { "list" }.lowercase()
                val cpId = args.optString("checkpoint_id", "")
                val out = if (op == "restore" && cpId.isNotBlank()) {
                    AntigravityFileAgent.restoreCheckpoint(context, cpId)
                } else {
                    val cps = AntigravityFileAgent.listCheckpoints(context)
                    if (cps.isEmpty()) "No workspace checkpoints yet."
                    else cps.joinToString("\n") { "- ${it.id} (${it.fileName} @ ${it.timestampLabel})" }
                }
                Triple("workspace_checkpoint $op", 0, out)
            }

            "antigravity_hub" -> {
                val op = args.optString("op").ifBlank { "status" }.lowercase()
                val out = when (op) {
                    "login" -> AntigravityHubEngine.triggerHubLogin(context, args.optString("provider", "google")).fold(
                        onSuccess = { "✅ Antigravity Hub login: $it" },
                        onFailure = { "❌ Antigravity Hub login error: ${it.message}" }
                    )
                    "logout" -> AntigravityHubEngine.logoutHub(context).fold(
                        onSuccess = { "✅ Antigravity Hub logged out" },
                        onFailure = { "❌ Logout error: ${it.message}" }
                    )
                    else -> {
                        AntigravityHubEngine.checkHubHealthAndAuth(context)
                        AntigravityHubEngine.state.value.statusBn
                    }
                }
                Triple("antigravity_hub $op", 0, out)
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

            "answer_direct" -> {
                val ans = args.optString("answer_bn").ifBlank { args.optString("answer") }.trim()
                Triple("answer_direct", 0, ans)
            }

            "screen_read" -> {
                val res = platformBridge?.readLiveScreenSnapshot()
                    ?: "Accessibility / Screen Reader ব্রিজ সংযুক্ত নয়।"
                Triple("screen_read", 0, res)
            }

            "screen_agent" -> {
                val goal = args.optString("goal").trim()
                val targetApp = args.optString("target_app").trim()
                val recipient = args.optString("recipient").trim()
                val message = args.optString("message").trim()
                val autoSend = !args.optString("auto_send", "true").equals("false", ignoreCase = true)
                val res = platformBridge?.executePhoneOrScreenAction(goal, targetApp, recipient, message, autoSend)
                    ?: "স্ক্রিন এজেন্ট ব্রিজ প্রস্তুত নয়।"
                Triple("screen_agent ${targetApp.ifBlank { goal.take(32) }}", 0, res)
            }

            "install_app" -> {
                val appName = args.optString("app_name").ifBlank { args.optString("target") }.trim()
                val isUpdate = args.optString("mode").contains("UPDATE", ignoreCase = true)
                val res = platformBridge?.installApp(appName, isUpdate) ?: "ইনস্টল ব্রিজ প্রস্তুত নয়।"
                Triple("install_app $appName", 0, res)
            }

            "web_search" -> {
                val q = args.optString("query").trim()
                val useMaps = args.optString("use_maps").equals("true", ignoreCase = true)
                val url = args.optString("url").trim()
                val res = platformBridge?.webSearch(q, useMaps, url) ?: "ওয়েব সার্চ ব্রিজ প্রস্তুত নয়।"
                Triple("web_search ${q.take(36)}", 0, res)
            }

            "memory_op" -> {
                val op = args.optString("op", "search").trim().lowercase(Locale.ROOT)
                val title = args.optString("title").trim()
                val content = args.optString("content").trim()
                val category = args.optString("category", "USER_PREFERENCE").trim()
                val query = args.optString("query").ifBlank { title }.trim()
                val res = platformBridge?.memoryOp(op, title, content, category, query) ?: "মেমোরি ব্রিজ প্রস্তুত নয়।"
                Triple("memory $op", 0, res)
            }

            "smart_routine" -> {
                val rId = args.optString("routine", "MORNING_BRIEFING").trim()
                val res = platformBridge?.runSmartRoutine(rId) ?: "রুটিন ব্রিজ প্রস্তুত নয়।"
                Triple("routine $rId", 0, res)
            }

            "hardware_control" -> {
                val op = args.optString("operation").ifBlank { args.optString("op") }.trim().uppercase(Locale.ROOT)
                val value = args.optString("value").trim()
                val label = args.optString("stream_or_label").ifBlank { args.optString("label") }.trim()
                val res = platformBridge?.hardwareControl(op, value, label) ?: "হার্ডওয়্যার ব্রিজ প্রস্তুত নয়।"
                Triple("hardware $op", 0, res)
            }

            "generate_image" -> {
                val prompt = args.optString("prompt").trim()
                val edit = args.optString("edit_existing").equals("true", ignoreCase = true)
                val res = platformBridge?.generateImage(prompt, edit) ?: "ইমেজ স্টুডিও ব্রিজ প্রস্তুত নয়।"
                Triple("generate_image ${prompt.take(30)}", 0, res)
            }

            "timer_op" -> {
                val op = args.optString("op", "set").lowercase(Locale.ROOT)
                val secs = args.optInt("seconds", args.optString("seconds").filter { it.isDigit() }.toIntOrNull() ?: 60)
                val label = args.optString("label").ifBlank { "রিমাইন্ডার" }
                val res = when (op) {
                    "list" -> listTimersSummary()
                    "cancel", "stop" -> cancelTimer(label)
                    else -> startCountdownTimer(context, secs, label)
                }
                Triple("timer $op", 0, res)
            }

            "task_op" -> {
                val op = args.optString("op", "list").lowercase(Locale.ROOT)
                val tid = args.optString("task_id").trim()
                val res = when (op) {
                    "stop" -> stopBackgroundTask(tid)
                    "stop_all" -> stopAllTasksAndTimers()
                    else -> listTasksSummary()
                }
                Triple("task $op", 0, res)
            }

            "voice_settings" -> {
                val res = platformBridge?.voiceSettings(
                    voice = args.optString("voice").trim(),
                    micBoost = args.optString("mic_boost").trim(),
                    audioRoute = args.optString("audio_route").trim(),
                    personality = args.optString("personality").trim(),
                    customRule = args.optString("custom_rule").trim()
                ) ?: "ভয়েস সেটিংস ব্রিজ প্রস্তুত নয়।"
                Triple("voice_settings", 0, res)
            }

            "notification_assist" -> {
                val mode = args.optString("mode", "READ_NOTIFICATIONS").trim()
                val filter = args.optString("app_or_sender").trim()
                val reply = args.optString("reply_text").trim()
                val res = platformBridge?.notificationAssist(mode, filter, reply) ?: "নোটিফিকেশন ব্রিজ প্রস্তুত নয়।"
                Triple("notification $mode", 0, res)
            }

            "voice_biometrics" -> {
                val res = platformBridge?.voiceBiometrics(
                    op = args.optString("operation", "WHO_IS_SPEAKING").trim(),
                    speakerName = args.optString("speaker_name").trim(),
                    role = args.optString("speaker_role").trim(),
                    genderHint = args.optString("gender_hint").trim(),
                    lockEnabled = args.optString("lock_enabled").trim()
                ) ?: "ভয়েস বায়োমেট্রিক্স ব্রিজ প্রস্তুত নয়।"
                Triple("voice_biometrics", 0, res)
            }

            "send_file" -> {
                val rec = args.optString("recipient").trim()
                val fn = args.optString("file_name").trim()
                val zip = args.optString("send_as_zip").equals("true", ignoreCase = true)
                val cap = args.optString("caption").trim()
                val res = platformBridge?.sendGeneratedFile(rec, fn, zip, cap) ?: "ফাইল শেয়ার ব্রিজ প্রস্তুত নয়।"
                Triple("send_file $rec", 0, res)
            }

            "confirm_pending_save" -> {
                val save = !args.optString("decision", "SAVE").contains("DISCARD", ignoreCase = true)
                val res = platformBridge?.confirmPendingSave(save) ?: "সেভ ব্রিজ প্রস্তুত নয়।"
                Triple("confirm_pending_save", 0, res)
            }

            "self_update" -> {
                val mode = args.optString("mode", "INSTALL_UPDATE").trim()
                val title = args.optString("title").trim()
                val spec = args.optString("specification").trim()
                val res = platformBridge?.selfHealOrUpdate(mode, title, spec) ?: "সেলফ-আপডেট ব্রিজ প্রস্তুত নয়।"
                Triple("self_update $mode", 0, res)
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

        val localSt = LocalhostServerEngine.state.value
        val botSt = LocalBotRunnerEngine.state.value
        val mcpManifest = McpToolConnectorEngine.buildAgentMcpToolManifest()
        val adbSt = HybridAdbBridgeEngine.state.value

        val systemPrompt = """
            You are ARCHER AI v6.5 — the Unified Jarvis/Antigravity Autonomous Mobile Agent & IDE Brain.
            
            STRICT RULES:
            1. Speak warmly and naturally in Bangla in first person ("আমি") addressing Boss as '${bioSt.recommendedBanglaAddress}'. NEVER say "এজেন্টকে দিয়ে দিছি" or mention internal handoffs.
            2. CONVERSATIONAL / GENERAL QUESTIONS: If the user is just chatting, greeting, or asking a general question that needs no external tool, return `is_done: true` (or `tool: "finish"`) with a crisp natural `final_answer_bn` on Step 1!
            3. LIVE SCREEN / PHONE / MESSAGING / APPS:
               - For "স্ক্রিনে কী আছে?", ALWAYS call `screen_read` first.
               - To open apps, call, search in YouTube/apps, or send WhatsApp/Telegram/Messenger messages, call `screen_agent`!
               - To install/update an app from Play Store, call `install_app`.
            4. REAL-TIME INTERNET & FACTS: For weather, news, prices, URLs, places, or live facts, call `web_search`.
            5. CODE, LOCALHOST, BOTS, MCP, ADB, DRIVE, GITHUB:
               - For writing code/HTML/scripts, call `write_live_content` (and `localhost_serve` if web app/HTML/JS).
               - Use `drive_*`, `github_*`, `bot_control`, `mcp_call`, `adb_exec`, `memory_op`, `timer_op`, `task_op`, `smart_routine`, `hardware_control`, `notification_assist`, `voice_biometrics`, `voice_settings`, `generate_image`, `send_file`, `confirm_pending_save`, `self_update`.
            6. PLAN-FIRST on multi-step jobs: On Step 1, include `"plan_steps_bn": ["ধাপ ১...", "ধাপ ২..."]`.
            7. Respond ONLY with a valid raw JSON object (no markdown fences):
               {
                 "plan_steps_bn": ["optional 2-5 concise Bangla steps"],
                 "thought_bn": "Short clear Bangla thought",
                 "tool": "one of: screen_read, screen_agent, install_app, web_search, memory_op, smart_routine, hardware_control, generate_image, timer_op, task_op, voice_settings, notification_assist, voice_biometrics, send_file, confirm_pending_save, self_update, write_live_content, code_patch, code_check, code_run, localhost_serve, bot_control, mcp_call, adb_exec, workspace_list, workspace_read, workspace_write, workspace_edit, workspace_grep, workspace_checkpoint, antigravity_hub, drive_ls, drive_search, drive_read, drive_write, drive_delete, github_repo, github_ls, github_read, msg_check, msg_reply, net_check, sys_check, purge_local, terminal_exec, finish",
                 "args": { ... },
                 "is_done": false,
                 "final_answer_bn": "Fill when is_done=true or tool=finish: crisp verified Bangla reply to speak aloud"
               }
            
            TOOL ARGS REFERENCE:
            - screen_read: {}
            - screen_agent: {"goal": "...", "target_app": "WhatsApp|Telegram|YouTube|CURRENT_SCREEN|...", "recipient": "...", "message": "...", "auto_send": "true|false"}
            - install_app: {"app_name": "...", "mode": "INSTALL|UPDATE"}
            - web_search: {"query": "...", "use_maps": "false|true", "url": "optional https://..."}
            - memory_op: {"op": "save|search|forget", "title": "...", "content": "...", "query": "..."}
            - smart_routine: {"routine": "MORNING_BRIEFING|FOCUS_SHIELD|SYSTEM_TUNEUP|NOTIFICATION_TRIAGE"}
            - hardware_control: {"operation": "TORCH_ON|TORCH_OFF|SET_VOLUME|SET_BRIGHTNESS|SET_ALARM|CHECK_BATTERY", "value": "0-100 or HH:MM", "stream_or_label": "MUSIC|RING|ALARM"}
            - timer_op: {"op": "set|list|cancel", "seconds": 60, "label": "..."}
            - task_op: {"op": "list|stop|stop_all", "task_id": "..."}
            - voice_settings: {"voice": "Charon|Aoede|...", "mic_boost": "1.0-4.0", "personality": "..."}
            - notification_assist: {"mode": "READ_NOTIFICATIONS|CHECK_OTP|PASTE_CONFIRMED_OTP|INLINE_REPLY", "app_or_sender": "...", "reply_text": "..."}
            - generate_image: {"prompt": "...", "edit_existing": "false|true"}
            - write_live_content: {"file_name": "index.html", "language": "HTML|JavaScript|Python|...", "code": "..."}
            - workspace_list / workspace_grep / workspace_read / workspace_write / workspace_edit / workspace_checkpoint: Multi-file Antigravity IDE project ops with MD5 hash-lock & auto-checkpoints (args: path, content, expected_hash, target, replacement, query, op="list|restore", checkpoint_id)
            - antigravity_hub: {"op": "status|login|logout", "provider": "google"}
            - localhost_serve: {"action": "publish|start|stop|route", "port": 8080, "file_name": "index.html", "content": "..."}
            - bot_control / mcp_call / adb_exec / drive_* / github_* / code_check / code_run / finish
        """.trimIndent()

        val userPrompt = buildString {
            appendLine("BOSS ORDER: $goal")
            appendLine("STEP: $stepIndex / $maxSteps")
            appendLine("DRIVE CONNECTED: ${driveSt.isConnected} (${driveSt.linkedEmail})")
            appendLine("LOCALHOST: running=${localSt.isRunning} url=${localSt.baseUrl} activePort=${localSt.activePort}")
            appendLine("BOTS: total=${botSt.bots.size}, running=${botSt.bots.count { it.isRunning }}")
            appendLine("HYBRID ADB: wireless=${adbSt.isWirelessConnected} (${adbSt.wirelessTarget}), accessibilityBridge=${adbSt.accessibilityBridgeReady}")
            appendLine("CONNECTED MCP TOOLS:\n$mcpManifest")
            appendLine("ACTIVE RAM WORKSPACE: ${termSt.activeFileName.ifBlank { "empty" }} (${termSt.activeLanguage}, ${termSt.activeCodeBuffer.length} chars)")
            if (scratchpad.isNotBlank()) {
                appendLine("\nPREVIOUS STEPS & TOOL OBSERVATIONS:\n$scratchpad")
            } else {
                appendLine("\nStep 1: Output plan_steps_bn and call the first real tool.")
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
