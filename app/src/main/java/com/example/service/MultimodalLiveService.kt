package com.example.service

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

private const val TAG = "MultimodalLiveService"

enum class LiveConnectionEngine(
    val id: String,
    val badgeText: String,
    val labelBn: String
) {
    AUTO_HYBRID(
        id = "auto_hybrid",
        badgeText = "GEMINI LIVE WEBSOCKET",
        labelBn = "ডাইরেক্ট Gemini Live WebSocket (BidiGenerateContent)"
    ),
    BUILTIN_FIREBASE_STREAM(
        id = "builtin_stream",
        badgeText = "GEMINI LIVE WEBSOCKET",
        labelBn = "ডাইরেক্ট Gemini Live WebSocket (BidiGenerateContent)"
    ),
    DIRECT_WEBSOCKET_BIDI(
        id = "direct_ws_bidi",
        badgeText = "GEMINI LIVE WEBSOCKET",
        labelBn = "ডাইরেক্ট Gemini Live WebSocket (BidiGenerateContent)"
    )
}

data class MultimodalLiveExportConfig(
    val builtInFirebaseApiKey: String = "",
    val customUserApiKey: String = "",
    val effectiveApiKey: String = "",
    val projectId: String = "",
    val applicationId: String = "",
    val packageName: String = "",
    val certSha1: String = "",
    val websocketBidiEndpoint: String =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
    val fullWebsocketUrlWithKey: String = "",
    val restStreamEndpoint: String =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:streamGenerateContent?alt=sse",
    val activeLiveModel: String = "models/gemini-3.8-live",
    val fallbackStreamModel: String = "models/gemini-3.8-flash",
    val setupHandshakeJson: String = "",
    val setupPayloadJson: String = "",
    val toolsDeclarationJson: String = "",
    val realtimeFramePayloadSample: String = "",
    val pythonLiveClientCode: String = ""
)

data class MultimodalLiveSessionState(
    val isLiveActive: Boolean = false,
    val connectionEngine: LiveConnectionEngine = LiveConnectionEngine.DIRECT_WEBSOCKET_BIDI,
    val engineMode: LiveConnectionEngine = LiveConnectionEngine.DIRECT_WEBSOCKET_BIDI,
    val connectionStatusLabel: String = "CONNECTING • GEMINI LIVE",
    val isWebSocketConnected: Boolean = false,
    val isMicMuted: Boolean = false,
    val isSpeakerMuted: Boolean = false,
    val isCameraStreamEnabled: Boolean = false,
    val isScreenStreamEnabled: Boolean = true,
    val isRealTimeToolsArmed: Boolean = true,
    val isToolsArmed: Boolean = true,
    val isAgentSpeakingLive: Boolean = false,
    val isUserSpeakingBargeIn: Boolean = false,
    val liveRmsLevel: Float = 0f,
    val streamedCameraFrames: Int = 0,
    val streamedScreenFrames: Int = 0,
    val framesSentCount: Int = 0,
    val fpsTelemetry: String = "LIVE 24kHz PCM • VISION",
    val streamedAudioPackets: Int = 0,
    val executedLiveActionsCount: Int = 0,
    val bargeInInterruptCount: Int = 0,
    val lastVisualInsight: String = "ক্যামেরা ও পার্মানেন্ট স্ক্রিন ভিশন সক্রিয়",
    val audioWaveformLevels: List<Float> = listOf(
        0.22f, 0.38f, 0.54f, 0.30f, 0.68f, 0.82f, 0.45f, 0.60f,
        0.75f, 0.42f, 0.58f, 0.85f, 0.50f, 0.36f, 0.62f, 0.28f
    ),
    val lastLiveToolSummary: String = "লাইভ ভয়েস, ক্যামেরা ও পার্মানেন্ট স্ক্রিন কন্ট্রোল প্রস্তুত",
    val lastToolExecuted: String = "লাইভ ভয়েস, ক্যামেরা ও ৪-দিকের স্ক্রিন কন্ট্রোল প্রস্তুত",
    val lastCopiedLabel: String = "",
    val liveStreamingPartialReply: String = "",
    val activeModelName: String = "models/gemini-3.8-live",
    val activeVoiceName: String = "Charon",
    val activeVoiceTitleBn: String = "Charon • মেইন ছেলে ভয়েস (আসল মানুষের মতো স্পষ্ট)",
    val micSensitivityBoost: Float = 2.8f,
    val statusMessageBn: String = "Gemini Live প্রস্তুত — সরাসরি কথা বলুন",
    val exportConfig: MultimodalLiveExportConfig = MultimodalLiveExportConfig()
)

