package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.service.AgentTerminalEngine
import com.example.service.AgentTerminalState
import com.example.service.AutonomousBrainState
import com.example.service.HybridAdbBridgeEngine
import com.example.service.LiveWritePhase
import com.example.service.LocalBotRunnerEngine
import com.example.service.LocalBotType
import com.example.service.LocalhostServerEngine
import com.example.service.McpDiscoveredTool
import com.example.service.McpToolConnectorEngine
import com.example.service.MissionPlanStepStatus
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AgMutedText = Color(0xFF7FA392)
private val AgBorderSubtle = Color(0xFF143122)
private val AgCodeBg = Color(0xFF020805)

// =================================================================================================
// TAB 1: ANTIGRAVITY MISSION PLAN + LIVE WRITING PROCESS + CODE SANDBOX
// =================================================================================================

@Composable
fun AntigravityPlanAndLiveWriteTab(
    termState: AgentTerminalState,
    brainState: AutonomousBrainState,
    onRunOnLocalhost: () -> Unit,
    onRunSandbox: () -> Unit,
    onAuditCode: () -> Unit,
    onSaveCodeToDrive: () -> Unit,
    onOpenPreviewTab: () -> Unit
) {
    val live = termState.liveWriting
    val pulseTransition = rememberInfiniteTransition(label = "liveWritePulse")
    val cursorAlpha by pulseTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "cursorBlink"
    )

    val codeScrollState = rememberScrollState()
    LaunchedEffect(live.linesWritten, live.charsWritten) {
        if (live.isActive) {
            codeScrollState.animateScrollTo(codeScrollState.maxValue)
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("antigravity_plan_live_write_tab")
    ) {
        // 1. LIVE WRITING / CODE GENERATION PROCESS CARD
        item(key = "live_write_card") {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(
                        width = if (live.isActive) 1.4.dp else 1.dp,
                        color = if (live.isActive) ElectricCyan.copy(alpha = 0.75f) else AgBorderSubtle,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (live.isActive) ElectricCyan else EmeraldSuccess)
                                .alpha(if (live.isActive) cursorAlpha else 1f)
                        )
                        Text(
                            text = if (live.isActive) "⚡ লাইভ লেখা প্রসেস চলছে" else "✍️ লাইভ কোড ও কন্টেন্ট প্রসেস",
                            color = if (live.isActive) ElectricCyan else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val targetName = live.targetFileName.ifBlank { termState.activeFileName }
                    if (targetName.isNotBlank()) {
                        Surface(
                            color = EmeraldSuccess.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = targetName,
                                color = EmeraldSuccess,
                                fontSize = 9.8.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                // 4-Stage Live Process Stepper
                val phases = listOf(
                    LiveWritePhase.PLANNING to "১. প্ল্যান",
                    LiveWritePhase.WRITING to "২. লেখা",
                    LiveWritePhase.VERIFYING to "৩. যাচাই",
                    LiveWritePhase.DONE to "৪. সম্পন্ন"
                )
                val currentOrdinal = when (live.phase) {
                    LiveWritePhase.IDLE -> -1
                    LiveWritePhase.PLANNING -> 0
                    LiveWritePhase.WRITING -> 1
                    LiveWritePhase.VERIFYING -> 2
                    LiveWritePhase.SERVING -> 3
                    LiveWritePhase.DONE -> 3
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    phases.forEachIndexed { idx, (_, shortLabel) ->
                        val isCurrent = currentOrdinal == idx
                        val isDone = currentOrdinal > idx || (live.phase == LiveWritePhase.DONE && idx == 3)
                        val chipColor = when {
                            isCurrent && live.isActive -> ElectricCyan
                            isDone -> EmeraldSuccess
                            else -> AgMutedText.copy(alpha = 0.55f)
                        }
                        Surface(
                            color = chipColor.copy(alpha = if (isCurrent || isDone) 0.16f else 0.06f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, chipColor.copy(alpha = if (isCurrent) 0.8f else 0.3f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(vertical = 4.dp, horizontal = 3.dp)
                            ) {
                                Text(
                                    text = shortLabel,
                                    color = chipColor,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Progress & Live Counter
                if (live.totalLines > 0 || live.isActive) {
                    val progress = if (live.totalLines > 0) {
                        (live.linesWritten.toFloat() / live.totalLines.toFloat()).coerceIn(0f, 1f)
                    } else 0.15f
                    LinearProgressIndicator(
                        progress = { progress },
                        color = if (live.isActive) ElectricCyan else EmeraldSuccess,
                        trackColor = AgBorderSubtle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = live.statusDetailBn.ifBlank { live.phase.labelBn },
                            color = ElectricCyan,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${live.linesWritten}/${live.totalLines} lines • ${live.charsWritten} chars",
                            color = AgMutedText,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                // Live Streaming Code/Text Viewport
                val displayText = when {
                    live.streamedContent.isNotBlank() -> live.streamedContent
                    termState.activeCodeBuffer.isNotBlank() -> termState.activeCodeBuffer
                    else -> ""
                }
                if (displayText.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgCodeBg)
                            .border(1.dp, AgBorderSubtle, RoundedCornerShape(8.dp))
                            .verticalScroll(codeScrollState)
                            .padding(9.dp)
                    ) {
                        val suffix = if (live.isActive) " ▋" else ""
                        Text(
                            text = displayText.takeLast(9000) + suffix,
                            color = Color(0xFFD6F5E3),
                            fontSize = 11.sp,
                            lineHeight = 15.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    // 1-Tap Action Controls for Written Code/Content
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Button(
                            onClick = onRunOnLocalhost,
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.25f)
                                .height(40.dp)
                                .testTag("live_write_run_localhost_btn")
                        ) {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("লোকালহোস্ট", fontSize = 10.2.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        OutlinedButton(
                            onClick = onRunSandbox,
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .testTag("live_write_run_sandbox_btn")
                        ) {
                            Text("▶ রান", color = ElectricCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onAuditCode,
                            border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(0.9f)
                                .height(40.dp)
                                .testTag("live_write_audit_btn")
                        ) {
                            Text("🔍 চেক", color = AmberWarning, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = onSaveCodeToDrive,
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(0.95f)
                                .height(40.dp)
                                .testTag("live_write_save_drive_btn")
                        ) {
                            Text("☁️ সেভ", color = EmeraldSuccess, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    Text(
                        text = "টার্মিনালে যেকোনো কোড, ওয়েব অ্যাপ, স্ক্রিপ্ট বা লেখা বানাতে বলুন — এজেন্ট এখানে লাইন-বাই-লাইন লেখার সম্পূর্ণ প্রসেস লাইভ দেখাবে।",
                        color = AgMutedText,
                        fontSize = 11.2.sp,
                        lineHeight = 16.5.sp
                    )
                }
            }
        }

        // 2. LIVE PREVIEW JUMP BANNER WHEN AGENT PUBLISHED TO LOCALHOST
        if (brainState.livePreviewUrl.isNotBlank()) {
            item(key = "live_preview_jump_banner") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(EmeraldSuccess.copy(alpha = 0.14f))
                        .border(1.dp, EmeraldSuccess.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                        .clickable { onOpenPreviewTab() }
                        .padding(horizontal = 10.dp, vertical = 9.dp)
                        .testTag("agent_live_preview_jump_card")
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "🌐 লোকালহোস্ট লাইভ প্রিভিউ প্রস্তুত!",
                            color = EmeraldSuccess,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = brainState.livePreviewUrl,
                            color = Color.White,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        color = EmeraldSuccess,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "প্রিভিউ দেখুন",
                            color = Color.Black,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        // 3. ANTIGRAVITY NUMBERED MISSION PLAN CHECKLIST
        if (brainState.missionPlan.isNotEmpty()) {
            item(key = "mission_plan_card") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianCard)
                        .border(1.dp, ElectricCyan.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "🧭 মিশন প্ল্যান (${brainState.missionPlan.count { it.status == MissionPlanStepStatus.DONE }}/${brainState.missionPlan.size})",
                            color = ElectricCyan,
                            fontSize = 11.8.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = brainState.mode.labelBn,
                            color = EmeraldSuccess,
                            fontSize = 9.8.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (brainState.activeGoal.isNotBlank()) {
                        Text(
                            text = "লক্ষ্য: ${brainState.activeGoal}",
                            color = Color.White,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    brainState.missionPlan.forEach { step ->
                        val (iconChar, color) = when (step.status) {
                            MissionPlanStepStatus.DONE -> "✓" to EmeraldSuccess
                            MissionPlanStepStatus.RUNNING -> "⚡" to ElectricCyan
                            MissionPlanStepStatus.FAILED -> "✕" to PulseRose
                            MissionPlanStepStatus.PENDING -> "○" to AgMutedText
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (step.status == MissionPlanStepStatus.RUNNING) ElectricCyan.copy(alpha = 0.1f)
                                    else Color.Transparent
                                )
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = iconChar,
                                color = color,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = "${step.index}. ${step.titleBn}",
                                color = if (step.status == MissionPlanStepStatus.PENDING) AgMutedText else Color.White,
                                fontSize = 11.sp,
                                fontWeight = if (step.status == MissionPlanStepStatus.RUNNING) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }

        // 4. ISOLATED SANDBOX OUTPUT (if JS/HTML sandbox was run)
        val sandboxHtml = termState.pendingSandboxRequest?.htmlDocument ?: termState.lastSandboxHtml
        if (sandboxHtml.isNotBlank()) {
            item(key = "sandbox_output_box") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "⚡ ISOLATED SANDBOX CONSOLE",
                        color = EmeraldSuccess,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(175.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, EmeraldSuccess.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    ) {
                        IsolatedTerminalSandboxWebView(
                            htmlDocument = sandboxHtml,
                            requestId = termState.pendingSandboxRequest?.requestId ?: -1L,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        // 5. AUTONOMOUS STEP TRACES
        if (brainState.steps.isNotEmpty()) {
            item(key = "step_traces_header") {
                Text(
                    text = "🧠 অটোনমাস এক্সিকিউশন ট্রেস (${brainState.steps.size} ধাপ)",
                    color = AgMutedText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }
            items(brainState.steps, key = { "trace_${it.stepIndex}_${it.toolName}" }) { trace ->
                val succeeded = trace.exitCode == 0
                val accent = if (succeeded) EmeraldSuccess else PulseRose
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(ObsidianCard)
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(9.dp))
                        .padding(9.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "STEP ${trace.stepIndex} • ${trace.toolName}",
                            color = accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = if (succeeded) "OK ✓" else "ERR ${trace.exitCode} ✕",
                            color = accent,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    if (trace.thoughtBn.isNotBlank()) {
                        Text(
                            text = trace.thoughtBn,
                            color = ElectricCyan,
                            fontSize = 10.5.sp
                        )
                    }
                    if (trace.observationSnippet.isNotBlank()) {
                        Text(
                            text = trace.observationSnippet.take(280),
                            color = Color(0xFFD6F5E3),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}

// =================================================================================================
// TAB 2: LOCALHOST SERVER (AUTO-PORT SWITCH) + IN-APP LIVE PREVIEW BROWSER + API ROUTES
// =================================================================================================

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AntigravityLocalhostTab(
    termState: AgentTerminalState
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val localState by LocalhostServerEngine.state.collectAsState()

    var portInput by remember { mutableStateOf(localState.activePort.toString()) }
    var urlInput by remember { mutableStateOf(localState.previewUrl) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var routePathInput by remember { mutableStateOf("/api/hello") }
    var routePayloadInput by remember { mutableStateOf("{\"ok\":true,\"agent\":\"Archer AI\"}") }
    var routeStatusMsg by remember { mutableStateOf("") }

    // Automatically sync preview URL bar & port when server switches port or publishes new content
    LaunchedEffect(localState.previewUrl, localState.activePort) {
        urlInput = localState.previewUrl
        portInput = localState.activePort.toString()
        reloadNonce++
    }

    LazyColumn(
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("antigravity_localhost_tab")
    ) {
        // 1. SERVER CONTROL & AUTO-PORT SWITCH CARD
        item(key = "localhost_control_card") {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(
                        1.dp,
                        if (localState.isRunning) EmeraldSuccess.copy(alpha = 0.65f) else AgBorderSubtle,
                        RoundedCornerShape(10.dp)
                    )
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(if (localState.isRunning) EmeraldSuccess else AmberWarning)
                        )
                        Text(
                            text = if (localState.isRunning) "LOCALHOST LIVE :${localState.activePort}" else "LOCALHOST সার্ভার (127.0.0.1)",
                            color = if (localState.isRunning) EmeraldSuccess else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Text(
                        text = "${localState.totalRequestsServed} reqs",
                        color = AgMutedText,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // Auto-Port Switch Notice Banner
                if (localState.portNoticeBn.isNotBlank()) {
                    val noticeColor = if (localState.wasAutoPortSwitched) AmberWarning else EmeraldSuccess
                    Surface(
                        color = noticeColor.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, noticeColor.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("localhost_auto_port_notice")
                    ) {
                        Text(
                            text = localState.portNoticeBn,
                            color = noticeColor,
                            fontSize = 10.8.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }
                }

                // Port input + Start/Stop Button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { raw -> portInput = raw.filter { it.isDigit() }.take(5) },
                        label = { Text("পোর্ট (Auto-Switch)", fontSize = 10.sp, color = AgMutedText) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldSuccess,
                            unfocusedBorderColor = AgBorderSubtle,
                            focusedContainerColor = AgCodeBg,
                            unfocusedContainerColor = AgCodeBg
                        ),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("localhost_port_input")
                    )

                    if (localState.isRunning) {
                        Button(
                            onClick = {
                                scope.launch(Dispatchers.IO) { LocalhostServerEngine.stopServer() }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = PulseRose, contentColor = Color.Black),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("localhost_stop_button")
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "বন্ধ", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("বন্ধ", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    } else {
                        Button(
                            onClick = {
                                val targetPort = portInput.toIntOrNull() ?: 8080
                                scope.launch(Dispatchers.IO) {
                                    LocalhostServerEngine.startServer(context, targetPort)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("localhost_start_button")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "চালু", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("চালু করুন", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }

                // Quick Publish RAM Code / Reload / Open in Chrome
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch(Dispatchers.IO) {
                                val code = termState.activeCodeBuffer
                                if (code.isNotBlank()) {
                                    val name = termState.activeFileName.ifBlank { "index.html" }
                                    LocalhostServerEngine.publishFile(context, name, code, setAsIndex = true, autoStartIfStopped = true)
                                } else if (!localState.isRunning) {
                                    LocalhostServerEngine.startServer(context, portInput.toIntOrNull() ?: 8080)
                                }
                                reloadNonce++
                            }
                        },
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1.3f)
                            .height(40.dp)
                            .testTag("localhost_publish_ram_btn")
                    ) {
                        Text("🚀 RAM কোড পাবলিশ", color = ElectricCyan, fontSize = 10.2.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { reloadNonce++ },
                        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(0.8f)
                            .height(40.dp)
                            .testTag("localhost_reload_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "রিলোড", tint = EmeraldSuccess, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("রিলোড", color = EmeraldSuccess, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            val target = urlInput.trim()
                            if (isSafePreviewUrl(target)) {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                            }
                        },
                        border = BorderStroke(1.dp, AgBorderSubtle),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(0.75f)
                            .height(40.dp)
                            .testTag("localhost_open_browser_btn")
                    ) {
                        Icon(Icons.Default.OpenInNew, contentDescription = "ব্রাউজার", tint = Color.White, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text("Chrome", color = Color.White, fontSize = 10.sp)
                    }
                }
            }
        }

        // 2. IN-APP LIVE LOCALHOST PREVIEW BROWSER
        item(key = "localhost_preview_browser") {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(1.dp, ElectricCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(9.dp)
            ) {
                Text(
                    text = "🌐 ইন-অ্যাপ লাইভ লোকালহোস্ট প্রিভিউ ব্রাউজার",
                    color = ElectricCyan,
                    fontSize = 11.2.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = AgBorderSubtle,
                            focusedContainerColor = AgCodeBg,
                            unfocusedContainerColor = AgCodeBg
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("localhost_url_bar")
                    )
                    Button(
                        onClick = {
                            if (isSafePreviewUrl(urlInput)) {
                                LocalhostServerEngine.setPreviewUrl(urlInput.trim())
                                reloadNonce++
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = Color.Black),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("localhost_go_btn")
                    ) {
                        Text("Go", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }

                // Quick Endpoint Pills
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val endpoints = listOf("/", "/api/health", "/api/status", "/api/bots", "/api/mcp/tools") +
                        localState.customRoutes.take(6)
                    endpoints.distinct().forEach { ep ->
                        Surface(
                            color = AgCodeBg,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .clickable {
                                    val full = "${localState.baseUrl}$ep"
                                    urlInput = full
                                    LocalhostServerEngine.setPreviewUrl(full)
                                    reloadNonce++
                                }
                        ) {
                            Text(
                                text = ep,
                                color = EmeraldSuccess,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                // Live Sandboxed WebView
                if (localState.isRunning) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(265.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, EmeraldSuccess.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    ) {
                        SandboxedLocalhostPreviewWebView(
                            url = localState.previewUrl,
                            reloadNonce = reloadNonce,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgCodeBg)
                            .border(1.dp, AgBorderSubtle, RoundedCornerShape(8.dp))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = "সার্ভার চালু করতে উপরে 'চালু করুন' চাপুন — পোর্ট ব্যস্ত থাকলে অটোমেটিক নতুন ফ্রি পোর্টে সুইচ হয়ে এখানে লাইভ প্রিভিউ দেখাবে।",
                            color = AgMutedText,
                            fontSize = 11.2.sp,
                            lineHeight = 16.5.sp
                        )
                    }
                }
            }
        }

        // 3. CUSTOM JSON API ROUTE CREATOR
        item(key = "localhost_custom_route_card") {
            Column(
                verticalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(1.dp, AgBorderSubtle, RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = "⚡ কাস্টম Localhost JSON API রুট তৈরি",
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
                OutlinedTextField(
                    value = routePathInput,
                    onValueChange = { routePathInput = it },
                    label = { Text("রুট পাথ (যেমন: /api/data)", fontSize = 10.sp, color = AgMutedText) },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldSuccess,
                        unfocusedBorderColor = AgBorderSubtle,
                        focusedContainerColor = AgCodeBg,
                        unfocusedContainerColor = AgCodeBg
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = routePayloadInput,
                    onValueChange = { routePayloadInput = it },
                    label = { Text("JSON রেসপন্স বডি", fontSize = 10.sp, color = AgMutedText) },
                    maxLines = 3,
                    textStyle = TextStyle(color = ElectricCyan, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldSuccess,
                        unfocusedBorderColor = AgBorderSubtle,
                        focusedContainerColor = AgCodeBg,
                        unfocusedContainerColor = AgCodeBg
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        scope.launch(Dispatchers.IO) {
                            val (_, msg) = LocalhostServerEngine.registerCustomRoute(context, routePathInput, routePayloadInput)
                            withContext(Dispatchers.Main) {
                                routeStatusMsg = msg
                                reloadNonce++
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .testTag("localhost_add_route_btn")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("API রুট লাইভ করুন", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                }
                if (routeStatusMsg.isNotBlank()) {
                    Text(text = routeStatusMsg, color = EmeraldSuccess, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        // 4. LIVE HTTP REQUEST INSPECTOR LOG
        if (localState.requestLogs.isNotEmpty()) {
            item(key = "localhost_logs_header") {
                Text(
                    text = "📡 লাইভ HTTP রিকোয়েস্ট লগ (${localState.requestLogs.size})",
                    color = AgMutedText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }
            items(localState.requestLogs.take(20), key = { "http_${it.id}" }) { log ->
                val codeColor = if (log.statusCode in 200..299) EmeraldSuccess else AmberWarning
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(7.dp))
                        .background(AgCodeBg)
                        .border(1.dp, AgBorderSubtle, RoundedCornerShape(7.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "[${log.timestamp}] ${log.method} ${log.path}",
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${log.statusCode} • ${log.durationMs}ms",
                        color = codeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

private fun isSafePreviewUrl(url: String): Boolean {
    val clean = url.trim().lowercase()
    return clean.startsWith("http://127.0.0.1") ||
        clean.startsWith("http://localhost") ||
        clean.startsWith("https://")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedLocalhostPreviewWebView(
    url: String,
    reloadNonce: Int,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                setBackgroundColor(android.graphics.Color.parseColor("#020B06"))
                webChromeClient = WebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val target = request?.url?.toString().orEmpty()
                        // Strictly block file://, content://, javascript:, or arbitrary schemes
                        return !isSafePreviewUrl(target)
                    }
                }
            }
        },
        update = { webView ->
            val target = if (isSafePreviewUrl(url)) url else "http://127.0.0.1:8080/"
            val tagKey = target to reloadNonce
            if (webView.tag != tagKey) {
                webView.tag = tagKey
                webView.loadUrl(target)
            }
        },
        modifier = modifier
    )
}

// =================================================================================================
// TAB 3: BOT RUNNER (TELEGRAM + LOCALHOST WEBHOOK + SCHEDULED BACKGROUND AGENT TASKS)
// =================================================================================================

@Composable
fun AntigravityBotsAndCronTab(
    geminiApiKey: String
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val botState by LocalBotRunnerEngine.state.collectAsState()
    val localState by LocalhostServerEngine.state.collectAsState()

    var selectedType by remember { mutableStateOf(LocalBotType.TELEGRAM) }
    var botName by remember { mutableStateOf("") }
    var botCommandOrPrompt by remember { mutableStateOf("") }
    var telegramToken by remember { mutableStateOf("") }
    var intervalMinutes by remember { mutableIntStateOf(5) }
    var feedbackMsg by remember { mutableStateOf("") }

    LazyColumn(
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("antigravity_bots_tab")
    ) {
        // 1. CREATE NEW BOT / SCHEDULED AGENT FORM
        item(key = "create_bot_card") {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(1.dp, EmeraldSuccess.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.SmartToy, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                    Text(
                        text = "🤖 নতুন বট বা শিডিউলড এজেন্ট তৈরি",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // Type Selector Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    LocalBotType.entries.forEach { type ->
                        val active = selectedType == type
                        val shortLabel = when (type) {
                            LocalBotType.TELEGRAM -> "Telegram"
                            LocalBotType.WEBHOOK -> "Webhook"
                            LocalBotType.SCHEDULED_AGENT -> "Scheduled"
                        }
                        Surface(
                            color = if (active) EmeraldSuccess.copy(alpha = 0.22f) else AgCodeBg,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (active) EmeraldSuccess else AgBorderSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clickable { selectedType = type }
                                .testTag("bot_type_${type.name.lowercase()}")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = shortLabel,
                                    color = if (active) EmeraldSuccess else AgMutedText,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = botName,
                    onValueChange = { botName = it },
                    label = { Text("বট বা টাস্কের নাম", fontSize = 10.sp, color = AgMutedText) },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 12.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldSuccess,
                        unfocusedBorderColor = AgBorderSubtle,
                        focusedContainerColor = AgCodeBg,
                        unfocusedContainerColor = AgCodeBg
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bot_name_input")
                )

                if (selectedType == LocalBotType.TELEGRAM) {
                    OutlinedTextField(
                        value = telegramToken,
                        onValueChange = { telegramToken = it },
                        label = { Text("BotFather Token (Keystore এনক্রিপ্টেড)", fontSize = 10.sp, color = AgMutedText) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = TextStyle(color = ElectricCyan, fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = AgBorderSubtle,
                            focusedContainerColor = AgCodeBg,
                            unfocusedContainerColor = AgCodeBg
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("bot_telegram_token_input")
                    )
                }

                if (selectedType == LocalBotType.SCHEDULED_AGENT) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text("ইন্টারভাল:", color = AgMutedText, fontSize = 10.5.sp)
                        listOf(1, 5, 15, 30, 60).forEach { mins ->
                            val sel = intervalMinutes == mins
                            Surface(
                                color = if (sel) ElectricCyan.copy(alpha = 0.22f) else AgCodeBg,
                                shape = RoundedCornerShape(7.dp),
                                border = BorderStroke(1.dp, if (sel) ElectricCyan else AgBorderSubtle),
                                modifier = Modifier
                                    .clickable { intervalMinutes = mins }
                            ) {
                                Text(
                                    text = "${mins}m",
                                    color = if (sel) ElectricCyan else AgMutedText,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = botCommandOrPrompt,
                    onValueChange = { botCommandOrPrompt = it },
                    label = {
                        val hint = when (selectedType) {
                            LocalBotType.TELEGRAM -> "AI সিস্টেম প্রম্পট (কীভাবে উত্তর দেবে)"
                            LocalBotType.WEBHOOK -> "ট্রিগার হলে কোন কমান্ড/এজেন্ট চলবে (যেমন: sys status)"
                            LocalBotType.SCHEDULED_AGENT -> "শিডিউলড CLI কমান্ড বা এজেন্ট টাস্ক"
                        }
                        Text(hint, fontSize = 10.sp, color = AgMutedText)
                    },
                    maxLines = 2,
                    textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldSuccess,
                        unfocusedBorderColor = AgBorderSubtle,
                        focusedContainerColor = AgCodeBg,
                        unfocusedContainerColor = AgCodeBg
                    ),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bot_command_input")
                )

                Button(
                    onClick = {
                        if (selectedType == LocalBotType.TELEGRAM && telegramToken.isBlank()) {
                            feedbackMsg = "⚠️ Telegram বটের জন্য BotFather টোকেন দিন।"
                            return@Button
                        }
                        val created = LocalBotRunnerEngine.createBot(
                            context = context,
                            name = botName.ifBlank { selectedType.labelBn },
                            type = selectedType,
                            commandOrPrompt = botCommandOrPrompt,
                            intervalMinutes = intervalMinutes,
                            telegramToken = telegramToken
                        )
                        botName = ""
                        botCommandOrPrompt = ""
                        telegramToken = ""
                        val (_, startMsg) = LocalBotRunnerEngine.startBot(context, created.id, geminiApiKey)
                        feedbackMsg = startMsg
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .testTag("bot_create_and_start_btn")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("বট তৈরি ও চালু করুন", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                }

                if (feedbackMsg.isNotBlank()) {
                    Text(text = feedbackMsg, color = ElectricCyan, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }

        // 2. MANAGED BOTS LIST
        item(key = "bots_list_header") {
            Text(
                text = "⚡ ম্যানেজড বট ও অটোমেশন (${botState.bots.size})",
                color = AgMutedText,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
        }

        if (botState.bots.isEmpty()) {
            item(key = "bots_empty") {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(AgCodeBg)
                        .border(1.dp, AgBorderSubtle, RoundedCornerShape(9.dp))
                        .padding(16.dp)
                ) {
                    Text(
                        text = "এখনো কোনো বট তৈরি করা হয়নি। উপরে Telegram বট, Localhost Webhook বট বা Scheduled ব্যাকগ্রাউন্ড টাস্ক তৈরি করুন।",
                        color = AgMutedText,
                        fontSize = 11.2.sp,
                        lineHeight = 16.5.sp
                    )
                }
            }
        } else {
            items(botState.bots, key = { it.id }) { bot ->
                val accent = if (bot.isRunning) EmeraldSuccess else AgMutedText
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianCard)
                        .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(if (bot.isRunning) EmeraldSuccess else AmberWarning)
                            )
                            Text(
                                text = bot.name,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            color = ElectricCyan.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = bot.type.name,
                                color = ElectricCyan,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Text(
                        text = "${bot.lastStatusBn} • Runs: ${bot.runCount} (${bot.lastRunTime})",
                        color = AgMutedText,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    if (bot.type == LocalBotType.WEBHOOK) {
                        Text(
                            text = "URL: ${localState.baseUrl}/bot/${bot.id}",
                            color = ElectricCyan,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (bot.isRunning) {
                            Button(
                                onClick = {
                                    val (_, m) = LocalBotRunnerEngine.stopBot(context, bot.id)
                                    feedbackMsg = m
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = PulseRose, contentColor = Color.Black),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .testTag("bot_stop_${bot.id}")
                            ) {
                                Icon(Icons.Default.Stop, contentDescription = "বন্ধ", modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("থামান", fontSize = 10.8.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        } else {
                            Button(
                                onClick = {
                                    val (_, m) = LocalBotRunnerEngine.startBot(context, bot.id, geminiApiKey)
                                    feedbackMsg = m
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .testTag("bot_start_${bot.id}")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = "চালু", modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(3.dp))
                                Text("চালু", fontSize = 10.8.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }

                        if (bot.type == LocalBotType.WEBHOOK) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch(Dispatchers.IO) {
                                        val res = LocalBotRunnerEngine.handleIncomingWebhook(
                                            context = context,
                                            botId = bot.id,
                                            method = "POST",
                                            query = "",
                                            body = "{\"test\":true,\"source\":\"ui\"}"
                                        )
                                        withContext(Dispatchers.Main) { feedbackMsg = res.take(160) }
                                    }
                                },
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(40.dp)
                            ) {
                                Text("⚡ টেস্ট", color = ElectricCyan, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        IconButton(
                            onClick = {
                                val (_, m) = LocalBotRunnerEngine.deleteBot(context, bot.id)
                                feedbackMsg = m
                            },
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(PulseRose.copy(alpha = 0.14f))
                                .testTag("bot_delete_${bot.id}")
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = "মুছুন", tint = PulseRose, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
        }

        // 3. LIVE BOT EVENT LOGS
        if (botState.logs.isNotEmpty()) {
            item(key = "bot_logs_header") {
                Text(
                    text = "📜 বট ইভেন্ট লগ (${botState.logs.size})",
                    color = AgMutedText,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }
            items(botState.logs.take(15), key = { "botlog_${it.id}" }) { log ->
                Text(
                    text = "[${log.timestamp}] ${log.botName}: ${log.message}",
                    color = if (log.isError) PulseRose else Color(0xFFD6F5E3),
                    fontSize = 10.3.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(AgCodeBg)
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
        }
    }
}

// =================================================================================================
// TAB 4: HYBRID MCP TOOL HUB (JSON-RPC 2.0) + WIRELESS ADB & SYSTEM SHELL BRIDGE
// =================================================================================================

@Composable
fun AntigravityMcpAndAdbTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mcpState by McpToolConnectorEngine.state.collectAsState()
    val adbState by HybridAdbBridgeEngine.state.collectAsState()

    var mcpName by remember { mutableStateOf("") }
    var mcpUrl by remember { mutableStateOf("") }
    var mcpToken by remember { mutableStateOf("") }
    var mcpStatusMsg by remember { mutableStateOf("") }

    var selectedTool by remember { mutableStateOf<McpDiscoveredTool?>(null) }
    var toolArgsJson by remember { mutableStateOf("{}") }

    var adbHostPort by remember { mutableStateOf(adbState.wirelessTarget.ifBlank { "127.0.0.1:5555" }) }
    var adbCmdInput by remember { mutableStateOf("") }

    LazyColumn(
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxSize()
            .testTag("antigravity_mcp_adb_tab")
    ) {
        // 1. MCP TOOL CONNECTOR HUB
        item(key = "mcp_hub_card") {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(1.dp, ElectricCyan.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Hub, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    Text(
                        text = "🔌 MCP টুল কানেক্টর (JSON-RPC 2.0)",
                        color = ElectricCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                }

                // Add External MCP Server Form
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = mcpName,
                        onValueChange = { mcpName = it },
                        label = { Text("নাম", fontSize = 10.sp, color = AgMutedText) },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontSize = 11.5.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = AgBorderSubtle,
                            focusedContainerColor = AgCodeBg,
                            unfocusedContainerColor = AgCodeBg
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(0.85f)
                    )
                    OutlinedTextField(
                        value = mcpUrl,
                        onValueChange = { mcpUrl = it },
                        label = { Text("MCP HTTP/SSE URL", fontSize = 10.sp, color = AgMutedText) },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = AgBorderSubtle,
                            focusedContainerColor = AgCodeBg,
                            unfocusedContainerColor = AgCodeBg
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1.55f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = mcpToken,
                        onValueChange = { mcpToken = it },
                        label = { Text("Bearer Token (ঐচ্ছিক, এনক্রিপ্টেড)", fontSize = 10.sp, color = AgMutedText) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = TextStyle(color = ElectricCyan, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = AgBorderSubtle,
                            focusedContainerColor = AgCodeBg,
                            unfocusedContainerColor = AgCodeBg
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val nameSnapshot = mcpName.trim().ifBlank { "custom-mcp" }
                            val urlSnapshot = mcpUrl.trim()
                            val tokSnapshot = mcpToken.trim()
                            scope.launch {
                                val (code, msg) = McpToolConnectorEngine.addServer(context, nameSnapshot, urlSnapshot, tokSnapshot)
                                mcpStatusMsg = msg
                                if (code == 0) {
                                    mcpName = ""
                                    mcpUrl = ""
                                    mcpToken = ""
                                    val (_, connMsg) = McpToolConnectorEngine.connectAndDiscoverTools(context, nameSnapshot)
                                    mcpStatusMsg = connMsg
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = Color.Black),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("mcp_add_connect_btn")
                    ) {
                        Text("যুক্ত", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }

                if (mcpStatusMsg.isNotBlank()) {
                    Text(text = mcpStatusMsg, color = EmeraldSuccess, fontSize = 10.2.sp, fontFamily = FontFamily.Monospace)
                }

                // Connected MCP Servers & Tool Chips
                mcpState.servers.forEach { srv ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgCodeBg)
                            .border(
                                1.dp,
                                if (srv.isConnected) EmeraldSuccess.copy(alpha = 0.5f) else AgBorderSubtle,
                                RoundedCornerShape(8.dp)
                            )
                            .padding(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${srv.name}${if (srv.isBuiltIn) " (BUILT-IN)" else ""}",
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = srv.statusBn,
                                    color = if (srv.isConnected) EmeraldSuccess else AgMutedText,
                                    fontSize = 9.8.sp
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (!srv.isBuiltIn) {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                val (_, m) = McpToolConnectorEngine.connectAndDiscoverTools(context, srv.id)
                                                mcpStatusMsg = m
                                            }
                                        },
                                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Text("সিঙ্ক", color = ElectricCyan, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                    IconButton(
                                        onClick = {
                                            val (_, m) = McpToolConnectorEngine.removeServer(context, srv.id)
                                            mcpStatusMsg = m
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "মুছুন", tint = PulseRose, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }

                        if (srv.tools.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                srv.tools.forEach { tool ->
                                    val isSel = selectedTool?.name == tool.name && selectedTool?.serverId == tool.serverId
                                    Surface(
                                        color = if (isSel) EmeraldSuccess.copy(alpha = 0.24f) else ObsidianSurface,
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isSel) EmeraldSuccess else ElectricCyan.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier.clickable {
                                            selectedTool = tool
                                            toolArgsJson = if (tool.name == "drive_vault_search") {
                                                "{\"query\":\"memory\"}"
                                            } else if (tool.name == "http_probe") {
                                                "{\"url\":\"${LocalhostServerEngine.state.value.baseUrl}/api/health\"}"
                                            } else {
                                                "{}"
                                            }
                                        }
                                    ) {
                                        Text(
                                            text = "⚡ ${tool.name}",
                                            color = if (isSel) EmeraldSuccess else ElectricCyan,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Selected MCP Tool Invoker
                selectedTool?.let { tool ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(ObsidianSurface)
                            .border(1.dp, EmeraldSuccess.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = "▶ টুল: ${tool.serverName}/${tool.name}",
                            color = EmeraldSuccess,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(text = tool.description, color = AgMutedText, fontSize = 10.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = toolArgsJson,
                                onValueChange = { toolArgsJson = it },
                                label = { Text("JSON Arguments", fontSize = 9.5.sp, color = AgMutedText) },
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = EmeraldSuccess,
                                    unfocusedBorderColor = AgBorderSubtle,
                                    focusedContainerColor = AgCodeBg,
                                    unfocusedContainerColor = AgCodeBg
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    scope.launch {
                                        McpToolConnectorEngine.callTool(context, tool.serverId, tool.name, toolArgsJson)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("mcp_invoke_tool_btn")
                            ) {
                                Text("কল", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                            }
                        }
                    }
                }

                if (mcpState.lastToolOutput.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgCodeBg)
                            .border(1.dp, AgBorderSubtle, RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = mcpState.lastToolOutput.take(1400),
                            color = Color(0xFFD6F5E3),
                            fontSize = 10.2.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        // 2. HYBRID WIRELESS ADB & LOCAL ANDROID SHELL BRIDGE
        item(key = "adb_bridge_card") {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(1.dp, EmeraldSuccess.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Default.Usb, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                    Text(
                        text = "📱 হাইব্রিড Wireless ADB ও সিস্টেম ব্রিজ",
                        color = EmeraldSuccess,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Text(
                    text = adbState.statusBn,
                    color = if (adbState.isWirelessConnected || adbState.accessibilityBridgeReady) EmeraldSuccess else AmberWarning,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold
                )

                // Wireless ADB Connect / Disconnect Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = adbHostPort,
                        onValueChange = { adbHostPort = it },
                        label = { Text("Wireless ADB (ip:port)", fontSize = 10.sp, color = AgMutedText) },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldSuccess,
                            unfocusedBorderColor = AgBorderSubtle,
                            focusedContainerColor = AgCodeBg,
                            unfocusedContainerColor = AgCodeBg
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("adb_host_port_input")
                    )
                    if (adbState.isWirelessConnected) {
                        Button(
                            onClick = { HybridAdbBridgeEngine.disconnectWirelessAdb() },
                            colors = ButtonDefaults.buttonColors(containerColor = PulseRose, contentColor = Color.Black),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("adb_disconnect_btn")
                        ) {
                            Text("বিচ্ছিন্ন", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    } else {
                        Button(
                            onClick = {
                                scope.launch {
                                    HybridAdbBridgeEngine.connectWirelessAdb(context, adbHostPort)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("adb_connect_btn")
                        ) {
                            Text("কানেক্ট", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }

                // Quick ADB Command Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val quickAdb = listOf(
                        "📱 devices" to listOf("devices"),
                        "🔋 battery" to listOf("battery"),
                        "⚙️ prop" to listOf("prop"),
                        "📦 packages" to listOf("packages"),
                        "📜 logcat" to listOf("logcat", "20"),
                        "💻 uname" to listOf("shell", "uname", "-a"),
                        "🏠 home" to listOf("keyevent", "home")
                    )
                    quickAdb.forEach { (label, args) ->
                        Surface(
                            color = AgCodeBg,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.45f)),
                            modifier = Modifier.clickable {
                                scope.launch {
                                    HybridAdbBridgeEngine.handleCliCommand(context, args)
                                }
                            }
                        ) {
                            Text(
                                text = label,
                                color = EmeraldSuccess,
                                fontSize = 10.2.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                // Custom ADB / Shell Command Runner
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = adbCmdInput,
                        onValueChange = { adbCmdInput = it },
                        label = { Text("ADB কমান্ড (যেমন: shell uptime / launch youtube)", fontSize = 10.sp, color = AgMutedText) },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldSuccess,
                            unfocusedBorderColor = AgBorderSubtle,
                            focusedContainerColor = AgCodeBg,
                            unfocusedContainerColor = AgCodeBg
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("adb_custom_cmd_input")
                    )
                    Button(
                        onClick = {
                            val clean = adbCmdInput.trim().removePrefix("adb ").trim()
                            if (clean.isNotBlank()) {
                                adbCmdInput = ""
                                scope.launch {
                                    val tokens = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
                                    HybridAdbBridgeEngine.handleCliCommand(context, tokens)
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("adb_run_cmd_btn")
                    ) {
                        Text("রান", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }

                if (adbState.lastOutput.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AgCodeBg)
                            .border(1.dp, AgBorderSubtle, RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = adbState.lastOutput.take(2200),
                            color = Color(0xFFD6F5E3),
                            fontSize = 10.2.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}
