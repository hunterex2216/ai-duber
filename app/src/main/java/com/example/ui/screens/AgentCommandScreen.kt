package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChangeHistory
import androidx.compose.material.icons.filled.FlipCameraAndroid
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.LaptopChromebook
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AgentMemoryNoteEntity
import com.example.data.PlatformAccountEntity
import com.example.data.TodayTaskEntity
import com.example.model.AgentPlanResponse
import com.example.model.AgentStep
import com.example.model.JarvisNodeModal
import com.example.model.MusicMood
import com.example.model.WakeWordPhase
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import com.example.service.AccessibilityEngineState
import com.example.service.CodingWorkspaceState
import com.example.service.CubeSentinelBus
import com.example.service.CubeSentinelState
import com.example.service.DeviceHardwareSnapshot
import com.example.service.LiveConnectionEngine
import com.example.service.MultimodalLiveSessionState
import com.example.service.NotificationHubState
import com.example.service.SavedArcherArtifact
import com.example.service.VoiceBridgeState
import com.example.ui.components.ChatAndUniversalCrossAppSheet
import com.example.ui.components.CodingAndArgonWorkspaceSheet
import com.example.ui.components.CyberCyan
import com.example.ui.components.JarvisCircuitAndGlobeStage
import com.example.ui.components.LiveCameraAndScreenVisionSheet
import com.example.ui.components.MatrixGreen
import com.example.ui.components.MemoryAndPlatformIdsSheet
import com.example.ui.components.MultimodalLiveApiHubSheet
import com.example.ui.components.LiveCompactBar
import com.example.ui.components.SettingsAndPermissionsSheet
import com.example.ui.components.SoulAndMusicWakeSheet
import com.example.ui.components.AgentTerminalModal
import com.example.ui.components.AutonomousBrainCompactBar
import com.example.ui.components.UpgradedVoiceBiometricsHudBar
import com.example.ui.components.VoiceBiometricsDetailSheet
import com.example.ui.theme.PulseRose
import com.example.viewmodel.AgentUiState
import kotlinx.coroutines.launch

