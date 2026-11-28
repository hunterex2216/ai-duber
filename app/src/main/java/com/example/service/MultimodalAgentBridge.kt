package com.example.service

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Commands dispatched from [MultimodalAgentBridge] to [MultimodalLiveService] via [SharedFlow].
 */
sealed class MultimodalBridgeCommand {
    data class Speak(
        val message: String,
        val keepListeningOpen: Boolean,
        val ack: CompletableDeferred<Boolean>
    ) : MultimodalBridgeCommand()
}

/**
 * Thread-safe singleton coroutine bridge connecting [ArcherMultimodalMcpServer] (Antigravity agent)
 * to [MultimodalLiveService] without bloating [MultimodalLiveService].
 *
 * Capabilities:
 * - Auto-connects [MultimodalLiveService] when disconnected before speaking, falling back to
 *   standard Android [TextToSpeech] only if Gemini Live cannot establish a connection.
 * - Keeps the 3D Holographic Globe animated while speaking via Gemini Multimodal Live.
 * - Captures spoken user reply transcripts cleanly for `speakAndListenViaMultimodal`.
 * - Reports live status of [MultimodalLiveService], [PermanentScreenCaptureService], and
 *   [CubeAccessibilityService] via [getLiveStatusJson].
 */
object MultimodalAgentBridge {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _commands = MutableSharedFlow<MultimodalBridgeCommand>(extraBufferCapacity = 16)
    val commands: SharedFlow<MultimodalBridgeCommand> = _commands.asSharedFlow()

    @Volatile
    private var appContextRef: Context? = null

    private val liveServiceRef = AtomicReference<WeakReference<MultimodalLiveService>?>(null)

    // Active reply waiter for speakAndListenViaMultimodal()
    private val replyLock = Any()
    @Volatile
    private var activeReplyWaiter: CompletableDeferred<String>? = null
    @Volatile
    private var latestPartialReply: String = ""
    @Volatile
    private var replySettleJob: Job? = null

    // Lazy fallback Android TTS used strictly when Gemini Live cannot connect (e.g. offline / no key)
    private val ttsLock = Any()
    @Volatile
    private var fallbackTts: TextToSpeech? = null
    @Volatile
    private var fallbackTtsReady: Boolean = false

    fun attachLiveService(context: Context, service: MultimodalLiveService) {
        appContextRef = context.applicationContext
        liveServiceRef.set(WeakReference(service))
    }

    fun detachLiveService(service: MultimodalLiveService) {
        val current = liveServiceRef.get()?.get()
        if (current === service || current == null) {
            liveServiceRef.set(null)
        }
        cancelActiveReplyWaiter("BRIDGE_DETACHED")
    }

    fun getAttachedLiveService(): MultimodalLiveService? = liveServiceRef.get()?.get()

    /**
     * Called from [MultimodalLiveService] whenever `inputTranscription` chunks arrive from the user.
     * Debounces briefly so even if Gemini Live hasn't sent `turnComplete` yet, a completed user
     * sentence is captured swiftly.
     */
    fun onUserPartialTranscript(fullTranscript: String) {
        val clean = fullTranscript.trim()
        if (clean.isBlank()) return
        synchronized(replyLock) {
            if (activeReplyWaiter == null) return
            latestPartialReply = clean
            replySettleJob?.cancel()
            replySettleJob = scope.launch {
                delay(1800L)
                synchronized(replyLock) {
                    val waiter = activeReplyWaiter
                    val text = latestPartialReply.trim()
                    if (waiter != null && !waiter.isCompleted && text.isNotBlank()) {
                        activeReplyWaiter = null
                        latestPartialReply = ""
                        waiter.complete(text)
                    }
                }
            }
        }
    }

    /**
     * Called from [MultimodalLiveService] when `turnComplete` arrives with finalized user speech.
     */
    fun onUserFinalTranscript(finalTranscript: String) {
        val clean = finalTranscript.trim()
        if (clean.isBlank()) return
        synchronized(replyLock) {
            replySettleJob?.cancel()
            replySettleJob = null
            val waiter = activeReplyWaiter
            if (waiter != null && !waiter.isCompleted) {
                activeReplyWaiter = null
                latestPartialReply = ""
                waiter.complete(clean)
            }
        }
    }