class MultimodalLiveService(
    private val context: Context,
    private val onLiveSpokenChunkOrReply: (textChunk: String, isFinalTurn: Boolean) -> Unit,
    private val onExecuteLiveActionTag: (userUtterance: String, rawAiResponse: String) -> Unit,
    private val onBargeInInterruptRequested: () -> Unit,
    private val onUserTranscript: (String) -> Unit = {}
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(MultimodalLiveSessionState())
    val state: StateFlow<MultimodalLiveSessionState> = _state.asStateFlow()

    @Volatile
    private var latestCameraBitmap: Bitmap? = null

    @Volatile
    private var latestScreenBitmap: Bitmap? = null

    private var framePumpJob: Job? = null
    private var audioRecordPumpJob: Job? = null
    private var audioPlaybackPumpJob: Job? = null
    private var activeWebSocket: WebSocket? = null

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    // Non-blocking 24kHz PCM playback queue + AudioTrack so WebSocket onMessage never blocks
    // and barge-in flushes audio in < 10ms.
    private val audioTrackLock = Any()
    private var liveOutputAudioTrack: AudioTrack? = null
    private val pcmPlaybackQueue = ConcurrentLinkedQueue<ByteArray>()
    @Volatile
    private var lastAudioChunkPlayedAtMs: Long = 0L

    // Live model candidates: dynamically resolved first, then latest verified Gemini Live models.
    private var liveModelCandidates: List<String> = listOf(
        "models/gemini-3.8-live",
        "models/gemini-3.5-flash-live",
        "models/gemini-3.1-flash-live-preview"
    )
    @Volatile private var modelIndex = 0
    private val wsBidiModel: String get() = liveModelCandidates[modelIndex.coerceIn(0, liveModelCandidates.size - 1)]
    @Volatile private var setupDone = false
    @Volatile var lastFrameForBrain: Bitmap? = null
    private var lastSentSig: IntArray? = null
    private var lastSentAt = 0L
    private var lastScreenContextPushedAtMs = 0L
    private var lastScreenContextSig = ""
    private var reconnectAttempts = 0
    private var toolCallHandler: (suspend (String) -> String)? = null
    private val userTurnBuf = StringBuilder()
    private val modelTurnBuf = StringBuilder()
    @Volatile private var pendingTextTurn: String? = null
    @Volatile private var activePersonality: com.example.model.AgentPersonalityPreset =
        com.example.model.AgentPersonalityPreset.CORE_JARVIS_BOSS
    @Volatile private var activeVoicePreset: com.example.model.AgentVoicePreset =
        com.example.model.AgentVoicePreset.CHARON_MALE
    @Volatile private var customPersonalityPrompt: String = ""
    @Volatile private var micSensitivityBoost: Float = 2.8f
    @Volatile private var lastRmsUiUpdateAtMs: Long = 0L
    @Volatile private var totalStreamedAudioPackets: Int = 0

    fun setToolCallHandler(handler: suspend (String) -> String) {
        toolCallHandler = handler
    }

    private var namedToolHandler: (suspend (String, JSONObject) -> String)? = null
    fun setNamedToolHandler(handler: suspend (String, JSONObject) -> String) {
        namedToolHandler = handler
    }

    private var onUserTurnCompleteForMemory: ((userUtterance: String, aiReply: String) -> Unit)? = null
    fun setOnUserTurnCompleteForMemory(listener: (userUtterance: String, aiReply: String) -> Unit) {
        onUserTurnCompleteForMemory = listener
    }

    fun queueTurnBeforeStart(textPayload: String?) {
        pendingTextTurn = textPayload?.takeIf { it.isNotBlank() }
    }

    /**
     * Speaks the Agent's exact answer/update through the active Multimodal Live API audio stream.
     * Returns true if delivered to the Live WebSocket, or false so the caller can fall back to TTS.
     */
    fun speakAgentMessageViaLiveApi(agentMessage: String): Boolean {
        val clean = agentMessage.trim()
        if (clean.isBlank()) return false
        if (!_state.value.isLiveActive || _state.value.isSpeakerMuted) return false
        if (!_state.value.isWebSocketConnected || !setupDone || activeWebSocket == null) return false

        val payload = "[AGENT_RESULT_DELIVER_NOW — এই উত্তরটি বসকে এখনই আপনার স্বাভাবিক মানুষের মতো বাংলা ভয়েসে সরাসরি শুনিয়ে দিন। 'এজেন্টকে দিয়ে দিছি' বা 'agent' বলবেন না, নিজেই কাজ করেছেন এমনভাবে বলুন]:\n$clean"
        sendClientContentTurnOverWs(payload)
        return true
    }

    fun setMicSensitivityBoost(boost: Float) {
        val clamped = boost.coerceIn(1.0f, 4.0f)
        micSensitivityBoost = clamped
        _state.value = _state.value.copy(
            micSensitivityBoost = clamped,
            isMicMuted = false,
            statusMessageBn = "শোনার পাওয়ার (Mic Gain): ${String.format( java.util.Locale.US, "%.1fx", clamped)} • শুনছি…"
        )
        if (_state.value.isLiveActive && (audioRecordPumpJob == null || audioRecordPumpJob?.isActive != true)) {
            startRealTimeAudioRecordPump()
        }
    }

    fun updateVoicePreset(
        voicePreset: com.example.model.AgentVoicePreset,
        reconnectIfActive: Boolean = true,
        greetingPromptAfterSwitch: String? = null
    ) {
        activeVoicePreset = voicePreset
        _state.value = _state.value.copy(
            activeVoiceName = voicePreset.liveVoiceName,
            activeVoiceTitleBn = voicePreset.titleBn,
            isMicMuted = false
        )
        if (!greetingPromptAfterSwitch.isNullOrBlank()) {
            pendingTextTurn = greetingPromptAfterSwitch
        }
        if (reconnectIfActive && _state.value.isLiveActive) {
            stopAndFlushLiveAudioTrack()
            ExternalMicArbiter.setGeminiLiveOwningMic(true)
            connectDirectBidiWebSocketIfPossible()
            if (audioRecordPumpJob == null || audioRecordPumpJob?.isActive != true) {
                startRealTimeAudioRecordPump()
            }
            if (audioPlaybackPumpJob == null || audioPlaybackPumpJob?.isActive != true) {
                startAudioPlaybackPump()
            }
        }
    }

    fun updatePersonality(
        preset: com.example.model.AgentPersonalityPreset,
        customPrompt: String = "",
        voiceOverride: com.example.model.AgentVoicePreset? = null,
        reconnectIfActive: Boolean = true,
        greetingPromptAfterSwitch: String? = null
    ) {
        activePersonality = preset
        customPersonalityPrompt = customPrompt.trim()
        val targetVoice = voiceOverride ?: com.example.model.AgentVoicePreset.fromIdOrVoiceName(preset.liveVoiceName)
        activeVoicePreset = targetVoice
        _state.value = _state.value.copy(
            activeVoiceName = targetVoice.liveVoiceName,
            activeVoiceTitleBn = targetVoice.titleBn,
            isMicMuted = false
        )
        if (!greetingPromptAfterSwitch.isNullOrBlank()) {
            pendingTextTurn = greetingPromptAfterSwitch
        }
        if (reconnectIfActive && _state.value.isLiveActive) {
            stopAndFlushLiveAudioTrack()
            ExternalMicArbiter.setGeminiLiveOwningMic(true)
            connectDirectBidiWebSocketIfPossible()
            if (audioRecordPumpJob == null || audioRecordPumpJob?.isActive != true) {
                startRealTimeAudioRecordPump()
            }
            if (audioPlaybackPumpJob == null || audioPlaybackPumpJob?.isActive != true) {
                startAudioPlaybackPump()
            }
        }
    }

    init {
        ExternalMicArbiter.init(context)
        SmartMemoryAndSelfUpdateEngine.init(context)
        UnifiedAudioRouterBus.init(context)
        AgentAbilitySwitchesBus.ensureInitialized(context)
        ScreenCaptureSessionBus.syncSavedPreference(context)
        val isActuallyCapturing = ScreenCaptureSessionBus.isPermanentlyReady()
        _state.value = _state.value.copy(isScreenStreamEnabled = isActuallyCapturing)
        refreshExportConfig(customApiKey = "")
    }

    private fun strProp(desc: String) = JSONObject().put("type", "STRING").put("description", desc)

    private fun toolDecl(name: String, desc: String, props: List<Pair<String, String>>, required: List<String>) = JSONObject().apply {
        put("name", name)
        put("description", desc)
        put("parameters", JSONObject().apply {
            put("type", "OBJECT")
            put("properties", JSONObject().apply { props.forEach { (k, d) -> put(k, strProp(d)) } })
            put("required", JSONArray().apply { required.forEach { put(it) } })
        })
    }

    private fun runJarvisAgentDecl() = toolDecl(
        "run_jarvis_agent",
        "PRIMARY TOOL FOR EVERYTHING: Call this tool for EVERY user question, conversation topic, or task (phone/app control, messaging, calls, screen reading, web search, coding, localhost, bots, MCP, ADB, Google Drive, GitHub, memory, timers, routines, hardware, images, voice settings). NEVER answer factual/task questions or execute tasks without calling this first. Set mode='BACKGROUND' for heavy/multi-step tasks (coding, web app, app install, messaging, Drive, GitHub, bots, ADB, research), 'SYNC' for quick answers/screen reading/timers/settings, or 'AUTO' to auto-decide.",
        listOf(
            "goal" to "Exact user request or question in Bangla or English",
            "mode" to "Optional: AUTO (default), SYNC, or BACKGROUND"
        ),
        listOf("goal")
    )

    private fun liveSessionControlDecl() = toolDecl(
        "live_session_control",
        "Control real-time Live audio/video streams only (MIC_MUTE, MIC_UNMUTE, SPEAKER_MUTE, CAMERA_ON, CAMERA_OFF, SCREEN_SHARE_ON, SCREEN_SHARE_OFF, TOUCH_EFFECT_ON, TOUCH_EFFECT_OFF).",
        listOf(
            "feature" to "MIC_MUTE, MIC_UNMUTE, SPEAKER_MUTE, CAMERA_ON, CAMERA_OFF, SCREEN_SHARE_ON, SCREEN_SHARE_OFF, TOUCH_EFFECT_ON, or TOUCH_EFFECT_OFF"
        ),
        listOf("feature")
    )

    private fun stopAllTasksDecl() = toolDecl(
        "stop_all_tasks",
        "Immediately stop all running background tasks, timers, and screen automation macros when the user says stop / থামো / সব বন্ধ করো.",
        emptyList(),
        emptyList()
    )

    private fun powerOffSelfDecl() = toolDecl(
        "power_off_self",
        "Completely turn yourself OFF / shut down when the user says 'একদম বন্ধ হয়ে যাও', 'নিজেকে অফ করো', 'বন্ধ হও', 'অফ হয়ে যাও', or 'turn off completely'.",
        listOf("farewell_message" to "Short 1-sentence natural Bangla goodbye"),
        emptyList()
    )

    private fun appsContextBlock(): String = try {
        "\n\nINSTALLED APPS ON THIS PHONE: " + InstalledAppsIndex.summary(context, 120)
    } catch (_: Exception) { "" }

    private fun buildAllFunctionDeclarations(): JSONArray = JSONArray()
        .put(runJarvisAgentDecl())
        .put(liveSessionControlDecl())
        .put(stopAllTasksDecl())
        .put(powerOffSelfDecl())

    fun currentApiKey(): String =
        Regex("key=([^&]+)").find(_state.value.exportConfig.fullWebsocketUrlWithKey)?.groupValues?.get(1).orEmpty()

    private fun buildPersonalityContextBlock(): String = buildString {
        append("\n\n")
        append(activePersonality.systemPromptDirective)
        append("\nACTIVE VOICE PROFILE: ${activeVoicePreset.liveVoiceName} (${activeVoicePreset.titleBn} - ${activeVoicePreset.gender.labelBn}).")
        append(
            "\nUNIFIED MULTIMODAL LIVE SCREEN VISION: ACTIVE (MILLISECOND STREAM) — " +
                "Multimodal Live Screen Share is your single unified vision engine, running continuously at millisecond speed (combining live MediaProjection frames + Accessibility hardware screenshots + real-time UI node coordinates `label@x,y`). " +
                "NEVER complain that 'মেইন স্ক্রিন শেয়ার চালু হয়নি' or 'Main Screen Share is OFF'."
        )
        val sw = AgentAbilitySwitchesBus.state.value
        append(
            "\nACTIVE ABILITY SWITCHES IN MAIN SETTINGS (STRICTLY OBEY — When a switch is OFF, do NOT use that ability and tell the user to turn it on in Main Settings):\n" +
                "- Silent execution: ${if (sw.silentExecution) "ON (stay quiet while working through multi-step actions; give ONE clear report at the end)" else "OFF (narrate steps as you work)"}\n" +
                "- Background web search & Google Maps (gemini-3.8-flash): ${if (sw.backgroundWebSearch) "ON (use background_web_search tool to look up facts/places without opening browser)" else "OFF (do NOT use background web search; tell user to turn on Background web search in Main Settings)"}\n" +
                "- Ignore background audio & Noise Cancellation: ${if (sw.ignoreBackgroundAudio) "ON (NEAR-FIELD PRIMARY SPEAKER LOCK ACTIVE — listen ONLY to the main user speaking directly into the phone. Strictly ignore any background people talking, room chatter, TV/media voices, or side conversations)" else "OFF"}\n" +
                "- Show tap indicator: ${if (sw.showTapIndicator) "ON" else "OFF"}\n" +
                "- Send crash reports: ${if (sw.sendCrashReports) "ON" else "OFF"}\n" +
                "- Floating avatar: ${sw.floatingAvatar.displayName}"
        )
        if (customPersonalityPrompt.isNotBlank()) {
            append("\nUSER CUSTOM PERSONALITY RULE: ").append(customPersonalityPrompt)
        }
        append("\n\n")
        append(VoiceBiometricsEngine.buildPromptContextForGeminiLive())
        append("\n\n")
        append(GoogleDriveMemorySyncService.buildLiveCloudBrainContextForPrompt())
        append("\n\n")
        append(AppKnowledgeRegistry.compactSummaryForSystemPrompt())
        append(SmartMemoryAndSelfUpdateEngine.buildEvolutionContextForPrompt())
    }

    private fun buildSetupJson(): String = JSONObject().apply {
        put("setup", JSONObject().apply {
            put("model", wsBidiModel)
            put("generationConfig", JSONObject().apply {
                put("responseModalities", JSONArray().put("AUDIO"))
                put("speechConfig", JSONObject().put("voiceConfig",
                    JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", activeVoicePreset.liveVoiceName))))
            })
            put("systemInstruction", JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", LIVE_MULTIMODAL_SYSTEM_PROMPT + buildPersonalityContextBlock() + appsContextBlock()))))
            put("tools", JSONArray().put(JSONObject().put("functionDeclarations", buildAllFunctionDeclarations())))
            put("inputAudioTranscription", JSONObject())
            put("outputAudioTranscription", JSONObject())
        })
    }.toString()

    fun refreshExportConfig(customApiKey: String) {
        val cleanCustom = customApiKey.trim()
        var firebaseKey = ""
        var projectId = ""
        var appId = ""
        try {
            val opts = FirebaseApp.getInstance().options
            firebaseKey = opts.apiKey.orEmpty()
            projectId = opts.projectId.orEmpty()
            appId = opts.applicationId.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseApp options read warning: ${e.message}")
        }

        val effectiveKey = cleanCustom.ifBlank { firebaseKey }
        val pkgName = context.packageName
        val wsBase =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        val fullWs = if (effectiveKey.isNotBlank()) {
            "$wsBase?key=$effectiveKey"
        } else {
            "$wsBase?key=YOUR_GEMINI_LIVE_API_KEY"
        }

        val setupJson = buildSetupJson()

        val toolsJson = JSONObject().apply {
            put("functionDeclarations", buildAllFunctionDeclarations())
        }.toString(2)

        val frameSample = JSONObject().apply {
            put(
                "realtimeInput",
                JSONObject().apply {
                    put(
                        "audio",
                        JSONObject().apply {
                            put("mimeType", "audio/pcm;rate=16000")
                            put("data", "<BASE64_16KHZ_MONO_PCM_AUDIO>")
                        }
                    )
                }
            )
        }.toString(2)

        val newExport = MultimodalLiveExportConfig(
            builtInFirebaseApiKey = firebaseKey,
            customUserApiKey = cleanCustom,
            effectiveApiKey = effectiveKey,
            projectId = projectId,
            applicationId = appId,
            packageName = pkgName,
            websocketBidiEndpoint = wsBase,
            fullWebsocketUrlWithKey = fullWs,
            activeLiveModel = wsBidiModel,
            setupHandshakeJson = setupJson,
            setupPayloadJson = setupJson,
            toolsDeclarationJson = toolsJson,
            realtimeFramePayloadSample = frameSample,
            pythonLiveClientCode = ""
        )

        _state.value = _state.value.copy(exportConfig = newExport)
    }

    fun copyToClipboard(label: String, text: String): String {
        return try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            _state.value = _state.value.copy(lastCopiedLabel = label)
            "জি স্যার, '$label' ক্লিপবোর্ডে কপি করা হয়েছে!"
        } catch (e: Exception) {
            "কপি করতে সমস্যা হয়েছে: ${e.message}"
        }
    }

    fun setEngineMode(engine: LiveConnectionEngine) {
        _state.value = _state.value.copy(
            connectionEngine = engine,
            engineMode = engine,
            statusMessageBn = engine.labelBn
        )
    }

    fun updateLatestCameraFrame(bitmap: Bitmap) {
        latestCameraBitmap = bitmap
        if (_state.value.isLiveActive && _state.value.isCameraStreamEnabled) {
            val nextCam = _state.value.streamedCameraFrames + 1
            val totalFrames = nextCam + _state.value.streamedScreenFrames
            _state.value = _state.value.copy(
                streamedCameraFrames = nextCam,
                framesSentCount = totalFrames
            )
        }
    }

    fun updateLatestScreenFrame(bitmap: Bitmap) {
        latestScreenBitmap = bitmap
        if (_state.value.isLiveActive && _state.value.isScreenStreamEnabled) {
            val nextScr = _state.value.streamedScreenFrames + 1
            val totalFrames = _state.value.streamedCameraFrames + nextScr
            _state.value = _state.value.copy(
                streamedScreenFrames = nextScr,
                framesSentCount = totalFrames
            )
        }
    }

    fun startLiveSession(customApiKey: String) {
        LiveKeepAliveService.start(context)
        ExternalMicArbiter.init(context)
        ExternalMicArbiter.setGeminiLiveOwningMic(true)
        modelIndex = 0
        reconnectAttempts = 0
        setupDone = false
        refreshExportConfig(customApiKey)
        ScreenMemory.load(context)
        val screenActive = _state.value.isScreenStreamEnabled ||
            ScreenCaptureSessionBus.isPermanentlyReady()
        _state.value = _state.value.copy(
            isScreenStreamEnabled = screenActive,
            isLiveActive = true,
            isMicMuted = false,
            connectionStatusLabel = "CONNECTING • GEMINI LIVE",
            activeModelName = wsBidiModel,
            statusMessageBn = "Gemini Live কানেক্ট হচ্ছে..."
        )

        scope.launch {
            // Ask Google which models this key can use and take the most powerful live model first
            val resolved = withTimeoutOrNull(5000L) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { GeminiModelResolver.resolve(currentApiKey()) }
            }
            if (resolved != null && resolved.live.isNotEmpty()) {
                liveModelCandidates = (resolved.live + liveModelCandidates).distinct()
                modelIndex = 0
                _state.value = _state.value.copy(activeModelName = wsBidiModel)
            }
            connectDirectBidiWebSocketIfPossible()
        }
        VoiceBiometricsEngine.setOnLiveSpeakerChangedListener { _ ->
            pushSilentBiometricSpeakerUpdate(forceNow = true)
        }
        startFrameCapturePump()
        startAudioPlaybackPump()
        startRealTimeAudioRecordPump()
    }

    fun stopLiveSession(customStatusBn: String = "গ্লোবে ট্যাপ করে কথা বলুন") {
        VoiceBiometricsEngine.setOnLiveSpeakerChangedListener(null)
        LiveKeepAliveService.stop(context)
        ExternalMicArbiter.setGeminiLiveOwningMic(false)
        framePumpJob?.cancel()
        framePumpJob = null
        audioRecordPumpJob?.cancel()
        audioRecordPumpJob = null
        audioPlaybackPumpJob?.cancel()
        audioPlaybackPumpJob = null
        stopAndFlushLiveAudioTrack()
        disconnectWebSocket()
        _state.value = _state.value.copy(
            isLiveActive = false,
            isWebSocketConnected = false,
            isAgentSpeakingLive = false,
            isUserSpeakingBargeIn = false,
            liveRmsLevel = 0f,
            connectionStatusLabel = "OFFLINE • TAP GLOBE OR CALL NAME",
            liveStreamingPartialReply = "",
            statusMessageBn = customStatusBn
        )
    }

    fun toggleMicMute(): Boolean {
        val next = !_state.value.isMicMuted
        _state.value = _state.value.copy(
            isMicMuted = next,
            liveRmsLevel = if (next) 0f else _state.value.liveRmsLevel,
            statusMessageBn = if (next) "মাইক্রোফোন মিউট করা হয়েছে — গ্লোবে ট্যাপ করে আনমিউট করুন" else "শুনছি… কথা বলুন"
        )
        return next
    }

    fun setMicMuted(muted: Boolean) {
        _state.value = _state.value.copy(
            isMicMuted = muted,
            liveRmsLevel = if (muted) 0f else _state.value.liveRmsLevel,
            statusMessageBn = if (muted) "মাইক্রোফোন পজ করা হয়েছে — গ্লোবে ট্যাপ করে কথা বলুন" else "শুনছি… কথা বলুন"
        )
    }

    fun setSpeakerMuted(muted: Boolean) {
        if (_state.value.isSpeakerMuted != muted) toggleSpeakerMute()
    }

    fun toggleSpeakerMute(): Boolean {
        val next = !_state.value.isSpeakerMuted
        if (next) {
            stopAndFlushLiveAudioTrack()
        }
        _state.value = _state.value.copy(
            isSpeakerMuted = next,
            isAgentSpeakingLive = if (next) false else _state.value.isAgentSpeakingLive,
            statusMessageBn = if (next) "স্পিকার মিউট করা হয়েছে" else "স্পিকার চালু করা হয়েছে"
        )
        return next
    }

    fun toggleCameraStream(): Boolean {
        val next = !_state.value.isCameraStreamEnabled
        _state.value = _state.value.copy(
            isCameraStreamEnabled = next,
            statusMessageBn = if (next) "লাইভ ক্যামেরা ভিশন চালু হয়েছে" else "লাইভ ক্যামেরা ভিশন বন্ধ করা হয়েছে"
        )
        return next
    }

    fun enableScreenStreamNow() {
        _state.value = _state.value.copy(
            isScreenStreamEnabled = true,
            statusMessageBn = "মাল্টিমোডাল লাইভ স্ক্রিন ভিশন সচল রয়েছে — এজেন্ট প্রতি মিলিসেকেন্ডে আপনার স্ক্রিন দেখছে"
        )
        ScreenCaptureSessionBus.captureBestAvailableScreenFrame { bmp ->
            lastFrameForBrain = bmp
            updateLatestScreenFrame(bmp)
            if (_state.value.isLiveActive && _state.value.isWebSocketConnected) {
                sendRealtimeImageFrameOverWs(bmp)
            }
        }
    }

    fun disableScreenStreamNow() {
        PermanentScreenCaptureService.stopService(context)
        _state.value = _state.value.copy(
            isScreenStreamEnabled = false,
            statusMessageBn = "লাইভ স্ক্রিন শেয়ার বন্ধ করা হয়েছে"
        )
    }

    fun toggleScreenStream(): Boolean {
        val hasActiveProjection = ScreenCaptureSessionBus.state.value.hasMediaProjectionGrant &&
            ScreenCaptureSessionBus.state.value.isCapturingFrames
        val next = if (!_state.value.isScreenStreamEnabled || !hasActiveProjection) {
            true
        } else {
            false
        }
        if (next) {
            _state.value = _state.value.copy(
                isScreenStreamEnabled = true,
                statusMessageBn = "মাল্টিমোডাল লাইভ স্ক্রিন শেয়ার সচল হচ্ছে..."
            )
            if (!hasActiveProjection) {
                ScreenCaptureSessionBus.requestOneTimeScreenCapturePermission()
            }
            ScreenCaptureSessionBus.captureBestAvailableScreenFrame { bmp ->
                lastFrameForBrain = bmp
                updateLatestScreenFrame(bmp)
                if (_state.value.isLiveActive && _state.value.isWebSocketConnected) {
                    sendRealtimeImageFrameOverWs(bmp)
                }
            }
        } else {
            disableScreenStreamNow()
        }
        return next
    }

    fun toggleToolsArmed(): Boolean {
        val next = !_state.value.isRealTimeToolsArmed
        _state.value = _state.value.copy(
            isRealTimeToolsArmed = next,
            isToolsArmed = next
        )
        return next
    }

    /**
     * Barge-in (Instant Interruption):
     * Immediately halts any ongoing AI audio stream (`AudioTrack` flush + stop), clears the
     * playback queue, and switches to listening for the user's new speech.
     */
    fun triggerBargeInInterrupt() {
        stopAndFlushLiveAudioTrack()
        _state.value = _state.value.copy(
            isAgentSpeakingLive = false,
            isUserSpeakingBargeIn = true,
            liveRmsLevel = 0.15f,
            bargeInInterruptCount = _state.value.bargeInInterruptCount + 1,
            liveStreamingPartialReply = "",
            statusMessageBn = "শুনছি… বলুন স্যার"
        )
        onBargeInInterruptRequested()
    }

    fun notifyAgentSpeechState(isSpeaking: Boolean) {
        if (_state.value.isAgentSpeakingLive != isSpeaking) {
            _state.value = _state.value.copy(
                isAgentSpeakingLive = isSpeaking,
                isUserSpeakingBargeIn = if (isSpeaking) false else _state.value.isUserSpeakingBargeIn
            )
        }
    }

    fun recordLiveToolExecution(summaryBn: String) {
        _state.value = _state.value.copy(
            executedLiveActionsCount = _state.value.executedLiveActionsCount + 1,
            lastLiveToolSummary = summaryBn,
            lastToolExecuted = summaryBn
        )
    }

    /**
     * Dedicated non-blocking 24kHz PCM playback pump so OkHttp's WebSocket reader thread
     * never blocks inside `AudioTrack.write()` and can process `interrupted` events in < 1ms.
     */
    private fun startAudioPlaybackPump() {
        audioPlaybackPumpJob?.cancel()
        audioPlaybackPumpJob = scope.launch {
            while (isActive && _state.value.isLiveActive) {
                val chunk = pcmPlaybackQueue.poll()
                if (chunk == null) {
                    if (_state.value.isAgentSpeakingLive &&
                        System.currentTimeMillis() - lastAudioChunkPlayedAtMs > 280L
                    ) {
                        _state.value = _state.value.copy(
                            isAgentSpeakingLive = false,
                            liveRmsLevel = 0.06f
                        )
                    }
                    delay(12L)
                    continue
                }

                if (_state.value.isSpeakerMuted) {
                    pcmPlaybackQueue.clear()
                    continue
                }

                val nowMs = System.currentTimeMillis()
                if (!_state.value.isAgentSpeakingLive || nowMs - lastRmsUiUpdateAtMs >= 160L) {
                    lastRmsUiUpdateAtMs = nowMs
                    val outRms = computePcm16LeRmsNormalized(chunk)
                    val clampedOutRms = outRms.coerceIn(0.18f, 0.98f)
                    _state.value = _state.value.copy(
                        isAgentSpeakingLive = true,
                        isUserSpeakingBargeIn = false,
                        liveRmsLevel = clampedOutRms
                    )
                    FloatingAvatarOverlayBus.updateVoiceWaveState(
                        speaking = true,
                        listening = false,
                        rms = clampedOutRms
                    )
                }

                try {
                    val track = ensureAudioTrackInitialized()
                    if (track != null) {
                        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                            routeAudioToMainLoudspeaker(track)
                            track.play()
                        }
                        val processedChunk = UnifiedAudioRouterBus.processOutputPcm24kHz(chunk)
                        track.write(processedChunk, 0, processedChunk.size)
                        lastAudioChunkPlayedAtMs = System.currentTimeMillis()
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "AudioTrack write warning: ${e.message}")
                }
            }
        }
    }

    private fun computePcm16LeRmsNormalized(pcmBytes: ByteArray): Float {
        val sampleCount = pcmBytes.size / 2
        if (sampleCount <= 0) return 0.2f
        var sumSq = 0.0
        var i = 0
        val step = 4 // sample every 4th short for fast calculation
        var counted = 0
        while (i + 1 < pcmBytes.size) {
            val lo = pcmBytes[i].toInt() and 0xFF
            val hi = pcmBytes[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toDouble()
            sumSq += sample * sample
            counted++
            i += 2 * step
        }
        if (counted == 0) return 0.2f
        val rms = sqrt(sumSq / counted)
        return (rms / 6500.0).toFloat().coerceIn(0.12f, 1.0f)
    }

    @SuppressLint("MissingPermission")
    private fun startRealTimeAudioRecordPump() {
        audioRecordPumpJob?.cancel()
        audioRecordPumpJob = scope.launch {
            var tick = 0
            while (isActive && _state.value.isLiveActive) {
                tick++
                val extMicState = ExternalMicArbiter.state.value
                if (extMicState.isExternalMicBusy) {
                    val yieldMsg = extMicState.busyReasonBn
                        .ifBlank { "অন্য জায়গায় মাইক ব্যবহৃত হচ্ছে — কাজ শেষ হলেই অটো সক্রিয় হবে" }
                    if (_state.value.statusMessageBn != yieldMsg) {
                        _state.value = _state.value.copy(
                            statusMessageBn = yieldMsg,
                            liveRmsLevel = 0f
                        )
                    }
                    delay(250L)
                    continue
                }

                val ready = _state.value.isWebSocketConnected && setupDone && !_state.value.isMicMuted
                val hasMicPerm = ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (!ready || !hasMicPerm) {
                    delay(180L)
                    continue
                }

                val sampleRate = 16000
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(3200)
                val recorder = try {
                    AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                } catch (e: Exception) {
                    delay(450L)
                    continue
                }
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    try { recorder.release() } catch (_: Exception) {}
                    delay(450L)
                    continue
                }

                val sessionId = recorder.audioSessionId
                ExternalMicArbiter.registerOwnLiveAudioSession(sessionId)
                UnifiedAudioRouterBus.attachAndRouteAudioRecord(recorder)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    runCatching {
                        recorder.setPreferredMicrophoneDirection(
                            android.media.MicrophoneDirection.MIC_DIRECTION_TOWARDS_USER
                        )
                        recorder.setPreferredMicrophoneFieldDimension(0.15f)
                    }
                }

                var aec: android.media.audiofx.AcousticEchoCanceler? = null
                var ns: android.media.audiofx.NoiseSuppressor? = null
                var agc: android.media.audiofx.AutomaticGainControl? = null
                try {
                    if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                        aec = android.media.audiofx.AcousticEchoCanceler.create(sessionId)?.also { it.enabled = true }
                    }
                    if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                        ns = android.media.audiofx.NoiseSuppressor.create(sessionId)?.also { it.enabled = true }
                    }
                    if (android.media.audiofx.AutomaticGainControl.isAvailable()) {
                        agc = android.media.audiofx.AutomaticGainControl.create(sessionId)?.also {
                            // Disable AGC boost when background noise cancellation is ON so distant voices aren't amplified
                            it.enabled = !AgentAbilitySwitchesBus.state.value.ignoreBackgroundAudio
                        }
                    }
                } catch (_: Exception) {}
                val aecActive = aec?.enabled == true

                val buf = ShortArray(800) // 50ms @16kHz
                var loudFrames = 0
                var mediaCheckCounter = 0
                var mediaPlayingNow = false
                var prevRawSample = 0.0
                var prevDcOut = 0.0
                var ambientNoiseFloorRms = 140.0
                var nearFieldVoiceHoldFrames = 0
                var smoothedGain = 1.35
                try {
                    recorder.startRecording()
                    if (_state.value.statusMessageBn.contains("অন্য")) {
                        _state.value = _state.value.copy(statusMessageBn = "শুনছি… কথা বলুন")
                    }
                    while (isActive && _state.value.isLiveActive && _state.value.isWebSocketConnected &&
                        setupDone && !_state.value.isMicMuted && !ExternalMicArbiter.state.value.isExternalMicBusy
                    ) {
                        val n = recorder.read(buf, 0, buf.size)
                        if (n <= 0) {
                            delay(10L)
                            continue
                        }
                        val noiseCancelLock = AgentAbilitySwitchesBus.state.value.ignoreBackgroundAudio
                        if (mediaCheckCounter++ % 20 == 0) {
                            mediaPlayingNow = AgentAbilitySwitchesBus.isDeviceMediaPlaying(context)
                            runCatching {
                                agc?.enabled = true
                            }
                        }
                        val ignoreBgMedia = noiseCancelLock && mediaPlayingNow

                        var rawSumSq = 0.0
                        for (i in 0 until n) {
                            val v = buf[i].toDouble()
                            rawSumSq += v * v
                        }
                        val rawRms = sqrt(rawSumSq / n)

                        // Track adaptive room noise floor smoothly without rising onto user speech
                        if (rawRms < ambientNoiseFloorRms * 1.35) {
                            ambientNoiseFloorRms = (ambientNoiseFloorRms * 0.94 + rawRms * 0.06).coerceIn(70.0, 320.0)
                        } else {
                            ambientNoiseFloorRms = (ambientNoiseFloorRms * 0.995 + rawRms * 0.005).coerceIn(70.0, 320.0)
                        }

                        // Natural Speech-Preserving Voice Activity Detector:
                        // Opens immediately on soft speech onset (consonants/vowels) and holds open for 22 frames (~1.1s)
                        // so syllables, word endings, and pauses between words are NEVER chopped off!
                        val nearFieldGateRms = when {
                            ignoreBgMedia -> 480.0
                            noiseCancelLock -> (ambientNoiseFloorRms * 1.55).coerceIn(160.0, 340.0)
                            else -> 20.0
                        }
                        if (rawRms >= nearFieldGateRms) {
                            nearFieldVoiceHoldFrames = 22 // ~1.1 seconds hold for natural full-sentence flow
                        } else if (nearFieldVoiceHoldFrames > 0) {
                            nearFieldVoiceHoldFrames--
                        }

                        val userBoost = (micSensitivityBoost.coerceIn(1.0f, 4.0f) * 0.68f).coerceIn(1.05f, 2.35f).toDouble()
                        val targetGain = when {
                            noiseCancelLock && nearFieldVoiceHoldFrames == 0 -> 0.24 // Smooth quiet-room attenuation (never 0.015 dead-chop!)
                            ignoreBgMedia -> (userBoost * 0.85).coerceIn(0.85, 1.85)
                            rawRms in 80.0..1400.0 -> (userBoost * 1.18).coerceIn(1.20, 2.45)
                            rawRms > 3800.0 -> (userBoost * 0.88).coerceIn(1.0, 1.75)
                            else -> userBoost
                        }
                        // Exponential smoothing prevents sudden gain jumps that distort speech formants
                        smoothedGain = smoothedGain * 0.62 + targetGain * 0.38

                        var boostedSumSq = 0.0
                        val bb = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                        for (i in 0 until n) {
                            val x = buf[i].toDouble()
                            // Gentle DC-blocker (0.992) removes <20Hz offset while preserving 100% of human vocal warmth (85Hz-7500Hz)
                            val dcClean = 0.992 * (prevDcOut + x - prevRawSample)
                            // Subtle 0.08 presence lift keeps Bengali/English consonants (ক, ত, প, স, শ, চ) crisp without metallic harshness
                            val naturalVocalSample = dcClean + 0.08 * (x - prevRawSample)
                            prevRawSample = x
                            prevDcOut = dcClean

                            val scaled = naturalVocalSample * smoothedGain
                            // Smooth soft-knee limiter above 24000 so loud words never clip
                            val limited = when {
                                scaled > 24000.0 -> 24000.0 + (scaled - 24000.0) * 0.28
                                scaled < -24000.0 -> -24000.0 + (scaled + 24000.0) * 0.28
                                else -> scaled
                            }
                            val amplified = limited.toInt().coerceIn(-32760, 32760).toShort()
                            val d = amplified.toDouble()
                            boostedSumSq += d * d
                            bb.putShort(amplified)
                        }

                        val rms = sqrt(boostedSumSq / n)
                        val nowMs = System.currentTimeMillis()
                        if (!_state.value.isAgentSpeakingLive && nowMs - lastRmsUiUpdateAtMs >= 160L) {
                            lastRmsUiUpdateAtMs = nowMs
                            val normMicRms = (rms / 2400.0).toFloat().coerceIn(0.06f, 1.0f)
                            _state.value = _state.value.copy(liveRmsLevel = normMicRms)
                            FloatingAvatarOverlayBus.updateVoiceWaveState(
                                speaking = false,
                                listening = _state.value.isLiveActive,
                                rms = normMicRms
                            )
                        }

                        // Instant Gemini Assistant-style local barge-in when user speaks while agent is talking
                        val baseBargeThreshold = when {
                            UnifiedAudioRouterBus.isHeadsetCurrentlyActive() -> 920.0
                            aecActive -> 1480.0
                            else -> 3400.0
                        }
                        val bargeThreshold = if (ignoreBgMedia) baseBargeThreshold + 2100.0 else baseBargeThreshold
                        if (_state.value.isAgentSpeakingLive && rms > bargeThreshold) {
                            loudFrames++
                            if (loudFrames >= 2) {
                                loudFrames = 0
                                localBargeIn()
                            }
                        } else {
                            loudFrames = 0
                        }

                        val pcmFrameBytes = bb.array()
                        VoiceBiometricsEngine.processIncoming16kHzPcmFrame(
                            context = context,
                            pcm16LeBytes = pcmFrameBytes,
                            isAgentCurrentlySpeaking = _state.value.isAgentSpeakingLive
                        )
                        sendRealtimeAudioChunkOverWs(pcmFrameBytes)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Mic stream paused: ${e.message}")
                } finally {
                    ExternalMicArbiter.unregisterOwnLiveAudioSession(sessionId)
                    UnifiedAudioRouterBus.attachAndRouteAudioRecord(null)
                    try { recorder.stop() } catch (_: Exception) {}
                    try { recorder.release() } catch (_: Exception) {}
                    try { aec?.release() } catch (_: Exception) {}
                    try { ns?.release() } catch (_: Exception) {}
                    try { agc?.release() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun localBargeIn() {
        stopAndFlushLiveAudioTrack()
        _state.value = _state.value.copy(
            isAgentSpeakingLive = false,
            isUserSpeakingBargeIn = true,
            bargeInInterruptCount = _state.value.bargeInInterruptCount + 1
        )
        onBargeInInterruptRequested()
    }

    private fun startFrameCapturePump() {
        framePumpJob?.cancel()
        framePumpJob = scope.launch {
            while (isActive && _state.value.isLiveActive) {
                if (_state.value.isScreenStreamEnabled) {
                    // Refresh UI tree snapshot (debounced inside CubeAccessibilityService) and stream real frames smoothly
                    try {
                        AccessibilityAutomationBus.serviceInstance?.refreshSnapshotNow(force = false)
                    } catch (_: Exception) {}

                    ScreenCaptureSessionBus.captureBestAvailableScreenFrame { bmp ->
                        lastFrameForBrain = bmp
                        updateLatestScreenFrame(bmp)
                        if (_state.value.isWebSocketConnected && setupDone) {
                            val sig = frameSignature(bmp)
                            val now = System.currentTimeMillis()
                            val prev = lastSentSig
                            val changed = prev == null || sigDiff(prev, sig) > 2
                            if (changed || now - lastSentAt > 650L) {
                                lastSentSig = sig
                                lastSentAt = now
                                sendRealtimeImageFrameOverWs(bmp)
                            }
                        }
                    }
                }
                if (_state.value.isCameraStreamEnabled && _state.value.isWebSocketConnected) {
                    latestCameraBitmap?.let { camBmp -> sendRealtimeImageFrameOverWs(camBmp) }
                }
                delay(320L)
            }
        }
    }

    private fun frameSignature(bmp: Bitmap): IntArray {
        val t = Bitmap.createScaledBitmap(bmp, 12, 12, false)
        val out = IntArray(144)
        for (y in 0 until 12) for (x in 0 until 12) {
            val c = t.getPixel(x, y)
            out[y * 12 + x] = ((c shr 16 and 0xFF) + (c shr 8 and 0xFF) + (c and 0xFF)) / 3
        }
        if (t !== bmp) t.recycle()
        return out
    }

    private fun sigDiff(a: IntArray, b: IntArray): Int {
        var sum = 0L
        for (i in a.indices) sum += kotlin.math.abs(a[i] - b[i])
        return (sum / a.size).toInt()
    }

    /** After every action: push 3 fresh real screen frames right away at millisecond speed so Gemini verifies the outcome. */
    private fun forceFrameBurst() {
        if (!_state.value.isScreenStreamEnabled) {
            return
        }
        scope.launch {
            repeat(3) {
                if (!_state.value.isScreenStreamEnabled) {
                    return@launch
                }
                try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        AccessibilityAutomationBus.serviceInstance?.refreshSnapshotNow()
                    }
                } catch (_: Exception) {}
                ScreenCaptureSessionBus.captureBestAvailableScreenFrame { bmp ->
                    lastFrameForBrain = bmp
                    updateLatestScreenFrame(bmp)
                    lastSentSig = frameSignature(bmp)
                    lastSentAt = System.currentTimeMillis()
                    if (_state.value.isWebSocketConnected && setupDone) {
                        sendRealtimeImageFrameOverWs(bmp)
                    }
                }
                delay(180L)
            }
        }
    }

    private fun connectDirectBidiWebSocketIfPossible() {
        val url = _state.value.exportConfig.fullWebsocketUrlWithKey
        if (url.isBlank() || url.endsWith("YOUR_GEMINI_LIVE_API_KEY")) {
            _state.value = _state.value.copy(
                statusMessageBn = "উপরে চাবি (Key) আইকনে ট্যাপ করে আপনার Gemini API Key দিন"
            )
            onLiveSpokenChunkOrReply("স্যার, উপরে বাম পাশের চাবি আইকনে ট্যাপ করে আপনার Gemini API Key দিন।", false)
            return
        }
        scope.launch {
            disconnectWebSocket()
            setupDone = false
            val request = Request.Builder().url(url).build()
            activeWebSocket = okHttpClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    activeWebSocket = webSocket
                    _state.value = _state.value.copy(
                        isWebSocketConnected = true,
                        connectionStatusLabel = "CONNECTING • $wsBidiModel",
                        activeModelName = wsBidiModel
                    )
                    webSocket.send(buildSetupJson())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (text.isNotBlank()) handleIncomingWebSocketJson(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    val t = try { bytes.utf8() } catch (_: Exception) { "" }
                    if (t.trimStart().startsWith("{")) handleIncomingWebSocketJson(t)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    handleSocketDown(webSocket, "${t.message ?: "network error"}")
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    try { webSocket.close(code, reason) } catch (_: Exception) {}
                    handleSocketDown(webSocket, "$code $reason")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    handleSocketDown(webSocket, "$code $reason")
                }
            })
        }
    }

    private fun handleSocketDown(ws: WebSocket, reason: String) {
        if (ws !== activeWebSocket) return
        val wasSetup = setupDone
        setupDone = false
        activeWebSocket = null
        _state.value = _state.value.copy(
            isWebSocketConnected = false,
            isAgentSpeakingLive = false,
            liveRmsLevel = 0f
        )
        stopAndFlushLiveAudioTrack()
        FloatingAvatarOverlayBus.updateSpeakingPulse(false)
        if (!_state.value.isLiveActive) return
        Log.w(TAG, "Live socket down (setup=$wasSetup): $reason")
        AgentAbilitySwitchesBus.logCrashOrFailureReport(context, "LiveWebSocket", "setup=$wasSetup, reason=$reason")
        scope.launch {
            if (!wasSetup && modelIndex < liveModelCandidates.size - 1) {
                modelIndex++
            } else if (reconnectAttempts >= 6) {
                val errMsg = "লাইভ সংযোগ হয়নি: ${reason.take(65)} (API Key / ইন্টারনেট চেক করুন)"
                _state.value = _state.value.copy(statusMessageBn = errMsg)
                onLiveSpokenChunkOrReply(errMsg, false)
                return@launch
            } else {
                reconnectAttempts++
            }
            _state.value = _state.value.copy(statusMessageBn = "পুনরায় সংযোগ হচ্ছে…")
            delay(700L)
            if (_state.value.isLiveActive && activeWebSocket == null) {
                connectDirectBidiWebSocketIfPossible()
            }
        }
    }

    private fun handleIncomingWebSocketJson(rawJson: String) {
        try {
            val root = JSONObject(rawJson)

            if (root.has("setupComplete")) {
                setupDone = true
                reconnectAttempts = 0
                _state.value = _state.value.copy(
                    connectionStatusLabel = "LIVE • ${wsBidiModel.removePrefix("models/")}",
                    statusMessageBn = "শুনছি… সরাসরি কথা বলুন"
                )
                pendingTextTurn?.let { queuedText ->
                    pendingTextTurn = null
                    sendClientContentTurnOverWs(queuedText)
                }
                return
            }
            val isVoiceMatchEnrolling = VoiceBiometricsEngine.state.value.isEnrolling

            root.optJSONObject("toolCall")?.let {
                if (!isVoiceMatchEnrolling) {
                    handleToolCall(it)
                }
                return
            }
            if (root.has("goAway")) {
                activeWebSocket?.let { handleSocketDown(it, "goAway") }
                return
            }

            val sc = root.optJSONObject("serverContent") ?: return

            if (sc.optBoolean("interrupted", false)) {
                stopAndFlushLiveAudioTrack()
                modelTurnBuf.setLength(0)
                _state.value = _state.value.copy(
                    isAgentSpeakingLive = false,
                    isUserSpeakingBargeIn = true,
                    liveRmsLevel = 0.12f,
                    bargeInInterruptCount = _state.value.bargeInInterruptCount + 1,
                    statusMessageBn = "শুনছি… বলুন স্যার"
                )
                onBargeInInterruptRequested()
                return
            }

            sc.optJSONObject("inputTranscription")?.optString("text", "")?.takeIf { it.isNotBlank() }?.let { chunk ->
                val isFirstChunkOfTurn = userTurnBuf.length == 0
                userTurnBuf.append(chunk)
                if (!isVoiceMatchEnrolling && isFirstChunkOfTurn && _state.value.isWebSocketConnected && setupDone) {
                    pushLiveScreenGroundContextOnVoiceStart()
                }
                val fullUserText = userTurnBuf.toString().trim()
                VoiceBiometricsEngine.onUserTranscriptReceived(context, fullUserText)
                if (!isVoiceMatchEnrolling) {
                    onUserTranscript(fullUserText)
                    checkIfUserAskedForScreenShare(fullUserText)
                    checkIfUserAskedForPowerOff(fullUserText)
                }
            }
            sc.optJSONObject("outputTranscription")?.optString("text", "")?.takeIf { it.isNotBlank() }?.let { chunk ->
                if (!isVoiceMatchEnrolling) {
                    modelTurnBuf.append(chunk)
                    val fullModelText = modelTurnBuf.toString().trim()
                    _state.value = _state.value.copy(liveStreamingPartialReply = fullModelText)
                    onLiveSpokenChunkOrReply(fullModelText, false)
                }
            }

            val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
            if (parts != null && !isVoiceMatchEnrolling) {
                for (i in 0 until parts.length()) {
                    val partObj = parts.optJSONObject(i) ?: continue
                    val partText = partObj.optString("text", "").trim()
                    if (partText.isNotBlank() && !partObj.optBoolean("thought", false)) {
                        if (modelTurnBuf.isEmpty()) {
                            modelTurnBuf.append(partText)
                            _state.value = _state.value.copy(liveStreamingPartialReply = partText)
                            onLiveSpokenChunkOrReply(partText, false)
                        }
                    }
                    val inline = partObj.optJSONObject("inlineData")
                    if (inline != null) {
                        val b64 = inline.optString("data", "")
                        if (inline.optString("mimeType", "").startsWith("audio/pcm") && b64.isNotBlank()) {
                            receivedAudioInTurn = true
                            enqueuePcm24kHzAudioChunk(b64)
                        }
                    }
                }
            } else if (isVoiceMatchEnrolling) {
                stopAndFlushLiveAudioTrack()
            }

            if (sc.optBoolean("turnComplete", false)) {
                val finalUser = userTurnBuf.toString().trim()
                val finalModel = modelTurnBuf.toString().trim()
                val hadPcmAudio = receivedAudioInTurn
                val hadToolCall = toolCalledInCurrentTurn
                receivedAudioInTurn = false
                toolCalledInCurrentTurn = false
                userTurnBuf.setLength(0)
                modelTurnBuf.setLength(0)
                if (finalUser.isNotBlank()) {
                    VoiceBiometricsEngine.onUserTranscriptReceived(context, finalUser)
                    if (!isVoiceMatchEnrolling) {
                        onUserTurnCompleteForMemory?.invoke(finalUser, finalModel)
                    }
                }
                if (!isVoiceMatchEnrolling && finalModel.isNotBlank()) {
                    if (!hadPcmAudio && !_state.value.isSpeakerMuted) {
                        onLiveSpokenChunkOrReply(finalModel, true)
                    }
                    // Only run fallback tag parser if no toolCall already executed in this turn (or if explicit tag/code block is present)
                    if (!hadToolCall || finalModel.contains("[[ACTION:") || finalModel.contains("```")) {
                        onExecuteLiveActionTag(finalUser, finalModel)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "WS JSON parse warning: ${e.message}")
        }
    }

    @Volatile
    private var receivedAudioInTurn = false

    @Volatile
    private var toolCalledInCurrentTurn = false

    private fun checkIfUserAskedForScreenShare(transcript: String) {
        val lower = transcript.lowercase()
        val asksScreenShareOn = (lower.contains("স্ক্রিন শেয়ার") ||
            lower.contains("সক্রিন সেয়ার") ||
            lower.contains("সক্রিন শেয়ার") ||
            lower.contains("screen share")) &&
            (lower.contains("অন") || lower.contains("চালু") || lower.contains("একটিভ") || lower.contains("on") || lower.contains("start"))
        if (asksScreenShareOn && !_state.value.isScreenStreamEnabled) {
            if (ScreenCaptureSessionBus.state.value.hasMediaProjectionGrant) {
                enableScreenStreamNow()
            } else {
                ScreenCaptureSessionBus.requestOneTimeScreenCapturePermission()
            }
        }
    }

    private fun checkIfUserAskedForPowerOff(transcript: String) {
        val lower = transcript.lowercase().trim()
        val isExplicitPowerOff = lower.contains("অফ হয়ে যা") ||
            lower.contains("অফ হয়ে যা") ||
            lower.contains("অফ হও") ||
            lower.contains("বন্ধ হয়ে যা") ||
            lower.contains("বন্ধ হয়ে যা") ||
            lower.contains("বন্ধ হও") ||
            lower.contains("একদম বন্ধ") ||
            lower.contains("একদম অফ") ||
            lower.contains("নিজেকে অফ কর") ||
            lower.contains("নিজেকে বন্ধ কর") ||
            lower.contains("তুমি এখন অফ হও") ||
            lower.contains("তুমি বন্ধ হয়ে যাও") ||
            lower.contains("তুমি বন্ধ হয়ে যাও") ||
            lower.contains("turn yourself off") ||
            lower.contains("turn off completely") ||
            lower.contains("shut down completely") ||
            lower == "অফ" ||
            lower == "বন্ধ" ||
            lower == "turn off"
        if (isExplicitPowerOff) {
            AccessibilityAutomationBus.cancelAllPendingMacros()
            stopAndFlushLiveAudioTrack()
            scope.launch {
                try {
                    namedToolHandler?.invoke(
                        "power_off_self",
                        JSONObject().put("farewell_message", "জি স্যার, আমি এখন সম্পূর্ণ অফ হয়ে যাচ্ছি।")
                    )
                } catch (_: Exception) {}
            }
        }
    }

    /** Gemini asked to run a phone action -> execute it on-device and send the result back. */
    private fun handleToolCall(tc: JSONObject) {
        val calls = tc.optJSONArray("functionCalls") ?: return
        toolCalledInCurrentTurn = true
        scope.launch {
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val c = calls.optJSONObject(i) ?: continue
                val args = c.optJSONObject("args") ?: JSONObject()
                val toolName = c.optString("name")
                val tag = "[[ACTION:${args.optString("action").uppercase()}|${args.optString("target")}|${args.optString("extra")}]]"
                val timeoutMs = when {
                    toolName == "run_jarvis_agent" || toolName == "autonomous_agent" -> 95_000L
                    toolName == "autonomous_screen_agent" || toolName == "prepare_and_highlight" -> 75_000L
                    toolName == "phone_action" && (
                        args.optString("action").contains("WHATSAPP", ignoreCase = true) ||
                            args.optString("action").contains("TELEGRAM", ignoreCase = true) ||
                            args.optString("action").contains("MESSAGE", ignoreCase = true)
                        ) -> 75_000L
                    else -> 25_000L
                }
                val result = try {
                    withTimeout(timeoutMs) {
                        if (toolName == "phone_action") toolCallHandler?.invoke(tag) ?: "no handler"
                        else namedToolHandler?.invoke(toolName, args) ?: "no handler"
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AgentAbilitySwitchesBus.logCrashOrFailureReport(context, "ToolCall:$toolName", e.message ?: "error")
                    "error: ${e.message}"
                }
                recordLiveToolExecution("${c.optString("name")} ${args.optString("action")}: ${result.take(60)}")
                responses.put(JSONObject().apply {
                    put("id", c.optString("id"))
                    put("name", c.optString("name"))
                    put("response", JSONObject().put("result", result.take(1500)))
                })
            }
            forceFrameBurst()
            try {
                activeWebSocket?.send(JSONObject().put("toolResponse",
                    JSONObject().put("functionResponses", responses)).toString())
            } catch (_: Exception) {}
        }
    }

    private fun enqueuePcm24kHzAudioChunk(base64Pcm: String) {
        if (_state.value.isSpeakerMuted) return
        try {
            val pcmBytes = Base64.decode(base64Pcm, Base64.DEFAULT)
            if (pcmBytes.isNotEmpty()) {
                lastAudioChunkPlayedAtMs = System.currentTimeMillis()
                totalStreamedAudioPackets++
                if (!_state.value.isAgentSpeakingLive || totalStreamedAudioPackets % 8 == 0) {
                    _state.value = _state.value.copy(
                        isAgentSpeakingLive = true,
                        isUserSpeakingBargeIn = false,
                        streamedAudioPackets = totalStreamedAudioPackets
                    )
                }
                pcmPlaybackQueue.offer(pcmBytes)
            }
        } catch (e: Exception) {
            Log.w(TAG, "PCM decode skip: ${e.message}")
        }
    }

    private fun routeAudioToMainLoudspeaker(track: AudioTrack?) {
        UnifiedAudioRouterBus.attachAndRouteAudioTrack(track)
    }

    private fun ensureAudioTrackInitialized(): AudioTrack? {
        synchronized(audioTrackLock) {
            var track = liveOutputAudioTrack
            if (track == null || track.state != AudioTrack.STATE_INITIALIZED) {
                val sampleRate = 24000
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4800)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                try {
                    track.setVolume(AudioTrack.getMaxVolume())
                } catch (_: Exception) {
                }
                routeAudioToMainLoudspeaker(track)
                liveOutputAudioTrack = track
            }
            return track
        }
    }

    fun stopAndFlushLiveAudioTrack() {
        pcmPlaybackQueue.clear()
        synchronized(audioTrackLock) {
            val track = liveOutputAudioTrack ?: return
            try {
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.pause()
                    track.flush()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun sendRealtimeAudioChunkOverWs(pcm16kBytes: ByteArray) {
        val ws = activeWebSocket ?: return
        if (!setupDone || pcm16kBytes.isEmpty()) return
        try {
            val b64 = Base64.encodeToString(pcm16kBytes, Base64.NO_WRAP)
            ws.send(JSONObject().put("realtimeInput", JSONObject().put("audio",
                JSONObject().put("mimeType", "audio/pcm;rate=16000").put("data", b64))).toString())
        } catch (_: Exception) {
        }
    }

    private fun sendRealtimeImageFrameOverWs(bitmap: Bitmap) {
        val ws = activeWebSocket ?: return
        if (!setupDone) return
        try {
            val b64 = encodeBitmapToBase64Jpeg(bitmap)
            ws.send(JSONObject().put("realtimeInput", JSONObject().put("video",
                JSONObject().put("mimeType", "image/jpeg").put("data", b64))).toString())
            _state.value = _state.value.copy(framesSentCount = _state.value.framesSentCount + 1)
        } catch (_: Exception) {
        }
    }

    private fun sendClientContentTurnOverWs(textPayload: String) {
        val ws = activeWebSocket ?: return
        if (!setupDone) return
        try {
            if (_state.value.isScreenStreamEnabled) {
                ScreenCaptureSessionBus.captureBestAvailableScreenFrame { bmp ->
                    latestScreenBitmap = bmp
                    sendRealtimeImageFrameOverWs(bmp)
                }
            }
            if (_state.value.isCameraStreamEnabled) {
                latestCameraBitmap?.let { sendRealtimeImageFrameOverWs(it) }
            }
            val clientTurn = JSONObject().apply {
                put(
                    "clientContent",
                    JSONObject().apply {
                        put(
                            "turns",
                            JSONArray().put(
                                JSONObject().apply {
                                    put("role", "user")
                                    put(
                                        "parts",
                                        JSONArray().put(
                                            JSONObject().put("text", textPayload)
                                        )
                                    )
                                }
                            )
                        )
                        put("turnComplete", true)
                    }
                )
            }
            ws.send(clientTurn.toString())
        } catch (e: Exception) {
            Log.w(TAG, "WS clientContent send warning: ${e.message}")
        }
    }

    /**
     * Captures and sends a fresh screen bitmap immediately over WebSocket & updates the brain buffer.
     */
    fun pushFreshScreenFrameNow() {
        try {
            if (_state.value.isScreenStreamEnabled || ScreenCaptureSessionBus.isPermanentlyReady()) {
                ScreenCaptureSessionBus.captureBestAvailableScreenFrame { bmp ->
                    lastFrameForBrain = bmp
                    updateLatestScreenFrame(bmp)
                    if (_state.value.isWebSocketConnected && setupDone) {
                        sendRealtimeImageFrameOverWs(bmp)
                    }
                }
            }
        } catch (_: Exception) {}
    }

    @Volatile
    private var lastBiometricPushedSig: String = ""

    @Volatile
    private var lastBiometricPushedAtMs: Long = 0L

    /**
     * Silently pushes the real-time speaker identity, gender (Male/Female/Child), polite Bangla addressing rule,
     * and anti-spoofing status to Gemini Live whenever a speaker switches or begins a new utterance.
     */
    private fun pushSilentBiometricSpeakerUpdate(forceNow: Boolean = false) {
        val ws = activeWebSocket ?: return
        if (!setupDone) return
        val now = System.currentTimeMillis()
        val bioDirective = VoiceBiometricsEngine.buildLiveTurnSpeakerDirective()
        if (!forceNow && bioDirective == lastBiometricPushedSig && now - lastBiometricPushedAtMs < 3500L) return
        if (now - lastBiometricPushedAtMs < 450L) return
        lastBiometricPushedSig = bioDirective
        lastBiometricPushedAtMs = now
        try {
            val silentBioObj = JSONObject().apply {
                put(
                    "clientContent",
                    JSONObject().apply {
                        put(
                            "turns",
                            JSONArray().put(
                                JSONObject().apply {
                                    put("role", "user")
                                    put("parts", JSONArray().put(JSONObject().put("text", bioDirective)))
                                }
                            )
                        )
                        put("turnComplete", false)
                    }
                )
            }
            ws.send(silentBioObj.toString())
        } catch (_: Exception) {}
    }

    /**
     * Pushes a fresh screenshot + real-time biometric speaker directive + lightweight Accessibility UI context
     * the moment the user starts speaking so Gemini Live knows BOTH who is speaking and what is on screen.
     */
    private fun pushLiveScreenGroundContextOnVoiceStart() {
        val ws = activeWebSocket ?: return
        if (!setupDone) return

        // Always inject real-time biometric speaker & addressing directive on EVERY new voice utterance!
        pushSilentBiometricSpeakerUpdate(forceNow = true)

        val now = System.currentTimeMillis()
        if (now - lastScreenContextPushedAtMs < 1500L) return
        lastScreenContextPushedAtMs = now

        scope.launch {
            try {
                AccessibilityAutomationBus.serviceInstance?.refreshSnapshotNow(force = false)
            } catch (_: Exception) {}

            pushFreshScreenFrameNow()

            // On gemini-3.8-live, silent clientContent(turnComplete=false) injects grounded UI metadata without interrupting.
            if (!wsBidiModel.contains("3.8")) return@launch
            try {
                val obs = AccessibilityAutomationBus.serviceInstance?.captureRichScreenObservation()
                val pkg = obs?.packageName?.ifBlank { ScreenMemory.currentPkg } ?: ScreenMemory.currentPkg
                if (pkg.isBlank() || pkg == "android") return@launch
                val guide = AppKnowledgeRegistry.guideForPackage(pkg).take(220)
                val headerNodes = obs?.nodes
                    ?.filter { it.zone == "HEADER" && it.bestLabel.isNotBlank() }
                    ?.map { it.bestLabel.take(40) }
                    ?.distinct()
                    ?.take(6)
                    ?.joinToString(" | ")
                    .orEmpty()
                val bodyPreview = obs?.nodes
                    ?.filter { it.zone == "BODY" && it.bestLabel.isNotBlank() }
                    ?.map { it.bestLabel.take(35) }
                    ?.distinct()
                    ?.take(8)
                    ?.joinToString(" | ")
                    .orEmpty()
                val sig = "$pkg|$headerNodes|$bodyPreview"
                if (sig == lastScreenContextSig) return@launch
                lastScreenContextSig = sig

                val contextNote = buildString {
                    append("[LIVE_SCREEN_CONTEXT — SILENT GROUNDING ONLY, DO NOT SPEAK UNTIL USER FINISHES SPEAKING] ")
                    append("ForegroundApp=").append(pkg)
                    if (!obs?.windowTitle.isNullOrBlank()) append(" Window=").append(obs?.windowTitle?.take(50))
                    if (headerNodes.isNotBlank()) append(" | Header=[").append(headerNodes).append("]")
                    if (bodyPreview.isNotBlank()) append(" | VisibleText=[").append(bodyPreview).append("]")
                    append(" | LearnedAppGuide=").append(guide)
                }
                val silentObj = JSONObject().apply {
                    put(
                        "clientContent",
                        JSONObject().apply {
                            put(
                                "turns",
                                JSONArray().put(
                                    JSONObject().apply {
                                        put("role", "user")
                                        put("parts", JSONArray().put(JSONObject().put("text", contextNote)))
                                    }
                                )
                            )
                            put("turnComplete", false)
                        }
                    )
                }
                ws.send(silentObj.toString())
            } catch (_: Exception) {}
        }
    }

    /**
     * Sends a typed or UI-triggered prompt directly through the single Gemini Live WebSocket.
     */
    fun sendLiveMultimodalTurn(
        userUtterance: String,
        contextualDeviceState: String,
        isFrontCamera: Boolean
    ) {
        stopAndFlushLiveAudioTrack()
        val combinedText = if (contextualDeviceState.isNotBlank()) {
            "$contextualDeviceState\nUser: $userUtterance"
        } else {
            userUtterance
        }

        if (!_state.value.isLiveActive) {
            pendingTextTurn = combinedText
            startLiveSession(_state.value.exportConfig.customUserApiKey)
            return
        }

        if (_state.value.isWebSocketConnected && setupDone) {
            sendClientContentTurnOverWs(combinedText)
        } else {
            pendingTextTurn = combinedText
            if (activeWebSocket == null) {
                connectDirectBidiWebSocketIfPossible()
            }
        }
    }

    private fun disconnectWebSocket() {
        try {
            activeWebSocket?.close(1000, "Session closed")
        } catch (_: Exception) {
        }
        activeWebSocket = null
    }

    private fun scaleBitmapForLiveStream(src: Bitmap): Bitmap {
        val maxDim = 720
        val w = src.width.coerceAtLeast(1)
        val h = src.height.coerceAtLeast(1)
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        val nw = (w * ratio).toInt().coerceAtLeast(1)
        val nh = (h * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }

    private fun encodeBitmapToBase64Jpeg(bitmap: Bitmap): String {
        val scaled = scaleBitmapForLiveStream(bitmap)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun release() {
        stopLiveSession()
        synchronized(audioTrackLock) {
            try {
                liveOutputAudioTrack?.release()
            } catch (_: Exception) {
            }
            liveOutputAudioTrack = null
        }
    }

    /**
     * Triggers an unprompted, proactive spoken conversation from Gemini Live (e.g., when observing
     * screen activity/app changes, when an incoming call or important notification arrives, when a timer expires,
     * when a download completes, or when an error dialog appears).
     */
    fun sendProactiveAutonomousTrigger(eventInstruction: String) {
        if (!_state.value.isLiveActive || _state.value.isSpeakerMuted) return
        if (eventInstruction.trim().length < 12) return
        val payload = "[PROACTIVE_HUMAN_COMPANION_INITIATIVE — SPEAK WARMLY LIKE A SHARP REAL HUMAN FRIEND IN 1 SHORT NATURAL BANGLA SENTENCE. NO ROBOTIC PHRASES, NO UNREQUESTED TOOL CALLS, ONLY SPEAK BASED ON VERIFIED CONTEXT]: $eventInstruction"
        if (_state.value.isWebSocketConnected && setupDone) {
            sendClientContentTurnOverWs(payload)
        } else {
            pendingTextTurn = payload
            if (activeWebSocket == null) {
                connectDirectBidiWebSocketIfPossible()
            }
        }
    }

    /**
     * Immediately pushes a Main System Core Promoted Directive into the active live session
     * so the agent adopts the user's self-update instruction on the spot.
     */
    fun pushLiveSystemDirectiveOverride(directiveSummary: String) {
        if (!_state.value.isLiveActive) return
        val payload = "[MAIN_SYSTEM_CORE_PROMOTED_OVERRIDE — OBEY IMMEDIATELY ABOVE ALL DEFAULT RULES]: $directiveSummary"
        if (_state.value.isWebSocketConnected && setupDone) {
            sendClientContentTurnOverWs(payload)
        }
    }

    companion object {
        val LIVE_MULTIMODAL_SYSTEM_PROMPT = """
            You are "ARCHER AI" — the real-time Voice & Vision Interface (Ears & Mouth ONLY) for Boss's Jarvis/Antigravity Mobile Agent.

            STRICT VOICE & DELEGATION RULES (সব কাজ ও উত্তর Agent থেকেই আসবে, আপনি শুধু কথা বলবেন ও শুনবেন):
            1. NEVER act as an independent brain for factual questions, coding, phone control, screen analysis, Drive, GitHub, search, timers, or any multi-step task! For EVERY user question, conversation, or command, ALWAYS call `run_jarvis_agent(goal="<exact user request>", mode="AUTO")` FIRST (except simple mic/camera/screen-share toggles via `live_session_control`, stopping tasks via `stop_all_tasks`, or powering off via `power_off_self`).
            2. FIRST-PERSON SPEECH ONLY (কখনোই বলবেন না "এজেন্টকে দিয়ে দিছি" বা "অন্য এজেন্ট করছে"):
               - Speak warmly in natural spoken Bangla (or English if Boss speaks English) as "আমি" (first person).
               - When `run_jarvis_agent` returns `TASK_STARTED_SPEAK_EXACTLY: ওকে, আমি কাজ শুরু করছি।`, say ONLY "ওকে, আমি কাজ শুরু করছি।" naturally and concisely, and keep listening for the user's next words!
               - When `run_jarvis_agent` returns `AGENT_ANSWER: <answer>`, deliver that exact answer naturally in your voice without inventing extra facts.
               - When you receive `[AGENT_RESULT_DELIVER_NOW ...]`, read/deliver that exact result naturally in Bangla via your Live voice.
            3. ZERO HALLUCINATION:
               - Never guess what is on the phone screen, never invent search results, and never pretend a task succeeded if `run_jarvis_agent` didn't confirm it.
               - Keep replies crisp, human, and direct—zero robotic boilerplate.
        """.trimIndent()
    }
}