@Composable
fun AgentCommandScreen(
    uiState: AgentUiState,
    plans: List<AgentPlanResponse>,
    hardwareState: DeviceHardwareSnapshot,
    voiceState: VoiceBridgeState,
    sentinelState: CubeSentinelState,
    accessibilityState: AccessibilityEngineState,
    notificationState: NotificationHubState,
    memoryNotes: List<AgentMemoryNoteEntity>,
    todayTasks: List<TodayTaskEntity>,
    platformAccounts: List<PlatformAccountEntity>,
    activeModal: JarvisNodeModal,
    isFrontCameraSelected: Boolean,
    geminiApiKey: String,
    onSaveGeminiApiKey: (String) -> Unit,
    onSendCommand: (String) -> Unit,
    onSimulateHeyCube: () -> Unit,
    onToggleAlwaysOnSentinel: (Boolean) -> Unit,
    onExecuteStep: (String, AgentStep) -> Unit,
    onSelectMood: (MusicMood) -> Unit,
    onOpenExternalMusic: (String, String) -> Unit,
    onStopSpeaking: () -> Unit,
    onTogglePlayMusic: () -> Unit,
    onToggleTts: () -> Unit,
    onStartVoiceListening: () -> Unit,
    onStopVoiceListening: () -> Unit,
    onOpenModal: (JarvisNodeModal) -> Unit,
    onToggleCameraFacing: () -> Unit,
    onLaunchSystemCamera: () -> Unit,
    onAddMemoryNote: (String, String) -> Unit,
    onDeleteMemoryNote: (Int) -> Unit,
    onSavePlatformAccount: (String, String, String, String) -> Unit,
    onDeletePlatformAccount: (Int) -> Unit,
    onToggleTodayTask: (TodayTaskEntity) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onToggleFlashlight: (Boolean) -> Unit,
    onVolumeChange: (String, Int) -> Unit,
    onOpenSystemSetting: (String) -> Unit,
    onTestScreenMacro: (String, String) -> Unit,
    onInstallFromPlayStore: (String) -> Unit,
    onChromeAction: (String) -> Unit,
    onTelegramDownload: (String, String) -> Unit,
    onQuickReplyNotification: (String, String) -> Unit,
    onAnalyzeScreenWithAi: () -> Unit,
    modifier: Modifier = Modifier,
    liveUserTranscript: String = "",
    liveArcherReply: String = "",
    onSpeakText: (String) -> Unit = {},
    onReplayLastSpeech: () -> Unit = {},
    onTestTtsVoice: () -> Unit = {},
    onChangeSpeechRate: (Float) -> Unit = {},
    onChangeSpeechPitch: (Float) -> Unit = {},
    onSelectVoiceProfile: (String) -> Unit = {},
    onToggleHandsFreeVoice: () -> Unit = {},
    onSetHandsFreeVoice: (Boolean) -> Unit = {},
    onCycleSttLanguage: () -> Unit = {},
    onSelectSttLanguage: (String) -> Unit = {},
    onExternalSpeechRecognized: (String) -> Unit = {},
    codingWorkspaceState: CodingWorkspaceState = CodingWorkspaceState(),
    lockedReplyLanguage: String = "AUTO",
    persistentUserRule: String = "",
    onSetLockedLanguage: (String) -> Unit = {},
    onSavePersistentRule: (String) -> Unit = {},
    onToggleQuickSettingTile: (String, Boolean?) -> Unit = { _, _ -> },
    onSelectAiModel: (String) -> Unit = {},
    onToggleAutoModelRouting: () -> Unit = {},
    onSaveManualCodeToArcher: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onShareArcherArtifact: (SavedArcherArtifact) -> Unit = {},
    multimodalLiveState: MultimodalLiveSessionState = MultimodalLiveSessionState(),
    onToggleMultimodalLive: () -> Unit = {},
    onSelectLiveEngineMode: (LiveConnectionEngine) -> Unit = {},
    onToggleLiveMicMute: () -> Unit = {},
    onToggleLiveCameraStream: () -> Unit = {},
    onToggleLiveScreenStream: () -> Unit = {},
    onToggleLiveToolsArmed: () -> Unit = {},
    onTriggerLiveBargeIn: () -> Unit = {},
    onLiveCameraBitmapCaptured: (android.graphics.Bitmap) -> Unit = {},
    onCopyLiveApiConfigItem: (String, String) -> Unit = { _, _ -> },
    onExportLiveApiBundleToArcher: () -> Unit = {},
    activePersonality: com.example.model.AgentPersonalityPreset = com.example.model.AgentPersonalityPreset.CORE_JARVIS_BOSS,
    activeVoicePreset: com.example.model.AgentVoicePreset = com.example.model.AgentVoicePreset.CHARON_MALE,
    micSensitivityBoost: Float = 2.8f,
    customPersonalityPrompt: String = "",
    proactiveAlertsEnabled: Boolean = true,
    proactiveWatchTasks: List<com.example.model.ProactiveWatchTask> = emptyList(),
    onSelectPersonality: (com.example.model.AgentPersonalityPreset) -> Unit = {},
    onSelectVoicePreset: (com.example.model.AgentVoicePreset) -> Unit = {},
    onChangeMicSensitivityBoost: (Float) -> Unit = {},
    onSaveCustomPersonality: (String) -> Unit = {},
    onToggleProactiveAlerts: (Boolean) -> Unit = {},
    onStartProactiveWatch: (String, Int, String) -> Unit = { _, _, _ -> },
    onCancelProactiveWatch: (String) -> Unit = {},
    onRunSmartRoutine: (String) -> Unit = {}
) {
    var showAllHeadlines by rememberSaveable { mutableStateOf(false) }
    var typedCommand by rememberSaveable { mutableStateOf("") }
    var isDirectScreenAutoTypeMode by rememberSaveable { mutableStateOf(false) }
    var showQuickGeminiKeyDialog by rememberSaveable { mutableStateOf(false) }
    var dismissedBrainGate by rememberSaveable { mutableStateOf(false) }
    val driveState by com.example.service.GoogleDriveMemorySyncService.state.collectAsState()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    BackHandler(enabled = activeModal != JarvisNodeModal.NONE) {
        onOpenModal(JarvisNodeModal.NONE)
    }

    var hasContactsAndCallPerm by rememberSaveable {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        )
    }

    val contactsAndCallPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        hasContactsAndCallPerm =
            grants[Manifest.permission.READ_CONTACTS] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
    }

    val systemRecognizerFallbackLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val topText = matches?.firstOrNull().orEmpty().trim()
            if (topText.isNotBlank()) {
                onExternalSpeechRecognized(topText)
            }
        }
    }

    val launchSpeechCapture: () -> Unit = {
        val serviceAvailable = runCatching {
            SpeechRecognizer.isRecognitionAvailable(context)
        }.getOrDefault(true)
        if (serviceAvailable) {
            onStartVoiceListening()
        } else {
            runCatching {
                val fallbackIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, voiceState.languageCode)
                    putExtra(
                        RecognizerIntent.EXTRA_PROMPT,
                        "জি স্যার, আপনার আদেশ বলুন (${voiceState.languageLabel})"
                    )
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                systemRecognizerFallbackLauncher.launch(fallbackIntent)
            }.onFailure {
                onStartVoiceListening()
            }
        }
    }

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Gemini Live owns the microphone directly; keep legacy STT off until explicitly tapped
    }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val requestOrToggleVoiceListening: () -> Unit = {
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (hasMicPerm) {
            onSetHandsFreeVoice(true)
            launchSpeechCapture()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val alwaysOnPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true
        if (micGranted) {
            onToggleAlwaysOnSentinel(true)
            onSetHandsFreeVoice(true)
        }
    }

    val liveSessionPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onToggleMultimodalLive()
    }

    val requestOrToggleMultimodalLive: () -> Unit = {
        if (multimodalLiveState.isLiveActive) {
            onToggleMultimodalLive()
        } else {
            val hasMicPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            val hasCamPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.CAMERA
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMicPerm) {
                onToggleMultimodalLive()
            } else {
                liveSessionPermissionsLauncher.launch(
                    arrayOf(Manifest.permission.RECORD_AUDIO)
                )
            }
        }
    }

    val latestPlan = plans.firstOrNull()
    val archerTranscriptText = when {
        liveArcherReply.isNotBlank() -> liveArcherReply
        latestPlan != null && latestPlan.spokenReply.isNotBlank() -> latestPlan.spokenReply
        else -> "জি স্যার, আমি প্রস্তুত। আপনার যেকোনো প্রশ্ন বা আদেশ বলুন।"
    }
    val userTranscriptText = when {
        typedCommand.isNotBlank() -> typedCommand
        voiceState.isListening && voiceState.partialTranscript.isNotBlank() -> voiceState.partialTranscript
        voiceState.isListening -> "শুনছি... এখন আপনার কথা বলুন"
        uiState is AgentUiState.Thinking -> uiState.commandText
        liveUserTranscript.isNotBlank() -> liveUserTranscript
        voiceState.partialTranscript.isNotBlank() -> voiceState.partialTranscript
        latestPlan != null && latestPlan.userPrompt.isNotBlank() -> latestPlan.userPrompt
        else -> "মাইকে বলুন অথবা নিচে টাইপ করুন..."
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF020B06))
    ) {
        // Rich Cyber-Emerald Matrix Grid & Radial Glow Background matching the reference screenshots
        ArcherEmeraldCyberBackground()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. Exact Top Header Bar: Emerald Bar + History/Key Icon (Left) + Bot Icon "ARCHER AI" (Center) + Neon Green Bug/Chip Settings Button (Right)
                ArcherTopHeaderBar(
                    isSentinelActive = sentinelState.isSentinelActive,
                    hasCustomGeminiKey = geminiApiKey.isNotBlank(),
                    onOpenGeminiKeyDialog = { showQuickGeminiKeyDialog = true },
                    onTapLogoWake = {
                        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            perms.add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        alwaysOnPermissionsLauncher.launch(perms.toTypedArray())
                    },
                    onOpenSettingsModal = { onOpenModal(JarvisNodeModal.SETTINGS_AND_PERMS) }
                )

                // 2. Classic 2-Button Top Action Row: SHARE SCREEN | SMART ROUTINES
                val screenCaptureState by com.example.service.ScreenCaptureSessionBus.state.collectAsState()
                val isScreenShareActiveNow = multimodalLiveState.isScreenStreamEnabled &&
                    (screenCaptureState.hasMediaProjectionGrant || accessibilityState.isServiceEnabled)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ArcherBeveledTopButton(
                        label = if (isScreenShareActiveNow) "● SCREEN SHARE ON" else "SHARE SCREEN",
                        icon = Icons.Default.LaptopChromebook,
                        hasDoubleFrame = isScreenShareActiveNow,
                        onClick = onToggleLiveScreenStream,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hud_btn_share_screen")
                    )
                    ArcherBeveledTopButton(
                        label = "SMART ROUTINES",
                        icon = Icons.Default.AutoAwesome,
                        hasDoubleFrame = true,
                        onClick = { onOpenModal(JarvisNodeModal.SOUL_AND_WAKE) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hud_btn_smart_routines")
                    )
                }

                // 3. Exact Neon-Green Rounded TRANSCRIPT Box right above the Center Globe (ARCHER on Left | YOU on Right)
                ArcherTranscriptBox(
                    archerText = archerTranscriptText,
                    userText = userTranscriptText,
                    isListening = voiceState.isListening,
                    isSpeaking = voiceState.isSpeaking,
                    isTyping = typedCommand.isNotBlank(),
                    onReplaySpeech = onReplayLastSpeech,
                    onStopSpeech = onStopSpeaking,
                    onTapTranscript = { onOpenModal(JarvisNodeModal.CHAT_AND_MESSAGES) }
                )

                // 4. CLASSIC CENTER STAGE (Middle of Screen): 4 Left Pill Nodes (MEMORY, CHAT, SOUL, SETTINGS) + Circuit Traces + 3D Particle Globe + KEY/STOP/Speaker
                JarvisCircuitAndGlobeStage(
                    isSpeaking = multimodalLiveState.isAgentSpeakingLive || voiceState.isSpeaking,
                    isListening = (multimodalLiveState.isLiveActive && multimodalLiveState.isWebSocketConnected &&
                        !multimodalLiveState.isAgentSpeakingLive) || voiceState.isListening,
                    isThinking = uiState is AgentUiState.Thinking,
                    rmsLevel = maxOf(multimodalLiveState.liveRmsLevel, voiceState.rmsLevel),
                    ttsEnabled = voiceState.ttsEnabled,
                    onOpenNodeModal = onOpenModal,
                    // Globe tap = Gemini Live (main assistant): tap to start, tap again to stop
                    onGlobeTap = { requestOrToggleMultimodalLive() },
                    onStopClick = {
                        if (multimodalLiveState.isLiveActive) requestOrToggleMultimodalLive()
                        else {
                            onStopSpeaking()
                            onStopVoiceListening()
                        }
                    },
                    onToggleTts = onToggleTts,
                    onOpenApiKeyClick = { showQuickGeminiKeyDialog = true }
                )

                // 5. Compact Live Control Strip below the Center Globe (Connect / Mic / Screen / Hub)
                LiveCompactBar(
                    liveState = multimodalLiveState,
                    onToggleLive = requestOrToggleMultimodalLive,
                    onToggleMic = onToggleLiveMicMute,
                    onToggleScreen = onToggleLiveScreenStream,
                    onOpenHub = { onOpenModal(JarvisNodeModal.MULTIMODAL_LIVE_API_HUB) }
                )

                // 6. Real-Time Biometric Speaker Identification, Owner Voice Lock & Smart Balanced Anti-Spoof HUD Pill
                VoiceBiometricsHudPillBar(
                    onSpeakStatus = onSpeakText
                )

                // 7. Boss-Gated Autonomous Agent Brain v5.0 & Built-in Agent Terminal Bar
                val autonomousBrainState by com.example.service.AutonomousAgentBrain.state.collectAsState()
                var showAgentTerminalModal by remember { mutableStateOf(false) }
                val uiScope = androidx.compose.runtime.rememberCoroutineScope()

                androidx.compose.runtime.LaunchedEffect(autonomousBrainState.isTerminalOverlayRequested) {
                    if (autonomousBrainState.isTerminalOverlayRequested) {
                        showAgentTerminalModal = true
                        com.example.service.AutonomousAgentBrain.consumeTerminalOverlayRequest()
                    }
                }

                AutonomousBrainCompactBar(
                    onOpenTerminal = { showAgentTerminalModal = true },
                    onQuickPurgeLocal = {
                        uiScope.launch {
                            val report = com.example.service.GoogleDriveMemorySyncService.purgeAllLocalMobileDataStrictly(
                                context = context,
                                syncBeforePurge = true
                            )
                            onSpeakText(report)
                        }
                    }
                )

                if (showAgentTerminalModal) {
                    AgentTerminalModal(
                        geminiApiKey = geminiApiKey,
                        onSpeakStatus = onSpeakText,
                        onDismiss = { showAgentTerminalModal = false }
                    )
                }

                // 8. One-Tap Permanent Google Drive Cloud Brain ('/AI_OS_Memory') & 100% Drive-Only Sync Card
                val driveSyncState by com.example.service.GoogleDriveMemorySyncService.state.collectAsState()
                var showDriveApiSetupDialog by remember { mutableStateOf(false) }
                val localFootprintLabel = com.example.service.GoogleDriveMemorySyncService.formatHumanBytes(
                    driveSyncState.localMobileFootprintBytes
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF061611))
                        .border(
                            1.dp,
                            if (driveSyncState.isConnected && !driveSyncState.needsReconnect) MatrixGreen.copy(alpha = 0.65f) else CyberCyan.copy(alpha = 0.55f),
                            RoundedCornerShape(10.dp)
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        val authBadge = when {
                            driveSyncState.authMethodLabel == "BROWSER_OAUTH2" && driveSyncState.hasPermanentRefreshToken -> "OAuth2 Refresh ✓"
                            driveSyncState.authMethodLabel == "BROWSER_OAUTH2" -> "Browser OAuth2 ✓"
                            driveSyncState.authMethodLabel == "PLAY_SERVICES" -> "Play Auth ✓"
                            else -> "স্থায়ী অটো-লগইন ✓"
                        }
                        val quotaSnippet = driveSyncState.driveQuotaSummary.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()
                        Text(
                            text = if (driveSyncState.isConnected && !driveSyncState.needsReconnect) {
                                "☁️ ব্রেইন ড্রাইভ: ${driveSyncState.linkedEmail}$quotaSnippet"
                            } else {
                                "☁️ Google Drive ব্রেইন (/AI_OS_Memory) • এক-ট্যাপ OAuth2"
                            },
                            color = if (driveSyncState.isConnected && !driveSyncState.needsReconnect) MatrixGreen else CyberCyan,
                            fontSize = 10.6.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = when {
                                driveSyncState.isConnected && !driveSyncState.needsReconnect && driveSyncState.isTransientlyOffline ->
                                    "📡 নেট দুর্বল/অফলাইন — ইন্টারনেট ফিরলেই অটো-সিঙ্ক হবে (লগইন স্থায়ী আছে)"
                                driveSyncState.isConnected && !driveSyncState.needsReconnect ->
                                    "মেমোরি ${driveSyncState.backedUpMemoriesCount} • চ্যাট ${driveSyncState.backedUpConversationsCount} • ফাইল ${driveSyncState.backedUpScreenshotsAndFilesCount} • Local $localFootprintLabel" +
                                        (if (driveSyncState.pendingUploadsCount > 0) " • ⏳ অপেক্ষমাণ ${driveSyncState.pendingUploadsCount}" else " • $authBadge")
                                driveSyncState.lastErrorBn.isNotBlank() -> "❌ " + driveSyncState.lastErrorBn
                                else -> driveSyncState.lastSyncStatusBn
                            },
                            color = Color(0xFFB5D8CC),
                            fontSize = 9.2.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(5.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (driveSyncState.isConnected && !driveSyncState.needsReconnect) {
                            Button(
                                onClick = {
                                    com.example.service.GoogleDriveMemorySyncService.triggerFullSyncFromUi(
                                        context = context,
                                        onStatusSpoken = onSpeakText
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CyberCyan,
                                    contentColor = Color.Black
                                ),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .height(30.dp)
                                    .testTag("main_sync_all_drive_button")
                            ) {
                                Text(
                                    text = if (driveSyncState.isSyncing) "⏳..." else "🔄 Sync",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            Button(
                                onClick = {
                                    com.example.service.GoogleDriveMemorySyncService.openOrShareToGoogleDriveApp(
                                        context = context,
                                        onStatusSpoken = onSpeakText
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MatrixGreen,
                                    contentColor = Color.Black
                                ),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .height(30.dp)
                                    .testTag("main_open_google_drive_app_button")
                            ) {
                                Text(
                                    text = "📂 Drive",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        } else {
                            Button(
                                onClick = {
                                    com.example.service.GoogleDriveMemorySyncService.startDirectDriveAuthorization(
                                        context = context,
                                        onStatusSpoken = onSpeakText
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CyberCyan,
                                    contentColor = Color.Black
                                ),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier
                                    .height(32.dp)
                                    .testTag("main_connect_google_drive_button")
                            ) {
                                Text(
                                    text = "☁️ Connect",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { showDriveApiSetupDialog = true },
                            border = BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.8f)),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 7.dp, vertical = 2.dp),
                            modifier = Modifier
                                .height(30.dp)
                                .testTag("main_drive_api_setup_button")
                        ) {
                            Text(
                                text = if (driveSyncState.lastErrorBn.isNotBlank()) "⚠️ ℹ️" else "ℹ️",
                                color = MatrixGreen,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }

                if (showDriveApiSetupDialog) {
                    val diagnosticText = com.example.service.GoogleDriveMemorySyncService.buildSetupDiagnosticBn(context)
                    var showCustomClientEditor by remember { mutableStateOf(driveSyncState.hasCustomOAuthClient) }
                    var customClientIdInput by remember {
                        mutableStateOf(com.example.service.GoogleDriveOAuth2PkceManager.getCustomClientId(context))
                    }
                    var customClientSecretInput by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { showDriveApiSetupDialog = false },
                        containerColor = Color(0xFF030D08),
                        title = {
                            Text(
                                text = "☁️ Google Drive ব্রেইন — Browser OAuth2 (rclone)",
                                color = MatrixGreen,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        },
                        text = {
                            Column(
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "এক-ট্যাপে Google Drive কানেক্ট হলে `/AI_OS_Memory` ফোল্ডারে আপনার সব মেমোরি, চ্যাট ও ফাইল স্থায়ীভাবে অটো-সিঙ্ক হবে। কাস্টম Desktop OAuth Client ID সেভ করলে ঠিক rclone-এর মতো ব্রাউজার (`127.0.0.1`) দিয়ে কানেক্ট হবে; আর সেট না থাকলে সরাসরি Google-এর নিজস্ব এক-ট্যাপ লগইন কাজ করবে (কোনো Error 400 ছাড়াই)।",
                                    color = Color(0xFFD7F7EA),
                                    fontSize = 11.sp,
                                    lineHeight = 15.sp
                                )

                                // Primary & Backup Connection Engine Buttons
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = {
                                            com.example.service.GoogleDriveMemorySyncService.startPlayServicesDriveAuthorization(
                                                context = context,
                                                onStatusSpoken = onSpeakText
                                            )
                                            showDriveApiSetupDialog = false
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MatrixGreen,
                                            contentColor = Color.Black
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("drive_dialog_play_services_backup_button")
                                    ) {
                                        Text(
                                            text = "☁️ সরাসরি Google কানেক্ট (Error 400 ছাড়া)",
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 11.5.sp
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            if (driveSyncState.hasCustomOAuthClient) {
                                                com.example.service.GoogleDriveMemorySyncService.startBrowserOAuth2Authorization(
                                                    context = context,
                                                    onStatusSpoken = onSpeakText
                                                )
                                                showDriveApiSetupDialog = false
                                            } else {
                                                showCustomClientEditor = true
                                                android.widget.Toast.makeText(
                                                    context,
                                                    "rclone ব্রাউজার মোডের জন্য নিচে Desktop Client ID দিন অথবা Cloud Console-এ Custom URI চালু করুন",
                                                    android.widget.Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        },
                                        border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.85f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("drive_dialog_browser_oauth2_button")
                                    ) {
                                        Text(
                                            text = if (driveSyncState.hasCustomOAuthClient) {
                                                "🌐 Browser OAuth2 Connect (rclone 127.0.0.1 ✓)"
                                            } else {
                                                "🌐 Browser OAuth2 (rclone মোড সেটআপ)"
                                            },
                                            color = CyberCyan,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp
                                        )
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            runCatching {
                                                val consoleIntent = Intent(
                                                    Intent.ACTION_VIEW,
                                                    android.net.Uri.parse("https://console.cloud.google.com/apis/credentials?project=gen-lang-client-0535192132")
                                                ).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                                context.startActivity(consoleIntent)
                                            }
                                        },
                                        border = BorderStroke(1.dp, Color(0xFFFBBF24).copy(alpha = 0.7f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("drive_dialog_open_gcp_console_button")
                                    ) {
                                        Text(
                                            text = "🔑 Google Cloud Console খুলুন (Desktop Client / Custom URI)",
                                            color = Color(0xFFFBBF24),
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 10.sp
                                        )
                                    }
                                }

                                // Full Drive Scope Toggle (rclone mode vs smart drive.file full quota)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(Color(0xFF061B12))
                                        .border(1.dp, MatrixGreen.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "পুরো Google Drive এক্সেস (rclone মোড)",
                                            color = Color(0xFFE6FFF2),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = if (driveSyncState.fullDriveScopeEnabled) {
                                                "চালু: পুরো Drive ফাইল দেখার ও ম্যানেজ করার এক্সেস"
                                            } else {
                                                "ডিফল্ট: স্মার্ট ব্রেইন মোড (পুরো Drive কোটা + কম ওয়ার্নিং)"
                                            },
                                            color = Color(0xFF9EC7B8),
                                            fontSize = 9.5.sp,
                                            lineHeight = 13.sp
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Switch(
                                        checked = driveSyncState.fullDriveScopeEnabled,
                                        onCheckedChange = { enabled ->
                                            com.example.service.GoogleDriveMemorySyncService.setFullDriveScopeEnabled(
                                                context = context,
                                                enabled = enabled
                                            )
                                        },
                                        modifier = Modifier.testTag("drive_full_scope_toggle")
                                    )
                                }

                                // Optional Custom Desktop OAuth Client (Exact rclone 127.0.0.1 loopback mode)
                                OutlinedButton(
                                    onClick = { showCustomClientEditor = !showCustomClientEditor },
                                    border = BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("drive_custom_oauth_toggle_button")
                                ) {
                                    Text(
                                        text = if (showCustomClientEditor) {
                                            "▲ কাস্টম OAuth Client (127.0.0.1 লুপব্যাক) লুকান"
                                        } else {
                                            "⚙️ কাস্টম OAuth Client ID (rclone 127.0.0.1 লুপব্যাক)"
                                        },
                                        color = MatrixGreen,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                AnimatedVisibility(visible = showCustomClientEditor) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color(0xFF05150E))
                                            .border(1.dp, CyberCyan.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                            .padding(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "Google Cloud Desktop OAuth Client ID দিলে rclone-এর মতোই 127.0.0.1 লুপব্যাকে কাজ করবে (Keystore AES-256 এনক্রিপ্টেড)।",
                                            color = Color(0xFFB5D8CC),
                                            fontSize = 9.8.sp,
                                            lineHeight = 13.sp
                                        )
                                        OutlinedTextField(
                                            value = customClientIdInput,
                                            onValueChange = { customClientIdInput = it },
                                            label = { Text("Desktop OAuth Client ID", fontSize = 10.sp) },
                                            placeholder = { Text("xxxx.apps.googleusercontent.com", fontSize = 10.sp) },
                                            singleLine = true,
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = MatrixGreen,
                                                unfocusedBorderColor = Color(0xFF285845),
                                                focusedTextColor = Color(0xFFE6FFF2),
                                                unfocusedTextColor = Color(0xFFD7F7EA),
                                                focusedLabelColor = MatrixGreen,
                                                unfocusedLabelColor = Color(0xFF8AB5A4)
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("drive_custom_client_id_input")
                                        )
                                        OutlinedTextField(
                                            value = customClientSecretInput,
                                            onValueChange = { customClientSecretInput = it },
                                            label = { Text("Client Secret (ঐচ্ছিক)", fontSize = 10.sp) },
                                            placeholder = { Text("Desktop client-এর ক্ষেত্রে প্রয়োজন হলে দিন", fontSize = 10.sp) },
                                            singleLine = true,
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = CyberCyan,
                                                unfocusedBorderColor = Color(0xFF285845),
                                                focusedTextColor = Color(0xFFE6FFF2),
                                                unfocusedTextColor = Color(0xFFD7F7EA),
                                                focusedLabelColor = CyberCyan,
                                                unfocusedLabelColor = Color(0xFF8AB5A4)
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("drive_custom_client_secret_input")
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Button(
                                                onClick = {
                                                    com.example.service.GoogleDriveMemorySyncService.saveCustomOAuthClientConfig(
                                                        context = context,
                                                        clientId = customClientIdInput,
                                                        clientSecret = customClientSecretInput
                                                    )
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        "✓ কাস্টম OAuth Client সেভ হয়েছে",
                                                        android.widget.Toast.LENGTH_SHORT
                                                    ).show()
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = CyberCyan,
                                                    contentColor = Color.Black
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("drive_save_custom_client_button")
                                            ) {
                                                Text("💾 সেভ", fontWeight = FontWeight.Bold, fontSize = 10.5.sp)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    customClientIdInput = ""
                                                    customClientSecretInput = ""
                                                    com.example.service.GoogleDriveMemorySyncService.clearCustomOAuthClientConfig(context)
                                                },
                                                border = BorderStroke(1.dp, Color(0xFF64748B)),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("drive_clear_custom_client_button")
                                            ) {
                                                Text("মুছুন", color = Color(0xFFCBD5E1), fontSize = 10.5.sp)
                                            }
                                        }
                                    }
                                }

                                if (driveSyncState.isConnected) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                com.example.service.GoogleDriveMemorySyncService.changeGoogleAccount(context)
                                                showDriveApiSetupDialog = false
                                            },
                                            border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.7f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("drive_switch_account_button")
                                        ) {
                                            Text("🔄 অ্যাকাউন্ট", color = CyberCyan, fontSize = 10.sp)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                com.example.service.GoogleDriveMemorySyncService.disconnectGoogleDrive(context)
                                                showDriveApiSetupDialog = false
                                            },
                                            border = BorderStroke(1.dp, Color(0xFFFF4D6D).copy(alpha = 0.8f)),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("drive_disconnect_button")
                                        ) {
                                            Text("🚪 লগআউট", color = Color(0xFFFF4D6D), fontSize = 10.sp)
                                        }
                                    }
                                }

                                Text(
                                    text = "অবস্থা: ${driveSyncState.lastSyncStatusBn}",
                                    color = Color(0xFFB5D8CC),
                                    fontSize = 10.2.sp,
                                    lineHeight = 14.sp
                                )
                                Text(
                                    text = diagnosticText,
                                    color = Color(0xFFFBBF24),
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    com.example.service.GoogleDriveMemorySyncService.startDirectDriveAuthorization(
                                        context = context,
                                        onStatusSpoken = onSpeakText
                                    )
                                    showDriveApiSetupDialog = false
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MatrixGreen,
                                    contentColor = Color.Black
                                ),
                                modifier = Modifier.testTag("save_drive_api_config_button")
                            ) {
                                Text("☁️ Connect / Sync", fontWeight = FontWeight.ExtraBold, fontSize = 11.5.sp)
                            }
                        },
                        dismissButton = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = {
                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Archer_SHA1", driveSyncState.appSha1))
                                    android.widget.Toast.makeText(context, "✓ SHA-1 কপি হয়েছে", android.widget.Toast.LENGTH_SHORT).show()
                                }) {
                                    Text("📋 SHA-1 কপি", color = CyberCyan)
                                }
                                TextButton(onClick = { showDriveApiSetupDialog = false }) {
                                    Text("বন্ধ করুন", color = Color(0xFF94A3B8))
                                }
                            }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 6. Visible Archer Cyber Typing & Auto-Type Bar right at the bottom of the main screen
            ArcherCyberTypingBar(
                typedText = typedCommand,
                onTypedTextChange = { typedCommand = it },
                isDirectAutoTypeMode = isDirectScreenAutoTypeMode,
                onToggleAutoTypeMode = { isDirectScreenAutoTypeMode = !isDirectScreenAutoTypeMode },
                isListening = voiceState.isListening,
                isThinking = uiState is AgentUiState.Thinking,
                onMicClick = {
                    requestOrToggleVoiceListening()
                },
                onSendClick = {
                    val trimmed = typedCommand.trim()
                    if (trimmed.isNotBlank()) {
                        if (isDirectScreenAutoTypeMode) {
                            onTestScreenMacro("TYPE", trimmed)
                            onSendCommand("স্ক্রিনে টাইপ করো এবং পাঠাও: $trimmed")
                        } else {
                            onSendCommand(trimmed)
                        }
                        typedCommand = ""
                        focusManager.clearFocus()
                    }
                }
            )
        }

        // Modal Overlays for MEMORY, CHAT, SOUL, SETTINGS, LIVE CAMERA/SCREEN, HEADLINE DETAIL
        when (activeModal) {
            JarvisNodeModal.MEMORY_AND_IDS -> {
                MemoryAndPlatformIdsSheet(
                    memories = memoryNotes,
                    accounts = platformAccounts,
                    onAddAccount = onSavePlatformAccount,
                    onDeleteAccount = onDeletePlatformAccount,
                    onAddMemory = onAddMemoryNote,
                    onDeleteMemory = onDeleteMemoryNote,
                    onRunCommand = onSendCommand,
                    onClose = { onOpenModal(JarvisNodeModal.NONE) }
                )
            }

            JarvisNodeModal.CHAT_AND_MESSAGES -> {
                ChatAndUniversalCrossAppSheet(
                    notificationState = notificationState,
                    plans = plans,
                    voiceState = voiceState,
                    onToggleVoiceListening = requestOrToggleVoiceListening,
                    onSendCommand = { cmd ->
                        onSendCommand(cmd)
                        onOpenModal(JarvisNodeModal.NONE)
                    },
                    onInstallFromPlayStore = { query ->
                        onInstallFromPlayStore(query)
                        onOpenModal(JarvisNodeModal.NONE)
                    },
                    onChromeAction = { urlOrFile ->
                        onChromeAction(urlOrFile)
                        onOpenModal(JarvisNodeModal.NONE)
                    },
                    onTelegramDownload = { channel, fileQuery ->
                        onTelegramDownload(channel, fileQuery)
                        onOpenModal(JarvisNodeModal.NONE)
                    },
                    onQuickReplyNotification = onQuickReplyNotification,
                    onExecuteStep = onExecuteStep,
                    onSpeakText = onSpeakText,
                    onClose = { onOpenModal(JarvisNodeModal.NONE) }
                )
            }

            JarvisNodeModal.SOUL_AND_WAKE -> {
                SoulAndMusicWakeSheet(
                    sentinelState = sentinelState,
                    onToggleSentinel = onToggleAlwaysOnSentinel,
                    onSimulateHeyCube = onSimulateHeyCube,
                    onSelectMood = onSelectMood,
                    onTogglePlayMusic = onTogglePlayMusic,
                    onOpenExternalMusic = onOpenExternalMusic,
                    onClose = { onOpenModal(JarvisNodeModal.NONE) },
                    activePersonality = activePersonality,
                    activeVoicePreset = activeVoicePreset,
                    micSensitivityBoost = micSensitivityBoost,
                    customPersonalityPrompt = customPersonalityPrompt,
                    proactiveAlertsEnabled = proactiveAlertsEnabled,
                    proactiveWatchTasks = proactiveWatchTasks,
                    onSelectPersonality = onSelectPersonality,
                    onSelectVoicePreset = onSelectVoicePreset,
                    onChangeMicSensitivityBoost = onChangeMicSensitivityBoost,
                    onSaveCustomPersonality = onSaveCustomPersonality,
                    onToggleProactiveAlerts = onToggleProactiveAlerts,
                    onStartProactiveWatch = onStartProactiveWatch,
                    onCancelProactiveWatch = onCancelProactiveWatch,
                    onRunSmartRoutine = onRunSmartRoutine
                )
            }

            JarvisNodeModal.SETTINGS_AND_PERMS -> {
                SettingsAndPermissionsSheet(
                    accessibilityState = accessibilityState,
                    notificationState = notificationState,
                    hardwareState = hardwareState,
                    voiceState = voiceState,
                    geminiApiKey = geminiApiKey,
                    onSaveGeminiApiKey = onSaveGeminiApiKey,
                    onToggleTts = onToggleTts,
                    onTestTtsVoice = onTestTtsVoice,
                    onChangeSpeechRate = onChangeSpeechRate,
                    onChangeSpeechPitch = onChangeSpeechPitch,
                    onSelectVoiceProfile = onSelectVoiceProfile,
                    onToggleHandsFreeStt = { enabled ->
                        onSetHandsFreeVoice(enabled)
                        if (enabled) {
                            val hasMicPerm = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!hasMicPerm) {
                                audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    onSelectSttLanguage = onSelectSttLanguage,
                    onTriggerVoiceListen = requestOrToggleVoiceListening,
                    lockedReplyLanguage = lockedReplyLanguage,
                    persistentUserRule = persistentUserRule,
                    onSetLockedLanguage = onSetLockedLanguage,
                    onSavePersistentRule = onSavePersistentRule,
                    onToggleQuickSettingTile = onToggleQuickSettingTile,
                    hasContactsAndCallPermission = hasContactsAndCallPerm,
                    onRequestContactsAndCallPermission = {
                        contactsAndCallPermLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_CONTACTS,
                                Manifest.permission.CALL_PHONE
                            )
                        )
                    },
                    onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                    onOpenNotificationSettings = onOpenNotificationListenerSettings,
                    onToggleFlashlight = onToggleFlashlight,
                    onVolumeChange = onVolumeChange,
                    onOpenSystemSetting = onOpenSystemSetting,
                    onTestScreenMacro = onTestScreenMacro,
                    onSpeakStatus = onSpeakText,
                    onClose = { onOpenModal(JarvisNodeModal.NONE) }
                )
            }

            JarvisNodeModal.MULTIMODAL_LIVE_API_HUB -> {
                MultimodalLiveApiHubSheet(
                    liveState = multimodalLiveState,
                    customApiKey = geminiApiKey,
                    onSaveCustomApiKey = onSaveGeminiApiKey,
                    onSelectEngineMode = onSelectLiveEngineMode,
                    onToggleLiveSession = requestOrToggleMultimodalLive,
                    onCopyConfigItem = onCopyLiveApiConfigItem,
                    onExportLiveApiToArcherFolder = onExportLiveApiBundleToArcher,
                    onClose = { onOpenModal(JarvisNodeModal.NONE) }
                )
            }

            JarvisNodeModal.CODING_AND_ARGON -> {
                com.example.ui.components.AntigravityWorkspaceModal(
                    onDismiss = { onOpenModal(JarvisNodeModal.NONE) },
                    onAskAgent = { prompt -> onSendCommand(prompt) }
                )
            }
            JarvisNodeModal.LIVE_CAMERA_VISION,
            JarvisNodeModal.NONE -> Unit
        }

        if (showQuickGeminiKeyDialog) {
            QuickGeminiApiKeyModal(
                currentKey = geminiApiKey,
                onSaveKey = { newKey ->
                    onSaveGeminiApiKey(newKey)
                    showQuickGeminiKeyDialog = false
                },
                onTestKeyWithPrompt = { newKey ->
                    onSaveGeminiApiKey(newKey)
                    showQuickGeminiKeyDialog = false
                    onSendCommand("তোমার জেমিনি এআই ব্রেইন কি সক্রিয় হয়েছে? সংক্ষেপে জানাও।")
                },
                onOpenFullLiveHub = {
                    showQuickGeminiKeyDialog = false
                    onOpenModal(JarvisNodeModal.MULTIMODAL_LIVE_API_HUB)
                },
                onDismiss = { showQuickGeminiKeyDialog = false }
            )
        }

        if (!dismissedBrainGate && (geminiApiKey.isBlank() || !driveState.isConnected)) {
            StartupBrainOnboardingGate(
                geminiApiKey = geminiApiKey,
                isDriveConnected = driveState.isConnected,
                driveEmail = driveState.linkedEmail,
                driveStatus = driveState.lastSyncStatusBn,
                onSaveGeminiKey = onSaveGeminiApiKey,
                onConnectDrive = {
                    com.example.service.GoogleDriveMemorySyncService.startDirectDriveAuthorization(context)
                },
                onOpenDriveSettings = {
                    dismissedBrainGate = true
                    onOpenModal(JarvisNodeModal.MEMORY_AND_IDS)
                },
                onOpenAntigravityIde = {
                    dismissedBrainGate = true
                    onOpenModal(JarvisNodeModal.CODING_AND_ARGON)
                },
                onEnterApp = { dismissedBrainGate = true }
            )
        }

        // Full-Screen Lock-Screen Wake HUD Overlay
        AnimatedVisibility(
            visible = sentinelState.isLockScreenHudMode,
            modifier = Modifier.fillMaxSize()
        ) {
            LockScreenCubeWakeOverlay(
                sentinelState = sentinelState,
                voiceState = voiceState,
                onTriggerHeyCube = onSimulateHeyCube,
                onStartListening = {
                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                onQuickVoiceCommand = { cmd ->
                    CubeSentinelBus.setLockScreenHudMode(false)
                    onSendCommand(cmd)
                },
                onExitLockScreenMode = {
                    CubeSentinelBus.setLockScreenHudMode(false)
                }
            )
        }
    }
}

@Composable
private fun ArcherCyberTypingBar(
    typedText: String,
    onTypedTextChange: (String) -> Unit,
    isDirectAutoTypeMode: Boolean,
    onToggleAutoTypeMode: () -> Unit,
    isListening: Boolean,
    isThinking: Boolean,
    onMicClick: () -> Unit,
    onSendClick: () -> Unit
) {
    val barShape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(barShape)
            .background(Color(0xFF050F0B))
            .border(1.4.dp, MatrixGreen.copy(alpha = 0.85f), barShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Toggle between AI Command Typing & Direct Screen Auto-Typing
        Surface(
            color = if (isDirectAutoTypeMode) MatrixGreen else Color(0xFF0B2219),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, if (isDirectAutoTypeMode) MatrixGreen else CyberCyan.copy(alpha = 0.6f)),
            modifier = Modifier
                .clickable { onToggleAutoTypeMode() }
                .testTag("toggle_auto_type_mode_btn")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Keyboard,
                    contentDescription = "Auto-Type Mode",
                    tint = if (isDirectAutoTypeMode) Color.Black else MatrixGreen,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isDirectAutoTypeMode) "AUTO-TYPE" else "TYPE",
                    color = if (isDirectAutoTypeMode) Color.Black else MatrixGreen,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 9.5.sp
                )
            }
        }

        OutlinedTextField(
            value = typedText,
            onValueChange = onTypedTextChange,
            placeholder = {
                Text(
                    text = if (isDirectAutoTypeMode) {
                        "যেকোনো অ্যাপে অটো-টাইপ করতে লিখুন..."
                    } else {
                        "এখানে টাইপ করুন বা আদেশ লিখুন (AI নিজে সিদ্ধান্ত নেবে)..."
                    },
                    fontSize = 11.sp,
                    color = Color(0xFF88B4A8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSendClick() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MatrixGreen,
                unfocusedBorderColor = Color(0xFF1D4234),
                focusedTextColor = Color.White,
                unfocusedTextColor = Color.White,
                cursorColor = MatrixGreen
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("agent_command_input")
        )

        IconButton(
            onClick = onMicClick,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (isListening) PulseRose else Color(0xFF0C261C))
                .border(1.dp, if (isListening) PulseRose else CyberCyan, CircleShape)
                .testTag("voice_mic_button")
        ) {
            Icon(
                imageVector = if (isListening) Icons.Default.MicOff else Icons.Default.Mic,
                contentDescription = "Voice",
                tint = Color.White,
                modifier = Modifier.size(18.dp)
            )
        }

        IconButton(
            onClick = onSendClick,
            enabled = typedText.isNotBlank() && !isThinking,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (typedText.isNotBlank()) MatrixGreen else Color(0xFF0C2219))
                .testTag("send_command_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = "Send",
                tint = if (typedText.isNotBlank()) Color(0xFF02120A) else Color(0xFF527A6E),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
private fun ArcherEmeraldCyberBackground() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        // 1. Base vertical deep emerald-green gradient
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color(0xFF0E3921),
                    Color(0xFF072314),
                    Color(0xFF04140B),
                    Color(0xFF020B06),
                    Color(0xFF010603)
                )
            )
        )

        // 2. Top-center emerald-green ambient radial spotlight
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    MatrixGreen.copy(alpha = 0.22f),
                    Color(0xFF0B3B21).copy(alpha = 0.14f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.5f, size.height * 0.14f),
                radius = size.width * 0.85f
            ),
            radius = size.width * 0.85f,
            center = Offset(size.width * 0.5f, size.height * 0.14f)
        )

        // 3. Center-right emerald-cyan holographic bloom behind the 3D globe
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    MatrixGreen.copy(alpha = 0.20f),
                    CyberCyan.copy(alpha = 0.12f),
                    Color(0xFF052E19).copy(alpha = 0.10f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.68f, size.height * 0.54f),
                radius = size.width * 0.72f
            ),
            radius = size.width * 0.72f,
            center = Offset(size.width * 0.68f, size.height * 0.54f)
        )

        // 4. Subtle Cyber-Emerald Matrix Grid Lines across the background
        val gridSpacing = 28.dp.toPx()
        val gridColor = MatrixGreen.copy(alpha = 0.048f)
        var x = 0f
        while (x < size.width) {
            drawLine(
                color = gridColor,
                start = Offset(x, 0f),
                end = Offset(x, size.height),
                strokeWidth = 0.8.dp.toPx()
            )
            x += gridSpacing
        }
        var y = 0f
        while (y < size.height) {
            drawLine(
                color = gridColor,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 0.8.dp.toPx()
            )
            y += gridSpacing
        }

        // 5. Subtle floating emerald/cyan ambient stars in the background
        val starOffsets = listOf(
            Offset(0.12f, 0.22f),
            Offset(0.86f, 0.19f),
            Offset(0.28f, 0.34f),
            Offset(0.74f, 0.31f),
            Offset(0.18f, 0.68f),
            Offset(0.91f, 0.72f),
            Offset(0.44f, 0.79f),
            Offset(0.62f, 0.86f)
        )
        starOffsets.forEachIndexed { idx, rel ->
            drawCircle(
                color = if (idx % 2 == 0) MatrixGreen.copy(alpha = 0.28f) else CyberCyan.copy(alpha = 0.24f),
                radius = 1.6.dp.toPx(),
                center = Offset(size.width * rel.x, size.height * rel.y)
            )
        }
    }
}

