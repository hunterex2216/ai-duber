package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.service.DetectedSpeakerGender
import com.example.service.VoiceBiometricsEngine
import com.example.service.VoiceBiometricsState
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import kotlin.math.abs

private val VoiceMatchDimWord = Color(0xFF475B51)
private val VoiceMatchNextWord = Color(0xFF9AB4A6)
private val VoiceMatchMuted = Color(0xFF83A091)
private val VoiceMatchTrackDark = Color(0xFF12231A)

/**
 * Full-screen Google / Gemini Assistant-style Voice Match Studio.
 * Displays crisp calibration phrases one at a time where unspoken words stay dimmed gray
 * and each word smoothly illuminates PURE BRIGHT WHITE (`Color.White`) as the user reads it aloud.
 */
@Composable
fun GeminiVoiceMatchModal(
    speakerName: String = "বস",
    isOwnerBoss: Boolean = true,
    genderOverride: DetectedSpeakerGender? = null,
    onCompletedSummary: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val bioState by VoiceBiometricsEngine.state.collectAsState()

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val startVoiceMatchSession = remember(context, speakerName, isOwnerBoss, genderOverride) {
        {
            VoiceBiometricsEngine.startFiveSecondVoiceEnrollment(
                context = context,
                speakerName = speakerName,
                isOwnerBoss = isOwnerBoss,
                durationSeconds = if (isOwnerBoss) 75 else 45,
                genderOverride = genderOverride,
                onComplete = { msg -> onCompletedSummary(msg) }
            )
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            startVoiceMatchSession()
        }
    }

    LaunchedEffect(Unit) {
        if (hasMicPermission) {
            if (!bioState.isEnrolling && !bioState.isEnrollmentCompletedSuccess) {
                startVoiceMatchSession()
            }
        } else {
            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (VoiceBiometricsEngine.state.value.isEnrolling) {
                VoiceBiometricsEngine.cancelActiveEnrollment()
            }
        }
    }

    val handleClose: () -> Unit = {
        if (VoiceBiometricsEngine.state.value.isEnrolling) {
            VoiceBiometricsEngine.cancelActiveEnrollment()
        }
        if (VoiceBiometricsEngine.state.value.isEnrollmentCompletedSuccess) {
            VoiceBiometricsEngine.dismissEnrollmentSuccessState()
        }
        onDismiss()
    }

    Dialog(
        onDismissRequest = handleClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(onBack = handleClose)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF061B11),
                            ObsidianBackground,
                            Color(0xFF010202)
                        ),
                        radius = 1250f
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 600.dp)
                    .align(Alignment.Center)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. Top Navigation & Step Pill Bar
                VoiceMatchTopBar(
                    speakerName = speakerName,
                    isOwnerBoss = isOwnerBoss,
                    bioState = bioState,
                    onClose = handleClose
                )

                Spacer(modifier = Modifier.height(14.dp))

                // 2. Gemini-style Segmented Horizontal Step Bars
                VoiceMatchSegmentedProgress(
                    totalSteps = bioState.enrollmentTotalSteps.coerceAtLeast(if (isOwnerBoss) 5 else 3),
                    currentStepIndex = bioState.enrollmentStepIndex,
                    matchedWords = bioState.matchedWordCount,
                    totalWords = bioState.currentStepWords.size,
                    isAllCompleted = bioState.isEnrollmentCompletedSuccess,
                    isStepCompleted = bioState.isStepJustCompleted
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 3. Main Content Area (Permission Prompt / Active Word-by-Word Stage / Completion Celebration)
                when {
                    !hasMicPermission -> {
                        VoiceMatchMicPermissionCard(
                            onGrantClick = { micPermLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    bioState.isEnrollmentCompletedSuccess -> {
                        VoiceMatchSuccessStage(
                            speakerName = speakerName,
                            isOwnerBoss = isOwnerBoss,
                            bioState = bioState,
                            onRetrain = {
                                VoiceBiometricsEngine.dismissEnrollmentSuccessState()
                                startVoiceMatchSession()
                            },
                            onDone = handleClose,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    else -> {
                        VoiceMatchActivePhraseStage(
                            bioState = bioState,
                            onRetryStep = { VoiceBiometricsEngine.retryCurrentEnrollmentStep() },
                            onNextStep = { VoiceBiometricsEngine.skipOrAdvanceEnrollmentStep(context) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceMatchTopBar(
    speakerName: String,
    isOwnerBoss: Boolean,
    bioState: VoiceBiometricsState,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        IconButton(
            onClick = onClose,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(ObsidianCard)
                .border(1.dp, EmeraldSuccess.copy(alpha = 0.25f), CircleShape)
                .testTag("voice_match_close_button")
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "ভয়েস ম্যাচ বন্ধ করুন",
                tint = Color.White,
                modifier = Modifier.size(20.dp)
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = EmeraldSuccess,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "ভয়েস ম্যাচ • Voice Match",
                    color = Color.White,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = if (isOwnerBoss) "মালিক / বস ভয়েস লক" else "বক্তা পরিচিতি: $speakerName",
                color = VoiceMatchMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Surface(
            color = if (bioState.isEnrollmentCompletedSuccess) {
                EmeraldSuccess.copy(alpha = 0.22f)
            } else {
                ObsidianCard
            },
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(
                1.dp,
                if (bioState.isEnrollmentCompletedSuccess) EmeraldSuccess else EmeraldSuccess.copy(alpha = 0.45f)
            )
        ) {
            Text(
                text = if (bioState.isEnrollmentCompletedSuccess) {
                    "সম্পন্ন ✓"
                } else {
                    "ধাপ ${bioState.enrollmentStepIndex + 1}/${bioState.enrollmentTotalSteps.coerceAtLeast(1)}"
                },
                color = EmeraldSuccess,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
            )
        }
    }
}

@Composable
private fun VoiceMatchSegmentedProgress(
    totalSteps: Int,
    currentStepIndex: Int,
    matchedWords: Int,
    totalWords: Int,
    isAllCompleted: Boolean,
    isStepCompleted: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (i in 0 until totalSteps) {
            val targetFill = when {
                isAllCompleted -> 1f
                i < currentStepIndex -> 1f
                i == currentStepIndex && isStepCompleted -> 1f
                i == currentStepIndex -> {
                    val wordFrac = if (totalWords > 0) matchedWords.toFloat() / totalWords.toFloat() else 0f
                    (0.12f + wordFrac * 0.88f).coerceIn(0.12f, 1f)
                }
                else -> 0f
            }
            val animatedFill by animateFloatAsState(
                targetValue = targetFill,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                label = "stepSegment_$i"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(4.5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(VoiceMatchTrackDark)
            ) {
                if (animatedFill > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedFill)
                            .height(4.5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                if (i == currentStepIndex && !isAllCompleted && !isStepCompleted) {
                                    Brush.horizontalGradient(listOf(EmeraldSuccess, Color.White))
                                } else {
                                    Brush.horizontalGradient(listOf(EmeraldSuccess, ElectricCyan))
                                }
                            )
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceMatchActivePhraseStage(
    bioState: VoiceBiometricsState,
    onRetryStep: () -> Unit,
    onNextStep: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Upper Tone Pill + Instruction
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(top = 6.dp)
        ) {
            Surface(
                color = EmeraldSuccess.copy(alpha = 0.14f),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.45f))
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        tint = EmeraldSuccess,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = bioState.enrollmentStepToneLabelBn.ifBlank { "স্বাভাবিক কণ্ঠ" },
                        color = EmeraldSuccess,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "নিচের কথাটি স্পষ্টভাবে বলুন — প্রতিটি শব্দ বললে সাদা হয়ে উঠবে",
                color = VoiceMatchMuted,
                fontSize = 12.2.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 10.dp)
            )
        }

        // Center Hero Word-by-Word White Illumination Card
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(vertical = 12.dp)
        ) {
            AnimatedContent(
                targetState = bioState.enrollmentStepIndex,
                transitionSpec = {
                    (slideInHorizontally(animationSpec = tween(320)) { it / 2 } + fadeIn(tween(260)))
                        .togetherWith(slideOutHorizontally(animationSpec = tween(260)) { -it / 2 } + fadeOut(tween(200)))
                },
                label = "voiceMatchPhraseTransition"
            ) { stepIdx ->
                val words = bioState.currentStepWords.ifEmpty {
                    bioState.currentCalibrationSentenceBn.split(Regex("\\s+")).filter { it.isNotBlank() }
                }
                val flags = bioState.matchedWordFlags
                val matchedCount = bioState.matchedWordCount

                Surface(
                    color = ObsidianCard.copy(alpha = 0.85f),
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(
                        width = if (bioState.isStepJustCompleted) 1.6.dp else 1.dp,
                        color = if (bioState.isStepJustCompleted) {
                            EmeraldSuccess
                        } else {
                            EmeraldSuccess.copy(alpha = 0.28f)
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("voice_match_phrase_card_$stepIdx")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 30.dp)
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            words.forEachIndexed { idx, word ->
                                val isMatched = bioState.isStepJustCompleted || flags.getOrElse(idx) { false }
                                val isCurrentNext = !isMatched && idx == matchedCount

                                VoiceMatchWordChip(
                                    word = word,
                                    isMatchedWhite = isMatched,
                                    isNextTarget = isCurrentNext
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        // Word progress counter / Step complete check badge
                        AnimatedVisibility(
                            visible = bioState.isStepJustCompleted,
                            enter = scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(),
                            exit = scaleOut() + fadeOut()
                        ) {
                            Surface(
                                color = EmeraldSuccess.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.7f))
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "ধাপ সম্পন্ন",
                                        tint = EmeraldSuccess,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "চমৎকার! কণ্ঠস্বর গৃহীত হয়েছে ✓",
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = !bioState.isStepJustCompleted,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            Text(
                                text = "$matchedCount / ${words.size.coerceAtLeast(1)} শব্দ মিলেছে",
                                color = if (matchedCount > 0) EmeraldSuccess else VoiceMatchMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Live heard speech preview pill
            if (bioState.liveRecognizedWordsText.isNotBlank()) {
                Surface(
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.25f))
                ) {
                    Text(
                        text = "🎙️ \"${bioState.liveRecognizedWordsText}\"",
                        color = Color(0xFFD6F5E3),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            } else {
                Text(
                    text = bioState.enrollmentStatusHintBn,
                    color = VoiceMatchMuted,
                    fontSize = 11.5.sp,
                    textAlign = TextAlign.Center
                )
            }
        }

        // Bottom Gemini-style Reactive Listening Orb + Live Acoustic Telemetry + Controls
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
        ) {
            GeminiReactiveListeningOrb(
                rmsLevel = bioState.liveVoiceRmsLevel,
                isStepCompleted = bioState.isStepJustCompleted,
                isSpeaking = bioState.isCurrentlySpeaking || bioState.liveVoiceRmsLevel > 0.16f
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Live Deep Acoustic Telemetry Chips (Pitch, Gender, Anti-Spoof)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                VoiceMatchTelemetryPill(
                    label = if (bioState.currentPitchHz > 0) "${bioState.currentPitchHz} Hz" else "স্ক্যান হচ্ছে"
                )
                VoiceMatchTelemetryPill(
                    label = bioState.detectedGender.labelBn
                )
                VoiceMatchTelemetryPill(
                    label = "Live ${bioState.antiSpoofLivenessScore}%"
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Action Buttons: Retry current phrase / Advance to next phrase
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onRetryStep,
                    enabled = !bioState.isStepJustCompleted,
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("voice_match_retry_step_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "আবার বলুন",
                        tint = Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "আবার বলুন",
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Button(
                    onClick = onNextStep,
                    enabled = !bioState.isStepJustCompleted,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldSuccess.copy(alpha = 0.18f),
                        contentColor = EmeraldSuccess,
                        disabledContainerColor = ObsidianSurface
                    ),
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("voice_match_next_step_button")
                ) {
                    Text(
                        text = "পরের ধাপ",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "পরের ধাপে যান",
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun VoiceMatchWordChip(
    word: String,
    isMatchedWhite: Boolean,
    isNextTarget: Boolean
) {
    val wordColor by animateColorAsState(
        targetValue = when {
            isMatchedWhite -> Color.White
            isNextTarget -> VoiceMatchNextWord
            else -> VoiceMatchDimWord
        },
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "wordColor"
    )
    val wordScale by animateFloatAsState(
        targetValue = if (isMatchedWhite) 1.05f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "wordScale"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.scale(wordScale)
    ) {
        Text(
            text = word,
            style = TextStyle(
                color = wordColor,
                fontSize = 27.sp,
                fontWeight = if (isMatchedWhite) FontWeight.ExtraBold else FontWeight.Bold,
                lineHeight = 35.sp,
                shadow = if (isMatchedWhite) {
                    Shadow(
                        color = Color.White.copy(alpha = 0.55f),
                        offset = Offset.Zero,
                        blurRadius = 14f
                    )
                } else {
                    null
                }
            )
        )
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .width(if (isMatchedWhite) 26.dp else if (isNextTarget) 18.dp else 0.dp)
                .height(2.5.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    when {
                        isMatchedWhite -> Color.White.copy(alpha = 0.9f)
                        isNextTarget -> EmeraldSuccess.copy(alpha = 0.75f)
                        else -> Color.Transparent
                    }
                )
        )
    }
}

@Composable
private fun GeminiReactiveListeningOrb(
    rmsLevel: Float,
    isStepCompleted: Boolean,
    isSpeaking: Boolean
) {
    val infiniteTransition = rememberInfiniteTransition(label = "voiceMatchOrbPulse")
    val idleBreath by infiniteTransition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1350, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "idleBreath"
    )
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "wavePhase"
    )

    val animatedRms by animateFloatAsState(
        targetValue = rmsLevel.coerceIn(0.08f, 1f),
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "orbRms"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(126.dp)
    ) {
        // Outer reactive acoustic halo rings
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.30f
            val outerScale = if (isSpeaking) (1.0f + animatedRms * 0.58f) else idleBreath
            val ringColor = if (isStepCompleted) EmeraldSuccess else ElectricCyan

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = 0.34f * outerScale.coerceAtMost(1.3f)),
                        ringColor.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = baseRadius * 1.65f * outerScale
                ),
                radius = baseRadius * 1.65f * outerScale,
                center = center
            )

            drawCircle(
                color = EmeraldSuccess.copy(alpha = if (isSpeaking) 0.45f else 0.22f),
                radius = baseRadius * 1.24f * (0.96f + animatedRms * 0.24f),
                center = center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6.dp.toPx())
            )
        }

        // Core Glowing Orb
        Surface(
            color = if (isStepCompleted) EmeraldSuccess else Color(0xFF072315),
            shape = CircleShape,
            border = BorderStroke(
                width = 2.dp,
                color = if (isStepCompleted) Color.White else EmeraldSuccess
            ),
            modifier = Modifier
                .size(74.dp)
                .scale(if (isStepCompleted) 1.06f else (0.98f + animatedRms * 0.08f))
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isStepCompleted) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "ধাপ সম্পন্ন",
                        tint = Color.Black,
                        modifier = Modifier.size(34.dp)
                    )
                } else {
                    // 5-Bar Live Equalizer inside Orb
                    Canvas(modifier = Modifier.size(36.dp, 26.dp)) {
                        val barCount = 5
                        val slotW = size.width / barCount
                        val barW = slotW * 0.52f
                        val gap = (slotW - barW) / 2f
                        for (i in 0 until barCount) {
                            val centerWeight = 1f - abs(i - 2) * 0.24f
                            val phaseBoost = if (i % 2 == 0) wavePhase else (1f - wavePhase)
                            val frac = (0.24f + animatedRms * 0.72f * centerWeight + phaseBoost * 0.16f)
                                .coerceIn(0.18f, 1f)
                            val barH = size.height * frac
                            val top = (size.height - barH) / 2f
                            val left = i * slotW + gap
                            drawRoundRect(
                                color = if (i == 2) Color.White else EmeraldSuccess,
                                topLeft = Offset(left, top),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceMatchTelemetryPill(label: String) {
    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.22f))
    ) {
        Text(
            text = label,
            color = VoiceMatchMuted,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceMatchSuccessStage(
    speakerName: String,
    isOwnerBoss: Boolean,
    bioState: VoiceBiometricsState,
    onRetrain: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(EmeraldSuccess.copy(alpha = 0.16f))
                    .border(2.dp, EmeraldSuccess, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = "ভয়েস ম্যাচ সম্পন্ন",
                    tint = EmeraldSuccess,
                    modifier = Modifier.size(48.dp)
                )
            }

            Text(
                text = "ভয়েস ম্যাচ সম্পন্ন হয়েছে!",
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )

            Text(
                text = if (isOwnerBoss) {
                    "আর্চার এখন আপনার কণ্ঠ নিখুঁতভাবে চিনতে পারবে এবং আপনাকে 'স্যার' বলে সম্বোধন করবে।"
                } else {
                    "'$speakerName'-এর কণ্ঠ প্রোফাইল সফলভাবে সংরক্ষণ করা হয়েছে।"
                },
                color = VoiceMatchMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                lineHeight = 19.sp,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            if (bioState.enrollmentCompletedSummaryBn.isNotBlank()) {
                Surface(
                    color = ObsidianCard,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = bioState.enrollmentCompletedSummaryBn,
                        color = Color(0xFFD6F5E3),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                VoiceMatchFeatureBadge("32D ডিপ ভয়েসপ্রিন্ট")
                VoiceMatchFeatureBadge("${bioState.detectedGender.labelBn} • ${bioState.currentPitchHz}Hz")
                if (isOwnerBoss) {
                    VoiceMatchFeatureBadge("৫ লেয়ার ভয়েস লক")
                    VoiceMatchFeatureBadge("অটো-লার্নিং চালু")
                }
                VoiceMatchFeatureBadge("অ্যান্টি-স্পুফ শিল্ড")
                VoiceMatchFeatureBadge("Google Drive সিঙ্ক")
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Button(
                onClick = onDone,
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldSuccess,
                    contentColor = Color.Black
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("voice_match_done_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "সম্পন্ন করুন",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            OutlinedButton(
                onClick = onRetrain,
                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.4f)),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("voice_match_retrain_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = EmeraldSuccess,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "আবার নতুন করে ট্রেনিং দিন",
                    color = EmeraldSuccess,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun VoiceMatchFeatureBadge(text: String) {
    Surface(
        color = EmeraldSuccess.copy(alpha = 0.12f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.35f))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = null,
                tint = EmeraldSuccess,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = text,
                color = Color.White,
                fontSize = 10.8.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun VoiceMatchMicPermissionCard(
    onGrantClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(84.dp)
                .clip(CircleShape)
                .background(EmeraldSuccess.copy(alpha = 0.14f))
                .border(1.5.dp, EmeraldSuccess, CircleShape)
        ) {
            Icon(
                imageVector = Icons.Default.Mic,
                contentDescription = "মাইক্রোফোন অনুমতি",
                tint = EmeraldSuccess,
                modifier = Modifier.size(38.dp)
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "ভয়েস ম্যাচ শুরু করতে মাইক্রোফোন অনুমতি দিন",
            color = Color.White,
            fontSize = 16.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "আপনার কণ্ঠ চেনার জন্য এবং প্রতিটি শব্দ সাদা হয়ে উঠতে মাইক্রোফোন চালু থাকা প্রয়োজন।",
            color = VoiceMatchMuted,
            fontSize = 12.5.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onGrantClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = EmeraldSuccess,
                contentColor = Color.Black
            ),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .height(48.dp)
                .testTag("voice_match_grant_mic_button")
        ) {
            Text(
                text = "মাইক্রোফোন অনুমতি দিন",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}