    /**
     * Speaks [message] naturally via [MultimodalLiveService] (Gemini Live 24kHz native voice while
     * keeping the 3D Holographic Globe animated).
     *
     * Confirmed Fallback Behavior:
     * If Gemini Live is disconnected, automatically initiates a Live session connection and waits
     * briefly for WebSocket readiness; if Live still cannot connect, falls back to local Android TTS.
     */
    suspend fun speakViaMultimodal(message: String): Boolean {
        val clean = message.trim()
        if (clean.isBlank()) return false
        return dispatchSpeakInternal(clean, keepListeningOpen = false)
    }

    /**
     * Speaks [message] via [MultimodalLiveService], ensures listening mode stays open for the user's
     * spoken reply, captures the user's transcript, and returns it cleanly.
     * Returns a clear timeout status string if no spoken reply arrives within [timeoutMs].
     */
    suspend fun speakAndListenViaMultimodal(
        message: String,
        timeoutMs: Long = 20000L
    ): String {
        val clean = message.trim()
        val boundedTimeout = timeoutMs.coerceIn(3000L, 120000L)

        // Prepare reply waiter BEFORE dispatching speech so fast barge-in replies are never missed.
        val replyDeferred = CompletableDeferred<String>()
        synchronized(replyLock) {
            replySettleJob?.cancel()
            replySettleJob = null
            activeReplyWaiter?.cancel()
            activeReplyWaiter = replyDeferred
            latestPartialReply = ""
        }

        val spokeOk = if (clean.isNotBlank()) {
            dispatchSpeakInternal(clean, keepListeningOpen = true)
        } else {
            // Even without a prompt message, ensure Live listening is open if attached.
            ensureLiveSessionReadyForListening()
        }

        if (!spokeOk && getAttachedLiveService()?.state?.value?.isWebSocketConnected != true) {
            cancelActiveReplyWaiter(null)
            return "FALLBACK_SPOKEN_NO_LIVE_MIC: Message spoken via fallback TTS, but Gemini Live voice capture is offline."
        }

        val reply = withTimeoutOrNull(boundedTimeout) {
            replyDeferred.await()
        }

        return if (!reply.isNullOrBlank()) {
            reply
        } else {
            val partial = synchronized(replyLock) {
                replySettleJob?.cancel()
                replySettleJob = null
                activeReplyWaiter = null
                val p = latestPartialReply.trim()
                latestPartialReply = ""
                p
            }
            if (partial.isNotBlank()) {
                partial
            } else {
                "TIMEOUT: No spoken reply received within ${boundedTimeout}ms."
            }
        }
    }

    /**
     * Reports live status of [MultimodalLiveService], [PermanentScreenCaptureService],
     * [CubeAccessibilityService], and [ArcherMultimodalMcpServer].
     */
    fun getLiveStatusJson(): JSONObject {
        val liveService = getAttachedLiveService()
        val liveState = liveService?.state?.value
        val screenState = ScreenCaptureSessionBus.state.value
        val accState = AccessibilityAutomationBus.state.value
        val accAlive = AccessibilityAutomationBus.serviceInstance != null
        val mcpState = ArcherMultimodalMcpServer.state.value

        return JSONObject().apply {
            put("timestamp_ms", System.currentTimeMillis())
            put(
                "multimodal_live_service",
                JSONObject().apply {
                    put("attached", liveService != null)
                    put("active", liveState?.isLiveActive == true)
                    put("websocket_connected", liveState?.isWebSocketConnected == true)
                    put("mic_muted", liveState?.isMicMuted == true)
                    put("speaker_muted", liveState?.isSpeakerMuted == true)
                    put("agent_speaking", liveState?.isAgentSpeakingLive == true)
                    put("active_model", liveState?.activeModelName.orEmpty())
                    put("status_label", liveState?.connectionStatusLabel ?: "DETACHED")
                }
            )
            put(
                "permanent_screen_capture_service",
                JSONObject().apply {
                    put("active", screenState.isCapturingFrames || screenState.hasMediaProjectionGrant)
                    put("has_media_projection_grant", screenState.hasMediaProjectionGrant)
                    put("is_capturing_frames", screenState.isCapturingFrames)
                    put("captured_frame_count", screenState.capturedFrameCount)
                    put("permanently_ready", ScreenCaptureSessionBus.isPermanentlyReady())
                }
            )
            put(
                "cube_accessibility_service",
                JSONObject().apply {
                    put("active", accAlive && accState.isServiceEnabled)
                    put("service_enabled", accState.isServiceEnabled)
                    put("instance_alive", accAlive)
                    put("foreground_package", accState.currentForegroundPackage)
                    put("window_title", accState.currentActivityOrWindowTitle)
                }
            )
            put(
                "mcp_server",
                JSONObject().apply {
                    put("running", mcpState.isRunning)
                    put("host", mcpState.host)
                    put("port", mcpState.port)
                    put("port_busy", mcpState.isPortBusy)
                    put("handled_requests", mcpState.handledRequests)
                }
            )
        }
    }