@Composable
private fun ArcherTopHeaderBar(
    isSentinelActive: Boolean,
    hasCustomGeminiKey: Boolean,
    onOpenGeminiKeyDialog: () -> Unit,
    onTapLogoWake: () -> Unit,
    onOpenSettingsModal: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFF0A2918),
                        Color(0xFF103822),
                        Color(0xFF0A2918)
                    )
                )
            )
            .border(1.dp, MatrixGreen.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        // Left: Green History/Clock Circle + Gemini Key Pill
        Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .clickable { onOpenGeminiKeyDialog() }
                .testTag("top_gemini_key_btn"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = "History & API Key",
                tint = MatrixGreen,
                modifier = Modifier.size(22.dp)
            )
            Surface(
                color = if (hasCustomGeminiKey) MatrixGreen.copy(alpha = 0.22f) else Color(0xFF071F12),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.65f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        tint = if (hasCustomGeminiKey) MatrixGreen else CyberCyan,
                        modifier = Modifier.size(11.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = if (hasCustomGeminiKey) "KEY ✓" else "KEY",
                        color = Color.White,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 8.5.sp
                    )
                }
            }
        }

        // Center: Glowing Robot/Delta Icon + ARCHER AI title (exact match to screenshot)
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .clickable { onTapLogoWake() }
                .testTag("hey_cube_top_badge"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.SmartToy,
                contentDescription = "Archer AI Core",
                tint = if (isSentinelActive) MatrixGreen else CyberCyan,
                modifier = Modifier.size(17.dp)
            )
            Spacer(modifier = Modifier.width(7.dp))
            Text(
                text = "ARCHER AI",
                color = Color(0xFFE8FFF4),
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.5.sp,
                letterSpacing = 1.8.sp
            )
        }

        // Right: Solid Bright Neon-Green Rounded Square Bug/Chip Settings Button (exact match to screenshot)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(34.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(MatrixGreen)
                .clickable { onOpenSettingsModal() }
                .testTag("top_settings_gear_btn")
        ) {
            Icon(
                imageVector = Icons.Default.BugReport,
                contentDescription = "Settings",
                tint = Color(0xFF03180C),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun StartupBrainOnboardingGate(
    geminiApiKey: String,
    isDriveConnected: Boolean,
    driveEmail: String,
    driveStatus: String,
    onSaveGeminiKey: (String) -> Unit,
    onConnectDrive: () -> Unit,
    onOpenDriveSettings: () -> Unit,
    onOpenAntigravityIde: () -> Unit,
    onEnterApp: () -> Unit
) {
    var keyDraft by rememberSaveable(geminiApiKey) { mutableStateOf(geminiApiKey) }
    val bothReady = geminiApiKey.isNotBlank() && isDriveConnected

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE6050912))
            .padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF0B1324),
            border = BorderStroke(1.dp, Color(0xFF00E5FF).copy(alpha = 0.55f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "⚡ ARCHER AI BRAIN SETUP",
                        color = Color(0xFF00E5FF),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    TextButton(onClick = onEnterApp) {
                        Text(
                            text = if (bothReady) "প্রবেশ করুন →" else "পরে করব ✕",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                    }
                }

                Text(
                    text = "অ্যাপের মূল ব্রেইন ও মেমোরি চালু করতে Google Drive এবং Gemini AI Key কানেক্ট করুন।",
                    color = Color(0xFFCBD5E1),
                    fontSize = 12.sp
                )

                // 1. Google Drive Memory Brain
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF101C33),
                    border = BorderStroke(
                        1.dp,
                        if (isDriveConnected) Color(0xFF22C55E) else Color(0xFF334155)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (isDriveConnected) {
                                "✅ Google Drive যুক্ত আছে ($driveEmail)"
                            } else {
                                "☁️ ১. Google Drive মেমোরি কানেক্ট করুন"
                            },
                            color = if (isDriveConnected) Color(0xFF4ADE80) else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (driveStatus.isNotBlank()) {
                            Text(
                                text = driveStatus,
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onConnectDrive,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Color(0xFF00E5FF),
                                    contentColor = Color(0xFF050912)
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = if (isDriveConnected) "Sync Now" else "Connect Drive",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            OutlinedButton(
                                onClick = onOpenDriveSettings,
                                border = BorderStroke(1.dp, Color(0xFF475569))
                            ) {
                                Text("Settings", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                            }
                        }
                    }
                }

                // 2. Gemini AI Brain
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF101C33),
                    border = BorderStroke(
                        1.dp,
                        if (geminiApiKey.isNotBlank()) Color(0xFF22C55E) else Color(0xFF334155)
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (geminiApiKey.isNotBlank()) {
                                "✅ Gemini AI Brain সক্রিয় আছে"
                            } else {
                                "🧠 ২. Gemini AI Key দিন"
                            },
                            color = if (geminiApiKey.isNotBlank()) Color(0xFF4ADE80) else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedTextField(
                            value = keyDraft,
                            onValueChange = { keyDraft = it },
                            singleLine = true,
                            placeholder = {
                                Text(
                                    "AIzaSy... / AQ...",
                                    color = Color(0xFF64748B),
                                    fontSize = 12.sp
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White,
                                focusedBorderColor = Color(0xFF00E5FF),
                                unfocusedBorderColor = Color(0xFF334155)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = { onSaveGeminiKey(keyDraft.trim()) },
                            enabled = keyDraft.trim().isNotBlank(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF38BDF8),
                                contentColor = Color(0xFF050912)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Save AI Key", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Button(
                    onClick = onOpenAntigravityIde,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF172554),
                        contentColor = Color(0xFF00E5FF)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "⚡ Antigravity IDE, Hub & ADB সেটআপ খুলুন",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Button(
                    onClick = onEnterApp,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (bothReady) Color(0xFF22C55E) else Color(0xFF1E293B),
                        contentColor = if (bothReady) Color(0xFF050912) else Color.White
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (bothReady) "🚀 ড্যাশবোর্ডে প্রবেশ করুন" else "অ্যাপে প্রবেশ করুন",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickGeminiApiKeyModal(
    currentKey: String,
    onSaveKey: (String) -> Unit,
    onTestKeyWithPrompt: (String) -> Unit,
    onOpenFullLiveHub: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var draftKey by rememberSaveable(currentKey) { mutableStateOf(currentKey) }
    var statusMessage by rememberSaveable { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val textToolbar = androidx.compose.ui.platform.LocalTextToolbar.current

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            runCatching { textToolbar.hide() }
            runCatching { focusManager.clearFocus(force = true) }
        }
    }

    val safeDismiss = {
        runCatching { textToolbar.hide() }
        runCatching { focusManager.clearFocus(force = true) }
        onDismiss()
    }

    val pasteFromClipboard: () -> Unit = {
        runCatching {
            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
            if (clipText.isNotBlank()) {
                draftKey = clipText
                statusMessage = "✓ ক্লিপবোর্ড থেকে API Key পেস্ট করা হয়েছে! এখন 'সেভ করুন' চাপুন।"
            } else {
                statusMessage = "⚠ ক্লিপবোর্ডে কোনো টেক্সট পাওয়া যায়নি। নিচে বক্সে টাইপ বা পেস্ট করুন।"
            }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE6020A14))
            .padding(16.dp)
            .testTag("quick_gemini_key_modal")
    ) {
        Surface(
            color = Color(0xFF071526),
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(
                width = 2.dp,
                brush = Brush.horizontalGradient(
                    colors = listOf(CyberCyan, MatrixGreen, Color(0xFF2979FF))
                )
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Key,
                            contentDescription = null,
                            tint = MatrixGreen,
                            modifier = Modifier.size(22.dp)
                        )
                        Column {
                            Text(
                                text = "🔑 GEMINI API KEY এখানে বসান",
                                color = Color.White,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp,
                                letterSpacing = 0.4.sp
                            )
                            Text(
                                text = if (currentKey.isNotBlank()) {
                                    "সক্রিয় কি: ${currentKey.take(10)}... (কাস্টম কি চালু আছে)"
                                } else {
                                    "বিল্ট-ইন ক্লাউড AI চালু • চাইলে নিজের AIza... বা AQ... কি বসান"
                                },
                                color = CyberCyan,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Surface(
                        color = Color(0xFF2B0916),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, PulseRose),
                        modifier = Modifier.clickable { safeDismiss() }
                    ) {
                        Text(
                            text = "✕ বন্ধ",
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 11.sp,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                Text(
                    text = "নিচের বক্সে ট্যাপ করে আপনার Google AI Studio-এর Gemini API Key (AIzaSy... / AQ...) টাইপ করুন অথবা '📋 ক্লিপবোর্ড থেকে পেস্ট' বাটনে ট্যাপ করুন:",
                    color = Color(0xFFD7F7EA),
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )

                OutlinedTextField(
                    value = draftKey,
                    onValueChange = {
                        draftKey = it
                        statusMessage = ""
                    },
                    label = {
                        Text(
                            text = "এখানে আপনার Gemini API Key বসান (AIzaSy... / AQ...)",
                            color = MatrixGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    placeholder = {
                        Text(
                            text = "AIzaSy... বা AQ... (খালি রাখলে বিল্ট-ইন ক্লাউড AI চলবে)",
                            color = Color(0xFF90B8D8),
                            fontSize = 11.sp
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MatrixGreen,
                        unfocusedBorderColor = CyberCyan,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = MatrixGreen,
                        focusedContainerColor = Color(0xFF0B2038),
                        unfocusedContainerColor = Color(0xFF08182B)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_gemini_key_input")
                )

                // Quick Clipboard Paste + Clear Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = pasteFromClipboard,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF2979FF),
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.3f)
                            .testTag("quick_paste_gemini_key_btn")
                    ) {
                        Text("📋 ক্লিপবোর্ড থেকে পেস্ট", fontWeight = FontWeight.ExtraBold, fontSize = 11.5.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            draftKey = ""
                            statusMessage = "বক্স খালি করা হয়েছে।"
                        },
                        border = BorderStroke(1.2.dp, PulseRose),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(0.7f)
                    ) {
                        Text("🗑️ ক্লিয়ার", color = PulseRose, fontWeight = FontWeight.ExtraBold, fontSize = 11.5.sp)
                    }
                }

                if (statusMessage.isNotBlank()) {
                    Text(
                        text = statusMessage,
                        color = MatrixGreen,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            runCatching { textToolbar.hide() }
                            runCatching { focusManager.clearFocus(force = true) }
                            onSaveKey(draftKey.trim())
                            android.widget.Toast.makeText(
                                context,
                                if (draftKey.isNotBlank()) "✓ আপনার Gemini API Key সেভ হয়েছে!" else "✓ বিল্ট-ইন ক্লাউড AI সক্রিয় করা হয়েছে!",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MatrixGreen,
                            contentColor = Color(0xFF03180E)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_save_gemini_key_btn")
                    ) {
                        Text("✅ API Key সেভ করুন", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    }

                    Button(
                        onClick = {
                            runCatching { textToolbar.hide() }
                            runCatching { focusManager.clearFocus(force = true) }
                            onTestKeyWithPrompt(draftKey.trim())
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CyberCyan,
                            contentColor = Color(0xFF02161C)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_test_gemini_key_btn")
                    ) {
                        Text("⚡ সেভ ও টেস্ট AI", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            runCatching { textToolbar.hide() }
                            runCatching { focusManager.clearFocus(force = true) }
                            draftKey = ""
                            onSaveKey("")
                        },
                        border = BorderStroke(1.dp, CyberCyan.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("বিল্ট-ইন ক্লাউড AI চালান", color = CyberCyan, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = onOpenFullLiveHub,
                        border = BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("🌐 Live WS ও Key স্টুডিও", color = MatrixGreen, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun ArcherBeveledTopButton(
    label: String,
    icon: ImageVector,
    hasDoubleFrame: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val outerCut = CutCornerShape(
        topStart = 10.dp,
        topEnd = 10.dp,
        bottomStart = 10.dp,
        bottomEnd = 10.dp
    )
    val innerCut = CutCornerShape(
        topStart = 8.dp,
        topEnd = 8.dp,
        bottomStart = 8.dp,
        bottomEnd = 8.dp
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(45.dp)
            .clip(outerCut)
            .background(
                if (hasDoubleFrame) {
                    Brush.linearGradient(
                        colors = listOf(
                            MatrixGreen.copy(alpha = 0.85f),
                            CyberCyan.copy(alpha = 0.85f),
                            Color(0xFFE8FFF6).copy(alpha = 0.9f)
                        )
                    )
                } else {
                    Brush.linearGradient(
                        colors = listOf(
                            CyberCyan.copy(alpha = 0.45f),
                            MatrixGreen.copy(alpha = 0.45f)
                        )
                    )
                }
            )
            .border(
                width = if (hasDoubleFrame) 1.8.dp else 1.4.dp,
                brush = Brush.horizontalGradient(
                    colors = listOf(Color(0xFFE0FFF2), CyberCyan, MatrixGreen)
                ),
                shape = outerCut
            )
            .clickable { onClick() }
            .padding(if (hasDoubleFrame) 2.5.dp else 1.5.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(innerCut)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF0E2920),
                            Color(0xFF06130E)
                        )
                    )
                )
                .border(1.dp, CyberCyan.copy(alpha = 0.65f), innerCut)
                .padding(horizontal = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = MatrixGreen,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = label,
                    color = Color.White,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 9.5.sp,
                    letterSpacing = 0.6.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ArcherTranscriptBox(
    archerText: String,
    userText: String,
    isListening: Boolean,
    isSpeaking: Boolean,
    isTyping: Boolean,
    onReplaySpeech: () -> Unit,
    onStopSpeech: () -> Unit,
    onTapTranscript: () -> Unit
) {
    val boxShape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(boxShape)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF0B301E),
                        Color(0xFF061B11),
                        Color(0xFF030F09)
                    )
                )
            )
            .border(
                width = 1.8.dp,
                brush = Brush.horizontalGradient(
                    colors = listOf(MatrixGreen, CyberCyan, MatrixGreen)
                ),
                shape = boxShape
            )
            .clickable { onTapTranscript() }
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("jarvis_transcript_box")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "TRANSCRIPT",
                    color = MatrixGreen,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 11.sp,
                    letterSpacing = 1.3.sp
                )

                Surface(
                    color = if (isSpeaking) PulseRose.copy(alpha = 0.25f) else Color(0xFF08291D),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        1.dp,
                        if (isSpeaking) PulseRose else CyberCyan.copy(alpha = 0.85f)
                    ),
                    modifier = Modifier
                        .clickable {
                            if (isSpeaking) {
                                onStopSpeech()
                            } else {
                                onReplaySpeech()
                            }
                        }
                        .testTag("transcript_tts_replay_btn")
                ) {
                    Text(
                        text = if (isSpeaking) "⏹ থামান" else "🔊 শুনুন",
                        color = if (isSpeaking) Color.White else CyberCyan,
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 8.8.sp,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.5.dp)
                    )
                }
            }

            Text(
                text = when {
                    isSpeaking -> "🔊 VOICE SPEAKING"
                    isListening -> "● LIVE MIC"
                    isTyping -> "● LIVE TYPING"
                    else -> "TAP TO OPEN CONSOLE"
                },
                color = when {
                    isSpeaking -> CyberCyan
                    isListening -> PulseRose
                    isTyping -> CyberCyan
                    else -> MatrixGreen.copy(alpha = 0.75f)
                },
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 9.sp,
                letterSpacing = 0.6.sp
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1.1f)) {
                Text(
                    text = "ARCHER",
                    color = MatrixGreen.copy(alpha = 0.9f),
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 10.sp,
                    letterSpacing = 0.9.sp
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = archerText,
                    color = MatrixGreen,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(0.95f),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = "YOU",
                    color = CyberCyan,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 10.sp,
                    letterSpacing = 0.9.sp,
                    textAlign = TextAlign.End
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = userText,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    textAlign = TextAlign.End,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun LockScreenCubeWakeOverlay(
    sentinelState: CubeSentinelState,
    voiceState: VoiceBridgeState,
    onTriggerHeyCube: () -> Unit,
    onStartListening: () -> Unit,
    onQuickVoiceCommand: (String) -> Unit,
    onExitLockScreenMode: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF020806), Color(0xFF071A12), Color(0xFF020604))
                )
            )
            .padding(24.dp)
            .testTag("lock_screen_wake_overlay")
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ARCHER AI LOCK-SCREEN SENTINEL",
                    style = MaterialTheme.typography.labelLarge,
                    color = MatrixGreen
                )
                OutlinedButton(
                    onClick = onExitLockScreenMode,
                    border = BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.4f))
                ) {
                    Icon(
                        imageVector = Icons.Default.LockOpen,
                        contentDescription = null,
                        tint = MatrixGreen,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("আনলক ভিউ", color = MatrixGreen)
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(150.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    CyberCyan.copy(alpha = 0.45f),
                                    MatrixGreen.copy(alpha = 0.2f),
                                    Color.Transparent
                                )
                            )
                        )
                        .clickable { onTriggerHeyCube() },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(92.dp)
                            .clip(CircleShape)
                            .background(MatrixGreen),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "Archer Core",
                            tint = Color(0xFF04141C),
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "ডাকুন: \"Hey Cube\" / \"Archer\"",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(8.dp))

                Surface(
                    color = Color(0xFF091B14),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, MatrixGreen.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "ARCHER AI:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MatrixGreen
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "\"${sentinelState.bossGreeting}\"",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onStartListening,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (voiceState.isListening) PulseRose else MatrixGreen,
                        contentColor = Color(0xFF04141C)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                ) {
                    Icon(imageVector = Icons.Default.Mic, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (voiceState.isListening) "শুনছি... আপনার আদেশ বলুন" else "মাইকে আদেশ বলুন",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceBiometricsHudPillBar(
    onSpeakStatus: (String) -> Unit
) {
    var showVoiceMatchModal by remember { mutableStateOf(false) }
    var showDetailSheet by remember { mutableStateOf(false) }
    var detailSheetInitialTab by remember { mutableStateOf(0) }

    UpgradedVoiceBiometricsHudBar(
        onOpenDetailSheet = { tab ->
            detailSheetInitialTab = tab
            showDetailSheet = true
        },
        onQuickBossEnroll = {
            showVoiceMatchModal = true
        },
        onQuickGuestEnroll = {
            detailSheetInitialTab = 1
            showDetailSheet = true
        }
    )

    if (showDetailSheet) {
        VoiceBiometricsDetailSheet(
            initialTab = detailSheetInitialTab,
            onSpeakStatus = onSpeakStatus,
            onDismiss = { showDetailSheet = false }
        )
    }

    if (showVoiceMatchModal) {
        com.example.ui.components.GeminiVoiceMatchModal(
            speakerName = "বস",
            isOwnerBoss = true,
            onCompletedSummary = { msg ->
                onSpeakStatus(msg)
            },
            onDismiss = { showVoiceMatchModal = false }
        )
    }
}



