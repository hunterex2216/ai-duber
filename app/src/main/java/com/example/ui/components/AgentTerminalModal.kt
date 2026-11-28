package com.example.ui.components

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.service.AgentTerminalEngine
import com.example.service.AgentTerminalState
import com.example.service.AutonomousAgentBrain
import com.example.service.AutonomousBrainMode
import com.example.service.AutonomousBrainState
import com.example.service.GoogleDriveMemorySyncService
import com.example.service.HybridAdbBridgeEngine
import com.example.service.LocalBotRunnerEngine
import com.example.service.LocalhostServerEngine
import com.example.service.McpToolConnectorEngine
import com.example.service.PendingRiskApproval
import com.example.service.TerminalLine
import com.example.service.TerminalLineKind
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

private val TermMutedText = Color(0xFF7FA392)
private val TermBorderSubtle = Color(0xFF143122)

/**
 * Compact Home Screen Autonomous Brain v5.0 & Agent Terminal Launch Bar.
 * Shows live STANDBY / RUNNING / APPROVAL status, 0 B Local Drive-Only footprint,
 * emergency STOP, and a 1-tap `>_ টার্মিনাল` button.
 */
@Composable
fun AutonomousBrainCompactBar(
    onOpenTerminal: () -> Unit,
    onQuickPurgeLocal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val brainState by AutonomousAgentBrain.state.collectAsState()
    val driveState by GoogleDriveMemorySyncService.state.collectAsState()

    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            GoogleDriveMemorySyncService.refreshLocalFootprintMetric(context)
        }
    }

    val accentColor = when (brainState.mode) {
        AutonomousBrainMode.WAITING_BOSS_APPROVAL -> AmberWarning
        AutonomousBrainMode.ERROR, AutonomousBrainMode.ABORTED -> PulseRose
        AutonomousBrainMode.PLANNING, AutonomousBrainMode.EXECUTING_TOOL, AutonomousBrainMode.SELF_CORRECTING -> ElectricCyan
        else -> EmeraldSuccess
    }

    val pulseAlpha = if (brainState.isActive) {
        val inf = rememberInfiniteTransition(label = "brainPulse")
        val a by inf.animateFloat(
            initialValue = 0.45f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "brainPulseA"
        )
        a
    } else 1f

    val footprintLabel = remember(driveState.localMobileFootprintBytes) {
        GoogleDriveMemorySyncService.formatHumanBytes(driveState.localMobileFootprintBytes)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(listOf(ObsidianCard, ObsidianSurface))
            )
            .border(1.1.dp, accentColor.copy(alpha = 0.62f), RoundedCornerShape(12.dp))
            .clickable { onOpenTerminal() }
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("autonomous_brain_compact_bar")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Left Status Dot + Icon
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(accentColor.copy(alpha = 0.14f))
                    .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
            ) {
                Icon(
                    imageVector = if (brainState.pendingApproval != null) Icons.Default.WarningAmber else Icons.Default.Terminal,
                    contentDescription = "অটোনমাস এজেন্ট ব্রেইন",
                    tint = accentColor,
                    modifier = Modifier
                        .size(19.dp)
                        .alpha(pulseAlpha)
                )
            }

            // Center Status & Footprint
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = "অটোনমাস ব্রেইন v5.0",
                        color = Color.White,
                        fontSize = 11.8.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Surface(
                        color = accentColor.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(5.dp)
                    ) {
                        Text(
                            text = if (brainState.isActive) {
                                "STEP ${brainState.currentStepIndex}/${brainState.maxSteps}"
                            } else {
                                "STANDBY"
                            },
                            color = accentColor,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                Text(
                    text = if (brainState.isActive && brainState.activeGoal.isNotBlank()) {
                        "${brainState.mode.labelBn} • ${brainState.activeGoal}"
                    } else {
                        "☁️ 100% Drive-Only (Local: $footprintLabel) • বসের আদেশেই অটোনমাস চলে"
                    },
                    color = TermMutedText,
                    fontSize = 9.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Right Controls: STOP (when active) + Terminal Launcher
            if (brainState.isActive) {
                Button(
                    onClick = { AutonomousAgentBrain.stopAllTasksAndTimers() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PulseRose,
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(34.dp)
                        .testTag("home_abort_autonomous_button")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "বন্ধ করুন", modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text("STOP", fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold)
                }
            } else if (driveState.localMobileFootprintBytes > 0L) {
                OutlinedButton(
                    onClick = onQuickPurgeLocal,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(34.dp)
                        .testTag("home_purge_local_cache_button")
                ) {
                    Icon(
                        Icons.Default.CleaningServices,
                        contentDescription = "লোকাল ডাটা ক্লিন করুন",
                        tint = ElectricCyan,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }

            Button(
                onClick = onOpenTerminal,
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldSuccess,
                    contentColor = Color.Black
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(34.dp)
                    .testTag("open_agent_terminal_button")
            ) {
                Text(
                    text = ">_ টার্মিনাল",
                    fontSize = 10.2.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

/**
 * Full-Screen Built-in Agent Terminal & Autonomous ReAct Brain Console.
 * Supports:
 * - Real live CLI commands (Drive, GitHub, Code Check/Run, Messages, Network, System, Local Purge)
 * - Natural Bangla/English Boss orders dispatched straight to the Autonomous ReAct Brain
 * - Isolated WebView JS/HTML Sandbox execution with live console.log/error capture
 * - Inline Boss Risk Approval Gate overlay for destructive/external tools
 */
@Composable
fun AgentTerminalModal(
    geminiApiKey: String,
    onSpeakStatus: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val termState by AgentTerminalEngine.state.collectAsState()
    val brainState by AutonomousAgentBrain.state.collectAsState()
    val driveState by GoogleDriveMemorySyncService.state.collectAsState()
    val localState by LocalhostServerEngine.state.collectAsState()
    val botState by LocalBotRunnerEngine.state.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) } // 0=Console, 1=Plan & Live Write, 2=Localhost, 3=Bots, 4=MCP/ADB
    var commandInput by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        AutonomousAgentBrain.consumeTerminalOverlayRequest()
        LocalBotRunnerEngine.ensureInitialized(context, geminiApiKey)
        McpToolConnectorEngine.ensureInitialized(context)
        HybridAdbBridgeEngine.refreshBridgeStatus(context)
    }

    val submitInput: (String) -> Unit = { raw ->
        val clean = raw.trim()
        if (clean.isNotBlank()) {
            commandInput = ""
            val lower = clean.lowercase()
            val cliPrefixes = listOf(
                "help", "?", "clear", "cls", "drive", "gh", "github",
                "msg", "messages", "notif", "code", "run", "check",
                "net", "curl", "ping", "sys", "status", "flush",
                "serve", "localhost", "server", "bot", "bots",
                "mcp", "adb", "shell", "tasks", "task", "timers", "timer", "stopall"
            )
            val firstToken = lower.split(Regex("\\s+")).firstOrNull().orEmpty()
            val isExplicitAgentOrder = lower.startsWith("agent ")
            val isCli = !isExplicitAgentOrder && firstToken in cliPrefixes

            if (isCli) {
                scope.launch {
                    AgentTerminalEngine.executeCommand(context, clean, initiatedBy = "BOSS")
                }
            } else {
                val goal = if (isExplicitAgentOrder) clean.removePrefix("agent ").removePrefix("AGENT ").trim() else clean
                AutonomousAgentBrain.launchBossOrder(
                    context = context,
                    bossOrder = goal,
                    apiKey = geminiApiKey,
                    openTerminal = true,
                    onCompleted = { report -> onSpeakStatus(report) }
                )
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Headless-capable Sandbox WebView bridge so JS/HTML runs work even while viewing the Console tab!
            val sandboxReq = termState.pendingSandboxRequest
            if (sandboxReq != null && selectedTab != 1) {
                Box(modifier = Modifier.size(1.dp).alpha(0f)) {
                    IsolatedTerminalSandboxWebView(
                        htmlDocument = sandboxReq.htmlDocument,
                        requestId = sandboxReq.requestId,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .align(Alignment.Center)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                // 1. Terminal Header Bar
                TerminalHeaderBar(
                    brainState = brainState,
                    localFootprintBytes = driveState.localMobileFootprintBytes,
                    isDriveConnected = driveState.isConnected && !driveState.needsReconnect,
                    onStopBrain = { AutonomousAgentBrain.abortCurrentRun() },
                    onClose = onDismiss
                )

                Spacer(modifier = Modifier.height(8.dp))

                // 2. 5-Tab Antigravity Mission Dock (Horizontally Scrollable)
                val runningBotCount = botState.bots.count { it.isRunning }
                val tabs = listOf(
                    ">_ কনসোল",
                    if (termState.liveWriting.isActive) "✍️ লিখছে..." else "🧠 প্ল্যান ও লেখা",
                    if (localState.isRunning) "🌐 :${localState.activePort}" else "🌐 লোকালহোস্ট",
                    if (runningBotCount > 0) "🤖 বট ($runningBotCount)" else "🤖 বট",
                    "🔌 MCP/ADB"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianCard)
                        .border(1.dp, TermBorderSubtle, RoundedCornerShape(10.dp))
                        .horizontalScroll(rememberScrollState())
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    tabs.forEachIndexed { idx, label ->
                        val active = selectedTab == idx
                        val highlightCyan = idx == 1 && (termState.liveWriting.isActive || brainState.isActive)
                        val tabAccent = if (highlightCyan) ElectricCyan else EmeraldSuccess
                        Surface(
                            color = if (active) tabAccent.copy(alpha = 0.2f) else Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            border = if (active || highlightCyan) BorderStroke(1.dp, tabAccent.copy(alpha = if (active) 0.7f else 0.45f)) else null,
                            modifier = Modifier
                                .height(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedTab = idx }
                                .testTag("terminal_tab_$idx")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            ) {
                                Text(
                                    text = label,
                                    color = if (active || highlightCyan) tabAccent else TermMutedText,
                                    fontSize = 10.8.sp,
                                    fontWeight = if (active || highlightCyan) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Live Writing Process Mini-Banner when active on another tab (1-tap jump to watch line-by-line writing!)
                val liveWriting = termState.liveWriting
                AnimatedVisibility(visible = liveWriting.isActive && selectedTab != 1) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(ElectricCyan.copy(alpha = 0.14f))
                            .border(1.dp, ElectricCyan.copy(alpha = 0.65f), RoundedCornerShape(9.dp))
                            .clickable { selectedTab = 1 }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                            .testTag("live_writing_mini_banner")
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "✍️ ${liveWriting.phase.labelBn} ${liveWriting.targetFileName}",
                                color = ElectricCyan,
                                fontSize = 10.8.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${liveWriting.linesWritten}/${liveWriting.totalLines} lines • লাইভ প্রসেস দেখতে ট্যাপ করুন",
                                color = Color.White,
                                fontSize = 9.8.sp,
                                maxLines = 1
                            )
                        }
                        Surface(color = ElectricCyan, shape = RoundedCornerShape(6.dp)) {
                            Text(
                                text = "লাইভ দেখুন",
                                color = Color.Black,
                                fontSize = 9.8.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 3. Main Tab Viewport
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF030805))
                        .border(1.dp, EmeraldSuccess.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
                ) {
                    when (selectedTab) {
                        0 -> TerminalInterface(
                            modifier = Modifier.fillMaxSize()
                        )

                        1 -> AntigravityPlanAndLiveWriteTab(
                            termState = termState,
                            brainState = brainState,
                            onRunOnLocalhost = {
                                scope.launch(Dispatchers.IO) {
                                    val code = termState.activeCodeBuffer
                                    if (code.isNotBlank()) {
                                        val name = termState.activeFileName.ifBlank { "index.html" }
                                        LocalhostServerEngine.publishFile(context, name, code, setAsIndex = true, autoStartIfStopped = true)
                                    } else {
                                        LocalhostServerEngine.startServer(context, localState.activePort)
                                    }
                                }
                                selectedTab = 2
                            },
                            onRunSandbox = { submitInput("code run") },
                            onAuditCode = { submitInput("code check") },
                            onSaveCodeToDrive = { submitInput("code save") },
                            onOpenPreviewTab = { selectedTab = 2 }
                        )

                        2 -> AntigravityLocalhostTab(termState = termState)

                        3 -> AntigravityBotsAndCronTab(geminiApiKey = geminiApiKey)

                        else -> AntigravityMcpAndAdbTab()
                    }
                }

                // 4. Inline Boss Risk Approval Gate (Tier-2 Destructive/External Action Guard)
                AnimatedVisibility(visible = brainState.pendingApproval != null) {
                    brainState.pendingApproval?.let { pending ->
                        Spacer(modifier = Modifier.height(8.dp))
                        BossRiskApprovalGateCard(
                            approval = pending,
                            onApprove = { AutonomousAgentBrain.approvePendingRiskAction() },
                            onReject = { AutonomousAgentBrain.rejectPendingRiskAction() }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 5. Quick Command Chips Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val quickChips = listOf(
                        "🌐 Localhost" to "serve start",
                        "📋 Tasks" to "tasks",
                        "⏱️ Timers" to "timers",
                        "🤖 Bots" to "bot list",
                        "🔌 MCP" to "mcp tools",
                        "📱 ADB" to "adb devices",
                        "📁 Drive" to "drive ls",
                        "🔍 কোড চেক" to "code check",
                        "▶ রান" to "code run",
                        "⚙️ সিস্টেম" to "sys status",
                        "❓ Help" to "help",
                        "Clear" to "clear"
                    )
                    quickChips.forEach { (label, cmd) ->
                        Surface(
                            color = ObsidianCard,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .height(34.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { submitInput(cmd) }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            ) {
                                Text(
                                    text = label,
                                    color = EmeraldSuccess,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 6. Bottom Command & Boss Order Input Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = commandInput,
                        onValueChange = { commandInput = it },
                        placeholder = {
                            Text(
                                text = "serve / bot / mcp / adb বা যেকোনো কোড/অ্যাপ তৈরির আদেশ...",
                                color = TermMutedText.copy(alpha = 0.7f),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Text(
                                text = "$>",
                                color = EmeraldSuccess,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(start = 6.dp)
                            )
                        },
                        textStyle = TextStyle(
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp
                        ),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldSuccess,
                            unfocusedBorderColor = TermBorderSubtle,
                            focusedContainerColor = ObsidianCard,
                            unfocusedContainerColor = ObsidianCard,
                            cursorColor = EmeraldSuccess
                        ),
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitInput(commandInput) }),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("terminal_command_input")
                    )

                    IconButton(
                        onClick = { submitInput(commandInput) },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(EmeraldSuccess)
                            .testTag("terminal_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "কমান্ড চালান",
                            tint = Color.Black,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalHeaderBar(
    brainState: AutonomousBrainState,
    localFootprintBytes: Long,
    isDriveConnected: Boolean,
    onStopBrain: () -> Unit,
    onClose: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EmeraldSuccess.copy(alpha = 0.16f))
                    .border(1.dp, EmeraldSuccess.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
            ) {
                Icon(
                    imageVector = Icons.Default.Terminal,
                    contentDescription = null,
                    tint = EmeraldSuccess,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column {
                Text(
                    text = "ARCHER AGENT TERMINAL",
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudDone,
                        contentDescription = null,
                        tint = if (isDriveConnected) EmeraldSuccess else AmberWarning,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Drive-Only • Local: ${GoogleDriveMemorySyncService.formatHumanBytes(localFootprintBytes)}",
                        color = if (isDriveConnected) EmeraldSuccess else AmberWarning,
                        fontSize = 9.8.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (brainState.isActive) {
                Button(
                    onClick = onStopBrain,
                    colors = ButtonDefaults.buttonColors(containerColor = PulseRose, contentColor = Color.Black),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(36.dp)
                        .testTag("terminal_abort_button")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "থামান", modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("STOP", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(ObsidianCard)
                    .border(1.dp, TermBorderSubtle, CircleShape)
                    .testTag("terminal_close_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "টার্মিনাল বন্ধ করুন",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun TerminalConsoleStreamView(
    entries: List<TerminalLine>,
    isRunning: Boolean,
    activeLabel: String
) {
    val listState = rememberLazyListState()
    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            listState.animateScrollToItem(entries.lastIndex)
        }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(entries, key = { it.id }) { line ->
            val lineColor = when (line.kind) {
                TerminalLineKind.COMMAND -> EmeraldSuccess
                TerminalLineKind.THOUGHT -> ElectricCyan
                TerminalLineKind.STDOUT -> Color(0xFFD6F5E3)
                TerminalLineKind.STDERR -> PulseRose
                TerminalLineKind.SUCCESS -> EmeraldSuccess
                TerminalLineKind.RISK_GATE -> AmberWarning
                TerminalLineKind.SYSTEM -> TermMutedText
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (line.kind == TerminalLineKind.COMMAND || line.kind == TerminalLineKind.RISK_GATE) {
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(lineColor.copy(alpha = 0.08f))
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        } else {
                            Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        }
                    )
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "[${line.timestamp}] ${line.actor}",
                        color = lineColor.copy(alpha = 0.65f),
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    line.exitCode?.let { code ->
                        Text(
                            text = if (code == 0) "EXIT 0 ✓" else "EXIT $code ✕",
                            color = if (code == 0) EmeraldSuccess else PulseRose,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                Text(
                    text = line.text,
                    color = lineColor,
                    fontSize = 11.4.sp,
                    lineHeight = 16.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (line.kind == TerminalLineKind.COMMAND || line.kind == TerminalLineKind.SUCCESS) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Normal
                    }
                )
            }
        }

        if (isRunning) {
            item(key = "active_cursor") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                ) {
                    Text(
                        text = "▋ $activeLabel",
                        color = ElectricCyan,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun TerminalCodeAndSandboxTab(
    termState: AgentTerminalState,
    onCheckCode: () -> Unit,
    onRunCode: () -> Unit,
    onSaveCodeToDrive: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                Icon(Icons.Default.Code, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                Text(
                    text = if (termState.activeFileName.isNotBlank()) {
                        "${termState.activeFileName} (${termState.activeLanguage})"
                    } else {
                        "RAM কোড ওয়ার্কস্পেস খালি"
                    },
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (termState.activeCodeBuffer.isNotBlank()) {
                Text(
                    text = "${termState.activeCodeBuffer.lines().size} lines",
                    color = TermMutedText,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = onCheckCode,
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                Text("🔍 চেক", color = ElectricCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Button(
                onClick = onRunCode,
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(3.dp))
                Text("রান", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
            OutlinedButton(
                onClick = onSaveCodeToDrive,
                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.weight(1f).height(40.dp)
            ) {
                Text("☁️ Drive সেভ", color = EmeraldSuccess, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (termState.activeCodeBuffer.isBlank()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                Text(
                    text = "Drive বা GitHub থেকে যেকোনো কোড আনলে (যেমন: 'drive cat index.html' বা 'gh cat owner/repo file.js') এখানে লাইভ কোড ও স্যান্ডবক্স রানার দেখাবে — মোবাইলে কোনো ফাইল সেভ হবে না।",
                    color = TermMutedText,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else {
            // Source Code Viewer (top half)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ObsidianCard)
                    .border(1.dp, TermBorderSubtle, RoundedCornerShape(8.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp)
            ) {
                Text(
                    text = termState.activeCodeBuffer.take(8000),
                    color = Color(0xFFD6F5E3),
                    fontSize = 11.sp,
                    lineHeight = 15.5.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            // Live Isolated WebView JS/HTML Sandbox Runner (bottom half)
            val req = termState.pendingSandboxRequest
            val htmlToRender = req?.htmlDocument ?: termState.lastSandboxHtml
            if (htmlToRender.isNotBlank()) {
                Text(
                    text = "⚡ ISOLATED JS/HTML SANDBOX OUTPUT",
                    color = EmeraldSuccess,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(0.9f)
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, EmeraldSuccess.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                ) {
                    IsolatedTerminalSandboxWebView(
                        htmlDocument = htmlToRender,
                        requestId = req?.requestId ?: -1L,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun IsolatedTerminalSandboxWebView(
    htmlDocument: String,
    requestId: Long,
    modifier: Modifier = Modifier
) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                setBackgroundColor(android.graphics.Color.parseColor("#020403"))
                webChromeClient = WebChromeClient()
            }
        },
        update = { webView ->
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (requestId > 0L) {
                        view?.evaluateJavascript(
                            "(function(){ return window.__archerFlushSandbox ? window.__archerFlushSandbox() : JSON.stringify({ok:true, logs:''}); })()"
                        ) { raw ->
                            val decoded = runCatching {
                                val unquoted = JSONObject("{\"v\":$raw}").optString("v")
                                JSONObject(unquoted)
                            }.getOrNull()
                            val ok = decoded?.optBoolean("ok", true) ?: true
                            val logs = decoded?.optString("logs").orEmpty()
                            AgentTerminalEngine.submitSandboxResult(requestId, ok, logs)
                        }
                    }
                }
            }
            val currentTag = webView.tag as? Pair<*, *>
            if (currentTag != (requestId to htmlDocument.hashCode())) {
                webView.tag = requestId to htmlDocument.hashCode()
                webView.loadDataWithBaseURL(
                    "https://archer.sandbox.local/",
                    htmlDocument,
                    "text/html",
                    "UTF-8",
                    null
                )
            }
        },
        modifier = modifier
    )
}

@Composable
private fun TerminalStepTraceTab(brainState: AutonomousBrainState) {
    if (brainState.steps.isEmpty()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Psychology, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(36.dp))
                Text(
                    text = brainState.mode.labelBn,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "বস কোনো আদেশ দিলে অটোনমাস ব্রেইনের প্রতিটি ধাপ (চিন্তা → টুল → পর্যবেক্ষণ → অটো-ফিক্স) এখানে দেখা যাবে।",
                    color = TermMutedText,
                    fontSize = 11.5.sp
                )
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(brainState.steps, key = { it.stepIndex }) { step ->
                val ok = step.exitCode == 0
                Surface(
                    color = ObsidianCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, (if (ok) EmeraldSuccess else PulseRose).copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "STEP ${step.stepIndex} • ${step.toolName}",
                                color = if (ok) EmeraldSuccess else PulseRose,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = "${if (ok) "OK ✓" else "ERR"} • ${step.durationMs}ms",
                                color = TermMutedText,
                                fontSize = 9.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Text(
                            text = step.thoughtBn,
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "$ ${step.commandPreview}",
                            color = ElectricCyan,
                            fontSize = 10.2.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        if (step.observationSnippet.isNotBlank()) {
                            Text(
                                text = step.observationSnippet,
                                color = TermMutedText,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BossRiskApprovalGateCard(
    approval: PendingRiskApproval,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    Surface(
        color = Color(0xFF1A1405),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.4.dp, AmberWarning),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("boss_risk_approval_gate")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Default.Shield, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
                Text(
                    text = "⚠️ বসের অনুমোদন প্রয়োজন: ${approval.actionTitleBn}",
                    color = AmberWarning,
                    fontSize = 12.2.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Text(
                text = approval.riskReasonBn,
                color = Color.White,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
            Surface(
                color = ObsidianBackground,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "$ ${approval.commandPreview}",
                    color = ElectricCyan,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onReject,
                    border = BorderStroke(1.dp, PulseRose),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("boss_reject_risk_button")
                ) {
                    Text("বাতিল করুন", color = PulseRose, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                }
                Button(
                    onClick = onApprove,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("boss_approve_risk_button")
                ) {
                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("অনুমোদন দিন", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}