    private suspend fun dispatchSpeakInternal(
        message: String,
        keepListeningOpen: Boolean
    ): Boolean {
        val service = getAttachedLiveService()
        if (service != null) {
            val ack = CompletableDeferred<Boolean>()
            val emitted = _commands.tryEmit(
                MultimodalBridgeCommand.Speak(
                    message = message,
                    keepListeningOpen = keepListeningOpen,
                    ack = ack
                )
            )
            if (emitted) {
                val handledByLive = withTimeoutOrNull(7500L) { ack.await() } == true
                if (handledByLive) return true
            }
        }
        // Fallback: speak locally via standard Android TextToSpeech if Live WebSocket could not connect.
        return speakViaFallbackAndroidTts(message)
    }

    private suspend fun ensureLiveSessionReadyForListening(): Boolean {
        val service = getAttachedLiveService() ?: return false
        return service.ensureLiveReadyForMcpBridge(unmuteMic = true)
    }

    private fun cancelActiveReplyWaiter(reason: String?) {
        synchronized(replyLock) {
            replySettleJob?.cancel()
            replySettleJob = null
            val waiter = activeReplyWaiter
            activeReplyWaiter = null
            latestPartialReply = ""
            if (waiter != null && !waiter.isCompleted) {
                if (reason != null) waiter.complete(reason) else waiter.cancel()
            }
        }
    }

    private suspend fun speakViaFallbackAndroidTts(message: String): Boolean {
        val ctx = appContextRef ?: return false
        return withTimeoutOrNull(9000L) {
            val ready = ensureFallbackTtsInitialized(ctx)
            if (!ready) return@withTimeoutOrNull false
            val tts = fallbackTts ?: return@withTimeoutOrNull false
            val done = CompletableDeferred<Boolean>()
            val uttId = "archer_mcp_${UUID.randomUUID()}"

            withContext(Dispatchers.Main) {
                val hasBangla = message.any { it in '\u0980'..'\u09FF' }
                val targetLocale = if (hasBangla) Locale("bn", "BD") else Locale.US
                runCatching { tts.language = targetLocale }
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == uttId && !done.isCompleted) done.complete(true)
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId == uttId && !done.isCompleted) done.complete(false)
                    }
                })
                val res = tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, uttId)
                if (res != TextToSpeech.SUCCESS && !done.isCompleted) {
                    done.complete(false)
                }
            }
            done.await()
        } ?: false
    }

    private suspend fun ensureFallbackTtsInitialized(ctx: Context): Boolean {
        if (fallbackTtsReady && fallbackTts != null) return true
        val readyDeferred = CompletableDeferred<Boolean>()
        withContext(Dispatchers.Main) {
            synchronized(ttsLock) {
                if (fallbackTtsReady && fallbackTts != null) {
                    readyDeferred.complete(true)
                    return@synchronized
                }
                try {
                    fallbackTts = TextToSpeech(ctx.applicationContext) { status ->
                        val ok = status == TextToSpeech.SUCCESS
                        fallbackTtsReady = ok
                        if (!readyDeferred.isCompleted) readyDeferred.complete(ok)
                    }
                } catch (_: Exception) {
                    fallbackTtsReady = false
                    if (!readyDeferred.isCompleted) readyDeferred.complete(false)
                }
            }
        }
        return withTimeoutOrNull(3500L) { readyDeferred.await() } == true
    }

    fun shutdownFallbackTts() {
        synchronized(ttsLock) {
            runCatching { fallbackTts?.stop() }
            runCatching { fallbackTts?.shutdown() }
            fallbackTts = null
            fallbackTtsReady = false
        }
    }
}
