package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.service.AntigravityHubService
import com.example.service.AntigravityRuntimeManager
import com.example.service.AntigravitySetupState
import com.example.service.ArcherMultimodalMcpServer
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val HudBorder = Color(0xFF143122)
private val HudMuted = Color(0xFF7FA392)
private val HudConsoleBg = Color(0xFF030805)

/**
 * Full-Height Obsidian Dark + Neon Matrix Green HUD Overlay for the Antigravity Engine Hub
 * (`127.0.0.1:1235`), Private Workspace & Auto-MCP Setup (`127.0.0.1:1236`), and Live Agent Console.
 */
@Composable
fun AntigravityWorkspaceSheet(
    geminiApiKey: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val setupState by AntigravityRuntimeManager.setupState.collectAsState()
    val sandboxInfo by AntigravityRuntimeManager.sandboxInfo.collectAsState()
    val mcpState by ArcherMultimodalMcpServer.state.collectAsState()

    val isHubRunning by AntigravityHubService.isHubRunning.collectAsState()
    val isExternalMode by AntigravityHubService.isExternalHubMode.collectAsState()
    val isHubHealthy by AntigravityHubService.isHubHealthy.collectAsState()
    val isTaskRunning by AntigravityHubService.isTaskRunning.collectAsState()
    val activeTaskLabel by AntigravityHubService.activeTaskLabel.collectAsState()
    val consoleLines by AntigravityHubService.consoleLines.collectAsState()

    var taskInput by remember { mutableStateOf("") }
    var actionFeedback by remember { mutableStateOf("") }
    val consoleListState = rememberLazyListState()

    LaunchedEffect(Unit) {
        AntigravityRuntimeManager.refreshStatus(context)
        AntigravityHubService.checkHubHealth()
    }

    LaunchedEffect(actionFeedback) {
        if (actionFeedback.isNotBlank()) {
            delay(2800L)
            actionFeedback = ""
        }
    }

    LaunchedEffect(consoleLines.size) {
        if (consoleLines.isNotEmpty()) {
            consoleListState.animateScrollToItem(consoleLines.lastIndex)
        }
    }

    val dispatchTask: (String) -> Unit = { raw ->
        val clean = raw.trim()
        if (clean.isNotBlank()) {
            taskInput = ""
            AntigravityHubService.sendTask(context, clean, geminiApiKey)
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
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .align(Alignment.Center)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. HEADER BAR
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
                                .size(38.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(EmeraldSuccess.copy(alpha = 0.16f))
                                .border(1.dp, EmeraldSuccess.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Memory,
                                contentDescription = "Antigravity Engine",
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "ANTIGRAVITY ENGINE HUD",
                                color = Color.White,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = if (isHubRunning) {
                                    if (isExternalMode) "External Hub • 127.0.0.1:1235" else "Built-in Hub Live • 127.0.0.1:1235"
                                } else {
                                    "Standby • Auto-wired to MCP :1236"
                                },
                                color = if (isHubRunning) EmeraldSuccess else HudMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(ObsidianCard)
                            .border(1.dp, HudBorder, CircleShape)
                            .testTag("antigravity_sheet_close_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Antigravity Engine",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // 2. ENVIRONMENT & ENGINE STATUS CARD
                Column(
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ObsidianCard)
                        .border(1.dp, HudBorder, RoundedCornerShape(12.dp))
                        .padding(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatusMiniTile(
                            title = "Workspace",
                            value = if (sandboxInfo.isWorkspaceProvisioned && sandboxInfo.isMcpLinked) "READY" else "SETUP",
                            isOk = sandboxInfo.isWorkspaceProvisioned && sandboxInfo.isMcpLinked,
                            modifier = Modifier.weight(1f)
                        )
                        StatusMiniTile(
                            title = "Hub :1235",
                            value = when {
                                isHubRunning && isHubHealthy -> "ONLINE"
                                isHubRunning -> "WAIT"
                                else -> "STOPPED"
                            },
                            isOk = isHubRunning && isHubHealthy,
                            modifier = Modifier.weight(1f)
                        )
                        StatusMiniTile(
                            title = "MCP :1236",
                            value = if (mcpState.isRunning) "LINKED" else "OFFLINE",
                            isOk = mcpState.isRunning,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Dual-Mode Switcher: Built-in Hub vs External agy --hub
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(HudConsoleBg)
                            .border(1.dp, HudBorder, RoundedCornerShape(9.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ModeTogglePill(
                            label = "⚡ Built-in Kotlin Hub",
                            selected = !isExternalMode,
                            accent = EmeraldSuccess,
                            onClick = { AntigravityHubService.setExternalHubMode(context, false) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("antigravity_mode_builtin_btn")
                        )
                        ModeTogglePill(
                            label = "🔗 External agy --hub",
                            selected = isExternalMode,
                            accent = ElectricCyan,
                            onClick = { AntigravityHubService.setExternalHubMode(context, true) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("antigravity_mode_external_btn")
                        )
                    }

                    // Live Setup Progress Bar
                    when (val st = setupState) {
                        is AntigravitySetupState.PreparingWorkspace -> {
                            LinearProgressIndicator(
                                progress = { st.progress },
                                color = ElectricCyan,
                                trackColor = HudBorder,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                            Text(
                                text = "Preparing private workspace & directories (${(st.progress * 100).toInt()}%)...",
                                color = ElectricCyan,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        is AntigravitySetupState.ConfiguringMcp -> {
                            LinearProgressIndicator(
                                color = EmeraldSuccess,
                                trackColor = HudBorder,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp))
                            )
                            Text(
                                text = "Writing settings.json & syncing Bearer token (127.0.0.1:1236)...",
                                color = EmeraldSuccess,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        is AntigravitySetupState.Error -> {
                            Text(
                                text = "⚠️ ${st.message}",
                                color = PulseRose,
                                fontSize = 10.2.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }

                        else -> Unit
                    }

                    // One-Tap Action Row 1: Setup Workspace + MCP | Start / Stop Hub
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    val ok = AntigravityRuntimeManager.setupEmbeddedEnvironment(context)
                                    actionFeedback = if (ok) {
                                        "Workspace & MCP config ready"
                                    } else {
                                        "Setup failed — see status"
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ElectricCyan,
                                contentColor = Color.Black
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .height(48.dp)
                                .testTag("antigravity_setup_env_btn")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (sandboxInfo.isMcpLinked) "Setup Ready ✓" else "Setup Workspace + MCP",
                                fontSize = 10.8.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Button(
                            onClick = {
                                if (isHubRunning) {
                                    AntigravityHubService.stopHub(context)
                                    actionFeedback = "Antigravity Hub stopped"
                                } else {
                                    AntigravityHubService.startHub(context, isExternalMode, geminiApiKey)
                                    actionFeedback = "Antigravity Hub started on :1235"
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isHubRunning) PulseRose else EmeraldSuccess,
                                contentColor = Color.Black
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(0.85f)
                                .height(48.dp)
                                .testTag("antigravity_start_stop_hub_btn")
                        ) {
                            Icon(
                                imageVector = if (isHubRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = if (isHubRunning) "Stop Hub" else "Start Hub",
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isHubRunning) "Stop Hub" else "Start Hub",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    // One-Tap Action Row 2: Re-sync MCP Token | Copy Termux/PC Companion Setup
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val ok = AntigravityRuntimeManager.resyncMcpToken(context)
                                    actionFeedback = if (ok) "MCP token synced to settings.json" else "Token sync failed"
                                }
                            },
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.55f)),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("antigravity_resync_mcp_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Re-sync MCP Token", color = EmeraldSuccess, fontSize = 10.2.sp, fontWeight = FontWeight.Bold)
                        }

                        OutlinedButton(
                            onClick = {
                                val cmd = AntigravityRuntimeManager.buildTermuxCompanionSetupCommand(context)
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Antigravity Termux/PC Setup", cmd))
                                actionFeedback = "Termux / PC setup command copied"
                            },
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("antigravity_copy_companion_btn")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy Termux/PC Setup", color = ElectricCyan, fontSize = 10.2.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (actionFeedback.isNotBlank()) {
                        Text(
                            text = "✓ $actionFeedback",
                            color = ElectricCyan,
                            fontSize = 10.2.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                // 3. QUICK MCP & HUB DIAGNOSTIC CHIPS
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val quickActions = listOf(
                        "📊 MCP Status" to { dispatchTask("/status") },
                        "👁 See Screen" to { dispatchTask("/see") },
                        "🔊 Speak Test" to { dispatchTask("/speak Archer Antigravity Hub online and connected.") },
                        "🎤 Speak & Listen" to { dispatchTask("/ask হ্যাঁ বলুন, এখন কোন কাজটি করব?") },
                        "🩺 Check :1235" to {
                            scope.launch {
                                val ok = AntigravityHubService.checkHubHealth()
                                actionFeedback = if (ok) "127.0.0.1:1235 healthy ✓" else "127.0.0.1:1235 unreachable"
                            }
                        },
                        "🧹 Clear" to { AntigravityHubService.clearConsole() }
                    )
                    quickActions.forEach { (label, onTap) ->
                        Surface(
                            color = ObsidianCard,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.38f)),
                            modifier = Modifier
                                .height(36.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onTap() }
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 10.dp)
                            ) {
                                Text(
                                    text = label,
                                    color = EmeraldSuccess,
                                    fontSize = 10.4.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // 4. LIVE MONOSPACE AGENT CONSOLE
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(HudConsoleBg)
                        .border(
                            1.dp,
                            if (isTaskRunning) ElectricCyan.copy(alpha = 0.65f) else EmeraldSuccess.copy(alpha = 0.30f),
                            RoundedCornerShape(12.dp)
                        )
                ) {
                    if (consoleLines.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(18.dp)
                        ) {
                            Text(
                                text = "Antigravity Engine Console ready.\n\nTap 'Setup Workspace + MCP' and 'Start Hub' above, or send a prompt below (/status, /see, /speak <text>, /ask <text>, or any coding task).",
                                color = HudMuted,
                                fontSize = 11.5.sp,
                                lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    } else {
                        LazyColumn(
                            state = consoleListState,
                            contentPadding = PaddingValues(10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("antigravity_live_console_list")
                        ) {
                            itemsIndexed(consoleLines, key = { idx, _ -> "agy_line_$idx" }) { _, line ->
                                val lineColor = when {
                                    line.contains("[ERR]") -> PulseRose
                                    line.contains("[OK]") -> EmeraldSuccess
                                    line.contains("[MCP]") || line.contains("[STEP") -> ElectricCyan
                                    line.contains("[HUB]") || line.contains("[EXT-HUB]") -> AmberWarning
                                    else -> Color(0xFFD6F5E3)
                                }
                                Text(
                                    text = line,
                                    color = lineColor,
                                    fontSize = 11.2.sp,
                                    lineHeight = 15.5.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            if (isTaskRunning) {
                                item(key = "running_indicator") {
                                    Text(
                                        text = "▋ Running: ${activeTaskLabel.ifBlank { "Executing agent task..." }}",
                                        color = ElectricCyan,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 5. BOTTOM TASK DISPATCH INPUT BAR
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = taskInput,
                        onValueChange = { taskInput = it },
                        placeholder = {
                            Text(
                                text = "Dispatch task to Antigravity Hub (/status, /see, or coding prompt)...",
                                color = HudMuted.copy(alpha = 0.7f),
                                fontSize = 11.2.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        textStyle = TextStyle(
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        ),
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldSuccess,
                            unfocusedBorderColor = HudBorder,
                            focusedContainerColor = ObsidianCard,
                            unfocusedContainerColor = ObsidianCard,
                            cursorColor = EmeraldSuccess
                        ),
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { dispatchTask(taskInput) }),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("antigravity_task_input")
                    )

                    if (isTaskRunning) {
                        IconButton(
                            onClick = { AntigravityHubService.stopCurrentTask() },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(PulseRose)
                                .testTag("antigravity_stop_task_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = "Stop Current Task",
                                tint = Color.Black,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        IconButton(
                            onClick = { dispatchTask(taskInput) },
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(EmeraldSuccess)
                                .testTag("antigravity_send_task_btn")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send Task to Antigravity",
                                tint = Color.Black,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusMiniTile(
    title: String,
    value: String,
    isOk: Boolean,
    modifier: Modifier = Modifier
) {
    val accent = if (isOk) EmeraldSuccess else AmberWarning
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(HudConsoleBg)
            .border(1.dp, accent.copy(alpha = 0.42f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            text = title,
            color = HudMuted,
            fontSize = 9.2.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = value,
                color = accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ModeTogglePill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.2f) else Color.Transparent,
        shape = RoundedCornerShape(7.dp),
        border = if (selected) BorderStroke(1.dp, accent.copy(alpha = 0.65f)) else null,
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = label,
                color = if (selected) accent else HudMuted,
                fontSize = 10.2.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
