package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.service.AntiSpoofMode
import com.example.service.DetectedSpeakerGender
import com.example.service.SpeakerRole
import com.example.service.VoiceBiometricsEngine
import com.example.service.VoiceBiometricsState
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceVariant
import com.example.ui.theme.PulseRose

private val FemaleAccentPink = Color(0xFFF472B6)
private val BioDividerDark = Color(0xFF163222)
private val BioMutedSlate = Color(0xFF8FA89B)

@Composable
fun AnimatedVoiceWaveformCanvas(
    bars: List<Float>,
    accentColor: Color,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val barCount = bars.size.coerceAtLeast(1)
    val animatedHeights = bars.mapIndexed { idx, value ->
        val animated by animateFloatAsState(
            targetValue = if (isActive) value.coerceIn(0.10f, 1f) else (0.12f + (idx % 3) * 0.04f),
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMediumLow
            ),
            label = "waveBar_$idx"
        )
        animated
    }

    Canvas(modifier = modifier) {
        val totalWidth = size.width
        val totalHeight = size.height
        val slotWidth = totalWidth / barCount
        val barWidth = (slotWidth * 0.56f).coerceAtLeast(2.5f)
        val gap = (slotWidth - barWidth) / 2f

        for (i in 0 until barCount) {
            val frac = animatedHeights.getOrElse(i) { 0.1f }
            val barH = (totalHeight * frac).coerceAtLeast(4f)
            val top = (totalHeight - barH) / 2f
            val left = i * slotWidth + gap
            val barAlpha = if (isActive) (0.55f + 0.45f * frac) else 0.35f
            drawRoundRect(
                color = accentColor.copy(alpha = barAlpha),
                topLeft = Offset(left, top),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
            )
        }
    }
}

@Composable
fun SpeakerConfidenceRing(
    percent: Int,
    accentColor: Color,
    ringSize: Dp = 40.dp,
    modifier: Modifier = Modifier
) {
    val animProgress by animateFloatAsState(
        targetValue = (percent.coerceIn(0, 100)) / 100f,
        animationSpec = spring(stiffness = Spring.StiffnessLow),
        label = "confidenceRing"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(ringSize)
    ) {
        Canvas(modifier = Modifier.size(ringSize)) {
            val stroke = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
            drawArc(
                color = ObsidianSurfaceVariant,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                style = stroke
            )
            drawArc(
                color = accentColor,
                startAngle = -90f,
                sweepAngle = 360f * animProgress,
                useCenter = false,
                style = stroke
            )
        }
        Text(
            text = if (percent > 0) "$percent%" else "--",
            color = accentColor,
            fontSize = if (ringSize >= 50.dp) 12.sp else 9.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable
fun UpgradedVoiceBiometricsHudBar(
    onOpenDetailSheet: (initialTab: Int) -> Unit,
    onQuickBossEnroll: () -> Unit,
    onQuickGuestEnroll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bioState by VoiceBiometricsEngine.state.collectAsState()

    val accentColor by animateColorAsState(
        targetValue = when {
            bioState.isSuspectedSpoof -> PulseRose
            bioState.isEnrolling || bioState.isNoiseCalibrating -> AmberWarning
            bioState.isOwnerBossVerified && bioState.hasOwnerBossProfile -> EmeraldSuccess
            bioState.detectedGender == DetectedSpeakerGender.FEMALE -> FemaleAccentPink
            bioState.detectedGender == DetectedSpeakerGender.CHILD -> AmberWarning
            else -> ElectricCyan
        },
        label = "hudAccentColor"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(ObsidianCard, ObsidianSurface)
                )
            )
            .border(1.1.dp, accentColor.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
            .clickable { onOpenDetailSheet(0) }
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("hud_voice_biometrics_pill")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Left: Live Multi-Band Waveform Box
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ObsidianBackground)
                    .border(1.dp, accentColor.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                AnimatedVoiceWaveformCanvas(
                    bars = bioState.waveformBars.take(10),
                    accentColor = accentColor,
                    isActive = bioState.isCurrentlySpeaking || bioState.isEnrolling || bioState.isNoiseCalibrating,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                )
            }

            // Center: Identity + Gender/Address Pill + Acoustic Telemetry
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val speakerTitle = when {
                        bioState.isSuspectedSpoof -> "🚫 রেকর্ডেড/স্পিকার ব্লকড!"
                        bioState.isEnrolling -> "🎙️ ডিপ স্ক্যান (${bioState.enrollmentStepIndex + 1}/${bioState.enrollmentTotalSteps})"
                        bioState.isNoiseCalibrating -> "🎛️ নয়েজ ক্যালিব্রেট হচ্ছে..."
                        bioState.isOwnerBossVerified && bioState.hasOwnerBossProfile -> "👑 ${bioState.activeSpeakerName}"
                        bioState.detectedGender == DetectedSpeakerGender.FEMALE -> "👩 ${bioState.activeSpeakerName}"
                        bioState.detectedGender == DetectedSpeakerGender.CHILD -> "🧒 ${bioState.activeSpeakerName}"
                        else -> "👨 ${bioState.activeSpeakerName}"
                    }
                    Text(
                        text = speakerTitle,
                        color = accentColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        color = accentColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (bioState.isSuspectedSpoof) "SPOOF" else "সম্বোধন: ${bioState.recommendedBanglaAddress}",
                            color = accentColor,
                            fontSize = 8.8.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = buildString {
                        append(bioState.detectedGender.labelBn)
                        if (bioState.genderConfidencePercent > 0) append(" ${bioState.genderConfidencePercent}%")
                        if (bioState.currentPitchHz > 0) append(" • ${bioState.currentPitchHz}Hz")
                        append(" • Live ${bioState.antiSpoofLivenessScore}%")
                        if (bioState.isAutoLearningEnabled && bioState.bossAutoLearnCount > 0) {
                            append(" • ⚡${bioState.bossAutoLearnCount}x")
                        }
                    },
                    color = BioMutedSlate,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Right: Confidence Ring
            SpeakerConfidenceRing(
                percent = if (bioState.isSuspectedSpoof) bioState.antiSpoofLivenessScore else bioState.similarityScorePercent,
                accentColor = accentColor,
                ringSize = 36.dp
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Action Pills Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onQuickBossEnroll,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (bioState.hasOwnerBossProfile) EmeraldSuccess.copy(alpha = 0.92f) else ElectricCyan,
                    contentColor = Color.Black
                ),
                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(32.dp)
                    .testTag("enroll_boss_voice_lock_button")
            ) {
                Icon(
                    imageVector = if (bioState.hasOwnerBossProfile) Icons.Default.VerifiedUser else Icons.Default.Lock,
                    contentDescription = "মালিকের ৫-ধাপ ভয়েস লক",
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (bioState.isEnrolling && bioState.enrollmentIsOwnerBoss) {
                        "ধাপ ${bioState.enrollmentStepIndex + 1}/${bioState.enrollmentTotalSteps} (${bioState.enrollmentProgressPercent}%)"
                    } else if (bioState.hasOwnerBossProfile) {
                        "মালিক লকড ✓"
                    } else {
                        "৫-ধাপ ভয়েস লক"
                    },
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            OutlinedButton(
                onClick = onQuickGuestEnroll,
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.65f)),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(32.dp)
                    .testTag("enroll_guest_voice_button")
            ) {
                Icon(
                    imageVector = Icons.Default.PersonAdd,
                    contentDescription = "নতুন বক্তা যোগ করুন",
                    tint = ElectricCyan,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "বক্তা (${bioState.enrolledProfiles.size})",
                    color = ElectricCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            OutlinedButton(
                onClick = { onOpenDetailSheet(0) },
                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.65f)),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(32.dp)
                    .testTag("open_biometrics_detail_sheet_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = "বিস্তারিত বায়োমেট্রিক্স প্যানেল খুলুন",
                    tint = EmeraldSuccess,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "প্যানেল",
                    color = EmeraldSuccess,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        if (bioState.isEnrolling && bioState.currentCalibrationSentenceBn.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                color = ObsidianBackground,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onQuickBossEnroll() }
            ) {
                Text(
                    text = "🎙️ ভয়েস ম্যাচ (ধাপ ${bioState.enrollmentStepIndex + 1}/${bioState.enrollmentTotalSteps} • ${bioState.matchedWordCount}/${bioState.currentStepWords.size.coerceAtLeast(1)} শব্দ): \"${bioState.currentCalibrationSentenceBn}\"",
                    color = Color.White,
                    fontSize = 10.4.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }

        if (bioState.lastSecurityGateEventBn.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = bioState.lastSecurityGateEventBn,
                color = if (bioState.isSuspectedSpoof || bioState.lastSecurityGateEventBn.contains("ব্লক") || bioState.lastSecurityGateEventBn.contains("দুঃখিত")) {
                    PulseRose
                } else {
                    Color(0xFFA7F3D0)
                },
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceBiometricsDetailSheet(
    initialTab: Int = 0,
    onSpeakStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val bioState by VoiceBiometricsEngine.state.collectAsState()
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 2)) }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeVoiceMatchTarget by remember { mutableStateOf<Triple<String, Boolean, DetectedSpeakerGender?>?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ObsidianBackground,
        contentColor = Color.White,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 600.dp)
                .align(Alignment.CenterHorizontally)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(EmeraldSuccess.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = "ডিপ ভয়েস বায়োমেট্রিক্স",
                            tint = EmeraldSuccess,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "ডিপ ভয়েস বায়োমেট্রিক্স v2.0",
                            color = Color.White,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Gemini ভয়েস ম্যাচ • ছেলে / মেয়ে / শিশু • অ্যান্টি-স্পুফ",
                            color = BioMutedSlate,
                            fontSize = 10.2.sp
                        )
                    }
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_biometrics_sheet_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "বন্ধ করুন",
                        tint = Color(0xFFCBD5E1)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Segmented Tab Switcher
            val tabs = listOf("লাইভ ইঞ্জিন", "বক্তা ও রোল", "অ্যান্টি-স্পুফ ও লগ")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ObsidianSurface)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tabs.forEachIndexed { idx, label ->
                    val isSelected = selectedTab == idx
                    Surface(
                        color = if (isSelected) EmeraldSuccess.copy(alpha = 0.2f) else Color.Transparent,
                        shape = RoundedCornerShape(9.dp),
                        border = if (isSelected) BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.65f)) else null,
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { selectedTab = idx }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = label,
                                color = if (isSelected) EmeraldSuccess else BioMutedSlate,
                                fontSize = 11.2.sp,
                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (selectedTab) {
                    0 -> LiveTelemetryTab(
                        bioState = bioState,
                        onCalibrateNoise = {
                            VoiceBiometricsEngine.startTwoSecondNoiseCalibration(context) { msg ->
                                onSpeakStatus(msg)
                            }
                        },
                        onStartBossTraining = {
                            activeVoiceMatchTarget = Triple("বস", true, null)
                        },
                        onCancelTraining = {
                            VoiceBiometricsEngine.cancelActiveEnrollment()
                        },
                        onToggleAutoLearning = { enabled ->
                            VoiceBiometricsEngine.setAutoLearningEnabled(context, enabled)
                        }
                    )
                    1 -> SpeakersAndRolesTab(
                        bioState = bioState,
                        onEnrollSpeaker = { name, genderHint ->
                            val clean = name.trim().ifBlank { "মেহমান" }
                            val isBoss = clean.equals("বস", ignoreCase = true) ||
                                clean.equals("Boss", ignoreCase = true) ||
                                clean.equals("মালিক", ignoreCase = true)
                            activeVoiceMatchTarget = Triple(
                                clean,
                                isBoss,
                                genderHint.takeIf { it != DetectedSpeakerGender.UNKNOWN }
                            )
                        },
                        onChangeRole = { idOrName, role, chat, apps, sensitive ->
                            VoiceBiometricsEngine.updateSpeakerRoleAndPermissions(
                                context = context,
                                profileIdOrName = idOrName,
                                newRole = role,
                                allowGeneralChat = chat,
                                allowAppControl = apps,
                                allowSensitiveActions = sensitive
                            )
                        },
                        onDeleteProfile = { id ->
                            VoiceBiometricsEngine.deleteVoiceProfile(context, id)
                        }
                    )
                    else -> SecurityAndLogsTab(
                        bioState = bioState,
                        onToggleVoiceLock = { enabled ->
                            VoiceBiometricsEngine.setVoiceSecurityLockEnabled(context, enabled)
                        },
                        onSelectAntiSpoofMode = { mode ->
                            val msg = VoiceBiometricsEngine.setAntiSpoofMode(context, mode)
                            onSpeakStatus(msg)
                        },
                        onRecalibrateMicLiveness = {
                            val msg = VoiceBiometricsEngine.recalibrateMicLivenessBaseline(context)
                            onSpeakStatus(msg)
                        },
                        onToggleAutoLearning = { enabled ->
                            VoiceBiometricsEngine.setAutoLearningEnabled(context, enabled)
                        },
                        onClearLogs = {
                            VoiceBiometricsEngine.clearSecurityLogs(context)
                        }
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    activeVoiceMatchTarget?.let { (targetName, isBoss, genderOverride) ->
        GeminiVoiceMatchModal(
            speakerName = targetName,
            isOwnerBoss = isBoss,
            genderOverride = genderOverride,
            onCompletedSummary = { msg -> onSpeakStatus(msg) },
            onDismiss = { activeVoiceMatchTarget = null }
        )
    }
}

@Composable
private fun LiveTelemetryTab(
    bioState: VoiceBiometricsState,
    onCalibrateNoise: () -> Unit,
    onStartBossTraining: () -> Unit,
    onCancelTraining: () -> Unit,
    onToggleAutoLearning: (Boolean) -> Unit
) {
    val activeAccent = when {
        bioState.isSuspectedSpoof -> PulseRose
        bioState.isOwnerBossVerified && bioState.hasOwnerBossProfile -> EmeraldSuccess
        bioState.detectedGender == DetectedSpeakerGender.FEMALE -> FemaleAccentPink
        bioState.detectedGender == DetectedSpeakerGender.CHILD -> AmberWarning
        else -> ElectricCyan
    }

    // 1. Live Multi-Band Waveform, Gender/Formant & Polite Addressing Card
    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, activeAccent.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${bioState.activeSpeakerName} (${bioState.activeSpeakerRole.labelBn})",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "${bioState.detectedGender.labelBn} (${bioState.genderConfidencePercent}%) • F0: ${bioState.currentPitchHz}Hz • F1:${bioState.formantF1Hz} / F2:${bioState.formantF2Hz}Hz",
                        color = BioMutedSlate,
                        fontSize = 10.6.sp
                    )
                }
                Surface(
                    color = activeAccent.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, activeAccent.copy(alpha = 0.5f))
                ) {
                    Text(
                        text = "AI সম্বোধন: ${bioState.recommendedBanglaAddress}",
                        color = activeAccent,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(68.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianBackground)
                    .border(1.dp, activeAccent.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                AnimatedVoiceWaveformCanvas(
                    bars = bioState.waveformBars,
                    accentColor = activeAccent,
                    isActive = bioState.isCurrentlySpeaking || bioState.isEnrolling || bioState.isNoiseCalibrating,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                )
            }

            // Dual Match Confidence & Anti-Spoof Liveness Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SpeakerConfidenceRing(
                            percent = bioState.similarityScorePercent,
                            accentColor = activeAccent,
                            ringSize = 48.dp
                        )
                        Column {
                            Text("ম্যাচ স্কোর", color = BioMutedSlate, fontSize = 10.sp)
                            Text(
                                text = when {
                                    bioState.isSuspectedSpoof -> "ব্লকড"
                                    bioState.isOwnerBossVerified && bioState.hasOwnerBossProfile -> "মালিক ✓"
                                    bioState.isKnownEnrolledSpeaker -> "পরিচিত ✓"
                                    else -> "নতুন বক্তা"
                                },
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Surface(
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    val spoofColor = if (bioState.isSuspectedSpoof) PulseRose else EmeraldSuccess
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SpeakerConfidenceRing(
                            percent = bioState.antiSpoofLivenessScore,
                            accentColor = spoofColor,
                            ringSize = 48.dp
                        )
                        Column {
                            Text("অ্যান্টি-স্পুফ", color = BioMutedSlate, fontSize = 10.sp)
                            Text(
                                text = if (bioState.isSuspectedSpoof) "🚫 স্পিকার ব্লক!" else "লাইভ মানুষ ✓",
                                color = spoofColor,
                                fontSize = 11.2.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (bioState.isSuspectedSpoof && bioState.spoofReasonBn.isNotBlank()) {
                Surface(
                    color = PulseRose.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, PulseRose.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "🛡️ ${bioState.spoofReasonBn}",
                        color = PulseRose,
                        fontSize = 10.8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    // 2. Boss 5-Step Deep Voice Calibration Studio + Auto-Learning
    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "🔐 মালিকের ৫-ধাপ ডিপ ভয়েস স্ক্যান",
                    color = EmeraldSuccess,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Surface(
                    color = EmeraldSuccess.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = "32D + Formant",
                        color = EmeraldSuccess,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Text(
                text = "স্বাভাবিক, দ্রুত, নিচু, প্রাণবন্ত ও সিকিউরিটি—এই ৫টি আলাদা টোনে আপনার কণ্ঠ স্ক্যান করলে ছেলে, মেয়ে, শিশু ও রেকর্ডিং থেকে আপনাকে নিখুঁতভাবে আলাদা করবে:",
                color = BioMutedSlate,
                fontSize = 10.6.sp,
                lineHeight = 14.sp
            )

            VoiceBiometricsEngine.BOSS_CALIBRATION_SENTENCES.forEachIndexed { idx, sentence ->
                val activeStep = bioState.isEnrolling && bioState.enrollmentIsOwnerBoss && bioState.enrollmentStepIndex == idx
                val completedStep = bioState.isEnrolling && bioState.enrollmentIsOwnerBoss && bioState.enrollmentStepIndex > idx
                Surface(
                    color = when {
                        activeStep -> Color(0xFF0A2E1B)
                        completedStep -> Color(0xFF071D12)
                        else -> ObsidianSurface
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        when {
                            activeStep -> EmeraldSuccess
                            completedStep -> EmeraldSuccess.copy(alpha = 0.45f)
                            else -> BioDividerDark
                        }
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (completedStep) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "সম্পন্ন",
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text(
                            text = sentence,
                            color = if (activeStep) Color.White else if (completedStep) EmeraldSuccess else Color(0xFFCBD5E1),
                            fontSize = 10.8.sp,
                            fontWeight = if (activeStep) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (bioState.isEnrolling) {
                LinearProgressIndicator(
                    progress = { (bioState.enrollmentProgressPercent / 100f).coerceIn(0f, 1f) },
                    color = AmberWarning,
                    trackColor = ObsidianSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onStartBossTraining,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldSuccess,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("sheet_start_boss_calibration_button")
                ) {
                    Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (bioState.isEnrolling) {
                            "ভয়েস ম্যাচ খুলুন (${bioState.enrollmentStepIndex + 1}/${bioState.enrollmentTotalSteps})"
                        } else {
                            "Gemini ভয়েস ম্যাচ শুরু করুন (৫ ধাপ)"
                        },
                        fontSize = 11.8.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                if (bioState.isEnrolling) {
                    OutlinedButton(
                        onClick = onCancelTraining,
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("বাতিল", color = PulseRose, fontWeight = FontWeight.Bold)
                    }
                }
            }

            HorizontalDivider(color = BioDividerDark)

            // Auto-Learning Boss Voice Profile Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                    Column {
                        Text(
                            text = "অটো-লার্নিং ভয়েস আপডেট (${bioState.bossAutoLearnCount}x)",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "মালিক প্রতিবার কথা বললে কণ্ঠ প্রোফাইল নিজে থেকেই আরও নিখুঁত হবে",
                            color = BioMutedSlate,
                            fontSize = 9.8.sp
                        )
                    }
                }
                Switch(
                    checked = bioState.isAutoLearningEnabled,
                    onCheckedChange = onToggleAutoLearning,
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = EmeraldSuccess)
                )
            }
        }
    }

    // 3. Adaptive Noise Filter & SNR Calibration Card
    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.32f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "🎛️ অ্যাডাপটিভ রুম নয়েজ ফিল্টার ও SNR",
                    color = ElectricCyan,
                    fontSize = 12.2.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "রুম নয়েজ: ${bioState.noiseFloorRms.toInt()} RMS • সিগন্যাল SNR: ${bioState.snrDb}dB • সুইচ: ${bioState.speakerSwitchCount}",
                    color = Color(0xFFCBD5E1),
                    fontSize = 10.4.sp
                )
            }
            Button(
                onClick = onCalibrateNoise,
                enabled = !bioState.isNoiseCalibrating && !bioState.isEnrolling,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .height(42.dp)
                    .testTag("calibrate_noise_floor_button")
            ) {
                Text(
                    text = if (bioState.isNoiseCalibrating) "মাপা হচ্ছে..." else "২সে. ক্যালিব্রেট",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SpeakersAndRolesTab(
    bioState: VoiceBiometricsState,
    onEnrollSpeaker: (String, DetectedSpeakerGender) -> Unit,
    onChangeRole: (String, SpeakerRole, Boolean, Boolean, Boolean) -> Unit,
    onDeleteProfile: (String) -> Unit
) {
    var guestNameInput by remember { mutableStateOf("") }
    var selectedGenderHint by remember { mutableStateOf(DetectedSpeakerGender.UNKNOWN) }

    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "➕ নতুন বক্তার কণ্ঠ এনরোল করুন (ছেলে / মেয়ে / শিশু)",
                color = EmeraldSuccess,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "নাম লিখে রেকর্ড করুন—অথবা অটো মোডে রাখলে ইঞ্জিন নিজেই ছেলে/মেয়ে/শিশু শনাক্ত করে ভদ্র সম্বোধন সেট করবে:",
                color = BioMutedSlate,
                fontSize = 10.5.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = guestNameInput,
                    onValueChange = { guestNameInput = it },
                    placeholder = { Text("যেমন: সিয়াম, মীম, রাহাত", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = {
                        onEnrollSpeaker(guestNameInput, selectedGenderHint)
                        guestNameInput = ""
                    },
                    enabled = !bioState.isEnrolling,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldSuccess,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("রেকর্ড", fontWeight = FontWeight.ExtraBold)
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val genderOptions = listOf(
                    DetectedSpeakerGender.UNKNOWN to "অটো শনাক্ত",
                    DetectedSpeakerGender.MALE to "👨 ছেলে (ভাইয়া)",
                    DetectedSpeakerGender.FEMALE to "👩 মেয়ে (আপু)",
                    DetectedSpeakerGender.CHILD to "🧒 শিশু (বাবু)"
                )
                genderOptions.forEach { (g, label) ->
                    FilterChip(
                        selected = selectedGenderHint == g,
                        onClick = { selectedGenderHint = g },
                        label = { Text(label, fontSize = 10.2.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EmeraldSuccess.copy(alpha = 0.22f),
                            selectedLabelColor = EmeraldSuccess
                        )
                    )
                }
            }
        }
    }

    if (bioState.enrolledProfiles.isEmpty()) {
        Surface(
            color = ObsidianSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Mic, contentDescription = null, tint = BioMutedSlate, modifier = Modifier.size(32.dp))
                Text(
                    text = "এখনো কোনো ভয়েস প্রোফাইল সেভ করা হয়নি",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "প্রথমে 'লাইভ ইঞ্জিন' ট্যাব থেকে মালিকের ৫-ধাপ ডিপ ভয়েস স্ক্যান সম্পন্ন করুন।",
                    color = BioMutedSlate,
                    fontSize = 11.sp
                )
            }
        }
    } else {
        bioState.enrolledProfiles.forEach { profile ->
            Surface(
                color = ObsidianCard,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(
                    1.dp,
                    if (profile.isOwnerBoss) EmeraldSuccess.copy(alpha = 0.65f) else BioDividerDark
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${profile.speakerName} • ${profile.gender.labelBn} (${profile.meanPitchHz.toInt()}Hz • ${profile.stepEmbeddings.size.coerceAtLeast(1)} লেয়ার)",
                                color = if (profile.isOwnerBoss) EmeraldSuccess else Color.White,
                                fontSize = 13.2.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "${profile.speakingStyleSummaryBn}${if (profile.autoLearnUpdates > 0) " • ⚡ Auto-Learn ${profile.autoLearnUpdates}x" else ""}",
                                color = BioMutedSlate,
                                fontSize = 10.3.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { onDeleteProfile(profile.id) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "প্রোফাইল মুছুন",
                                tint = PulseRose
                            )
                        }
                    }

                    Text("রোল নির্বাচন:", color = Color(0xFFCBD5E1), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val selectableRoles = if (profile.isOwnerBoss) {
                            listOf(SpeakerRole.OWNER_BOSS)
                        } else {
                            listOf(SpeakerRole.TRUSTED_FAMILY, SpeakerRole.GUEST_FRIEND, SpeakerRole.RESTRICTED_CHILD)
                        }
                        selectableRoles.forEach { role ->
                            val selected = profile.role == role
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    onChangeRole(
                                        profile.id,
                                        role,
                                        role.defaultGeneralChat,
                                        role.defaultAppControl,
                                        role.defaultSensitiveActions
                                    )
                                },
                                label = { Text(role.labelBn, fontSize = 10.5.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = EmeraldSuccess.copy(alpha = 0.22f),
                                    selectedLabelColor = EmeraldSuccess
                                )
                            )
                        }
                    }

                    if (!profile.isOwnerBoss) {
                        HorizontalDivider(color = BioDividerDark)
                        PermissionToggleRow(
                            label = "সাধারণ কথাবার্তা ও চ্যাট",
                            checked = profile.allowGeneralChat,
                            onCheckedChange = { v ->
                                onChangeRole(profile.id, profile.role, v, profile.allowAppControl, profile.allowSensitiveActions)
                            }
                        )
                        PermissionToggleRow(
                            label = "সাধারণ অ্যাপ খোলা (YouTube/Browser)",
                            checked = profile.allowAppControl,
                            onCheckedChange = { v ->
                                onChangeRole(profile.id, profile.role, profile.allowGeneralChat, v, profile.allowSensitiveActions)
                            }
                        )
                        PermissionToggleRow(
                            label = "সংবেদনশীল আদেশ (মেসেজ/কল/OTP)",
                            checked = profile.allowSensitiveActions,
                            onCheckedChange = { v ->
                                onChangeRole(profile.id, profile.role, profile.allowGeneralChat, profile.allowAppControl, v)
                            }
                        )
                    } else {
                        Text(
                            text = "✓ মালিকের কণ্ঠে 'স্যার/বস' সম্বোধন ও আনলিমিটেড ফুল এক্সেস সক্রিয়",
                            color = EmeraldSuccess,
                            fontSize = 10.6.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color(0xFFE2E8F0),
            fontSize = 11.5.sp,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = EmeraldSuccess)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SecurityAndLogsTab(
    bioState: VoiceBiometricsState,
    onToggleVoiceLock: (Boolean) -> Unit,
    onSelectAntiSpoofMode: (AntiSpoofMode) -> Unit,
    onRecalibrateMicLiveness: () -> Unit,
    onToggleAutoLearning: (Boolean) -> Unit,
    onClearLogs: () -> Unit
) {
    Surface(
        color = ObsidianCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                    Column {
                        Text("মালিকের ভয়েস সিকিউরিটি গেট", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        Text("মালিকের কণ্ঠ ছাড়া মেসেজ, কল, OTP ও ব্যাংক অ্যাপ ব্লক থাকবে", color = BioMutedSlate, fontSize = 10.sp)
                    }
                }
                Switch(
                    checked = bioState.isVoiceSecurityLockEnabled,
                    onCheckedChange = onToggleVoiceLock,
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = EmeraldSuccess)
                )
            }

            HorizontalDivider(color = BioDividerDark)

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Shield, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "অ্যান্টি-স্পুফিং শিল্ড (${bioState.antiSpoofMode.labelBn})",
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = bioState.antiSpoofMode.descBn,
                            color = BioMutedSlate,
                            fontSize = 10.sp
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AntiSpoofMode.entries.forEach { mode ->
                        val isSelected = bioState.antiSpoofMode == mode
                        val chipAccent = when (mode) {
                            AntiSpoofMode.SMART_BALANCED -> EmeraldSuccess
                            AntiSpoofMode.WARN_ONLY -> ElectricCyan
                            AntiSpoofMode.HIGH_SECURITY -> AmberWarning
                        }
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectAntiSpoofMode(mode) },
                            label = {
                                Text(
                                    text = mode.labelBn,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = chipAccent.copy(alpha = 0.22f),
                                selectedLabelColor = chipAccent,
                                labelColor = BioMutedSlate
                            ),
                            modifier = Modifier.testTag("antispoof_mode_${mode.id.lowercase()}")
                        )
                    }
                }
                OutlinedButton(
                    onClick = onRecalibrateMicLiveness,
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.55f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .testTag("recalibrate_mic_liveness_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Mic,
                        contentDescription = "মাইক লাইভনেস বেসলাইন রিসেট",
                        tint = EmeraldSuccess,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "মাইক লাইভনেস রিসেট / রি-ক্যালিব্রেট (আসল ভয়েস ফিক্স)",
                        color = EmeraldSuccess,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            HorizontalDivider(color = BioDividerDark)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    Column {
                        Text("অটো-লার্নিং ভয়েস আপডেট", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        Text("হাই-কনফিডেন্সে মালিকের কণ্ঠ নিজেই আরও নিখুঁত করবে (${bioState.bossAutoLearnCount}x)", color = BioMutedSlate, fontSize = 10.sp)
                    }
                }
                Switch(
                    checked = bioState.isAutoLearningEnabled,
                    onCheckedChange = onToggleAutoLearning,
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.Black, checkedTrackColor = EmeraldSuccess)
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "সিকিউরিটি ও স্পুফিং লগ (${bioState.securityLogs.size})",
            color = Color(0xFFCBD5E1),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
        if (bioState.securityLogs.isNotEmpty()) {
            TextButton(onClick = onClearLogs) {
                Text("সব মুছুন", color = PulseRose, fontSize = 11.sp)
            }
        }
    }

    if (bioState.securityLogs.isEmpty()) {
        Surface(
            color = ObsidianSurface,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "এখনো কোনো সিকিউরিটি ইভেন্ট বা স্পুফিং সতর্কতা রেকর্ড হয়নি।",
                color = BioMutedSlate,
                fontSize = 11.sp,
                modifier = Modifier.padding(16.dp)
            )
        }
    } else {
        bioState.securityLogs.forEach { log ->
            Surface(
                color = ObsidianCard,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (log.isWarning) PulseRose.copy(alpha = 0.55f) else BioDividerDark
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = if (log.isWarning) Icons.Default.WarningAmber else Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = if (log.isWarning) PulseRose else EmeraldSuccess,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = log.summaryBn,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${log.speakerName} • ${log.timestampFormatted}",
                            color = BioMutedSlate,
                            fontSize = 9.5.sp
                        )
                    }
                }
            }
        }
    }
}
