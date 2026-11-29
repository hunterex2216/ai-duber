package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.service.PendingHubApproval
import com.example.service.WorkspaceFileEntry
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private val HudBorder = Color(0xFF143122)
private val HudMuted = Color(0xFF7FA392)
private val HudConsoleBg = Color(0xFF030805)

private val STARTER_HTML_TEMPLATE = """
<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Archer Sandbox Preview</title>
  <style>
    body { margin:0; min-height:100vh; display:grid; place-items:center; background:#050A08; color:#D6F5E3; font-family:monospace; }
    .card { padding:24px; border:1px solid #00FF88; border-radius:14px; background:#0B1611; text-align:center; max-width:340px; }
    button { margin-top:14px; padding:10px 18px; border:none; border-radius:8px; background:#00FF88; color:#050A08; font-weight:bold; cursor:pointer; }
  </style>
</head>
<body>
  <div class="card">
    <h2>Archer Antigravity Live</h2>
    <p id="status">Sandboxed loopback preview ready.</p>
    <button onclick="document.getElementById('status').textContent='Interactive JS active at ' + new Date().toLocaleTimeString()">Test Interaction</button>
  </div>
</body>
</html>
""".trimIndent()

/**
 * Full-Height 3-Tab Obsidian Dark + Neon Matrix Green HUD Overlay for the Antigravity Engine Hub
 * (`127.0.0.1:1235`), Private Workspace & Code Editor (`linux_root/workspace`), and Fetch-Safe
 * Sandboxed Live HTML Preview.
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
    val pendingApproval by AntigravityHubService.pendingApproval.collectAsState()
    val lastPreviewableHtmlPath by AntigravityHubService.lastPreviewableHtmlPath.collectAsState()

    // 0 = Console, 1 = Files & Code, 2 = Preview
    var selectedTab by remember { mutableIntStateOf(0) }
    var controlsExpanded by remember { mutableStateOf(true) }
    var taskInput by remember { mutableStateOf("") }
    var actionFeedback by remember { mutableStateOf("") }
    val consoleListState = rememberLazyListState()

    // Files & Code tab state
    var workspaceFiles by remember { mutableStateOf<List<WorkspaceFileEntry>>(emptyList()) }
    var editorFilePath by remember { mutableStateOf("") }
    var editorContent by remember { mutableStateOf("") }
    var editorDirty by remember { mutableStateOf(false) }
    var editorStatus by remember { mutableStateOf("") }

    // Preview tab state
    var selectedPreviewPath by remember { mutableStateOf("") }
    var previewReloadNonce by remember { mutableIntStateOf(0) }

    val refreshWorkspaceFiles: () -> Unit = {
        val loaded = AntigravityRuntimeManager.listAllWorkspaceFilesRecursive(context)
        workspaceFiles = loaded
        val htmls = loaded.map { it.relativePath }.filter { isHtmlPath(it) }
        if (selectedPreviewPath.isBlank() && htmls.isNotEmpty()) {
            selectedPreviewPath = htmls.first()
        }
    }

    LaunchedEffect(Unit) {
        AntigravityRuntimeManager.refreshStatus(context)
        AntigravityHubService.checkHubHealth()
        refreshWorkspaceFiles()
    }

    LaunchedEffect(selectedTab, lastPreviewableHtmlPath) {
        if (selectedTab != 0 || lastPreviewableHtmlPath.isNotBlank()) {
            refreshWorkspaceFiles()
        }
    }

    LaunchedEffect(actionFeedback) {
        if (actionFeedback.isNotBlank()) {
            delay(2800L)
            actionFeedback = ""
        }
    }

    LaunchedEffect(editorStatus) {
        if (editorStatus.isNotBlank()) {
            delay(2800L)
            editorStatus = ""
        }
    }

    LaunchedEffect(consoleLines.size, selectedTab) {
        if (selectedTab == 0 && consoleLines.isNotEmpty()) {
            consoleListState.animateScrollToItem(consoleLines.lastIndex)
        }
    }

    val openHtmlPreview: (String) -> Unit = { relPath ->
        refreshWorkspaceFiles()
        selectedPreviewPath = relPath
        previewReloadNonce += 1
        selectedTab = 2
    }

    val dispatchTask: (String) -> Unit = { raw ->
        val clean = raw.trim()
        if (clean.isNotBlank()) {
            taskInput = ""
            selectedTab = 0
            AntigravityHubService.sendTask(context, clean, geminiApiKey)
        }
    }

    val htmlFilePaths = remember(workspaceFiles) {
        workspaceFiles.map { it.relativePath }.filter { isHtmlPath(it) }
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
        BackHandler {
            if (selectedTab == 1 && editorFilePath.isNotBlank()) {
                editorFilePath = ""
                editorDirty = false
            } else if (selectedTab != 0) {
                selectedTab = 0
            } else {
                onDismiss()
            }
        }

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

                // 2. 3-TAB SEGMENTED HUD SWITCHER
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(HudConsoleBg)
                        .border(1.dp, HudBorder, RoundedCornerShape(11.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HudTabPill(
                        label = ">_ Console",
                        selected = selectedTab == 0,
                        accent = EmeraldSuccess,
                        indicatorColor = when {
                            pendingApproval != null -> AmberWarning
                            isTaskRunning -> ElectricCyan
                            else -> null
                        },
                        onClick = { selectedTab = 0 },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("antigravity_tab_console")
                    )
                    HudTabPill(
                        label = "Files (${workspaceFiles.size})",
                        selected = selectedTab == 1,
                        accent = ElectricCyan,
                        indicatorColor = null,
                        onClick = {
                            refreshWorkspaceFiles()
                            selectedTab = 1
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("antigravity_tab_files")
                    )
                    HudTabPill(
                        label = "Preview",
                        selected = selectedTab == 2,
                        accent = EmeraldSuccess,
                        indicatorColor = if (lastPreviewableHtmlPath.isNotBlank()) EmeraldSuccess else null,
                        onClick = {
                            refreshWorkspaceFiles()
                            if (lastPreviewableHtmlPath.isNotBlank() && selectedPreviewPath.isBlank()) {
                                selectedPreviewPath = lastPreviewableHtmlPath
                            }
                            previewReloadNonce += 1
                            selectedTab = 2
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("antigravity_tab_preview")
                    )
                }

                // 3. ACTIVE TAB CONTENT
                when (selectedTab) {
                    0 -> {
                        // TAB 0: ENGINE CONTROLS + INLINE APPROVAL + PREVIEW READY BANNER + LIVE CONSOLE
                        Column(
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(ObsidianCard)
                                .border(1.dp, HudBorder, RoundedCornerShape(12.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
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
                                IconButton(
                                    onClick = { controlsExpanded = !controlsExpanded },
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(HudConsoleBg)
                                        .border(1.dp, HudBorder, RoundedCornerShape(8.dp))
                                        .testTag("antigravity_toggle_controls_btn")
                                ) {
                                    Icon(
                                        imageVector = if (controlsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (controlsExpanded) "Collapse Controls" else "Expand Controls",
                                        tint = HudMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            AnimatedVisibility(visible = controlsExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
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
                                                    refreshWorkspaceFiles()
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

                        // HYBRID VOICE + INLINE APPROVAL GUARD CARD
                        pendingApproval?.let { approval ->
                            PendingApprovalGuardCard(
                                approval = approval,
                                onApprove = { AntigravityHubService.approvePendingAction() },
                                onReject = { AntigravityHubService.rejectPendingAction() }
                            )
                        }

                        // 1-TAP PREVIEW READY BANNER (WHENEVER AN HTML APP IS WRITTEN)
                        AnimatedVisibility(visible = lastPreviewableHtmlPath.isNotBlank()) {
                            PreviewReadyBanner(
                                filePath = lastPreviewableHtmlPath,
                                onOpenPreview = { openHtmlPreview(lastPreviewableHtmlPath) },
                                onDismissBanner = { AntigravityHubService.clearPreviewBanner() }
                            )
                        }

                        // QUICK MCP & HUB DIAGNOSTIC CHIPS
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val quickActions = listOf(
                                "📊 MCP Status" to { dispatchTask("/status") },
                                "📁 List Files" to { dispatchTask("/files") },
                                "👁 See Screen" to { dispatchTask("/see") },
                                "🔊 Speak Test" to { dispatchTask("/speak Archer Antigravity Hub online and connected.") },
                                "🎤 Speak & Listen" to { dispatchTask("/ask হ্যাঁ বলুন, এখন কোন কাজটি করব?") },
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

                        // LIVE MONOSPACE AGENT CONSOLE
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
                                        text = "Antigravity Autonomous Engine ready.\n\nSend any coding or device task below (e.g. \"Build a neon calculator in index.html\") or use /status, /files, /see, /speak, /ask.",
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
                                            line.contains("[OK]") || line.contains("[PREVIEW]") -> EmeraldSuccess
                                            line.contains("[MCP]") || line.contains("[STEP") -> ElectricCyan
                                            line.contains("[HUB]") || line.contains("[EXT-HUB]") || line.contains("[GUARD]") -> AmberWarning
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
                                                text = "▋ Running: ${activeTaskLabel.ifBlank { "Executing autonomous task..." }}",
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

                        // BOTTOM TASK DISPATCH INPUT BAR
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
                                        text = "Ask Antigravity to code an app or run an MCP task...",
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

                    1 -> {
                        // TAB 1: WORKSPACE FILE EXPLORER & MONOSPACE CODE EDITOR
                        AntigravityFilesAndCodeTab(
                            files = workspaceFiles,
                            selectedFilePath = editorFilePath,
                            fileContent = editorContent,
                            isDirty = editorDirty,
                            statusMessage = editorStatus,
                            onRefresh = {
                                refreshWorkspaceFiles()
                                editorStatus = "Workspace refreshed"
                            },
                            onSelectFile = { relPath ->
                                val (ok, contentOrErr) = AntigravityRuntimeManager.readWorkspaceFile(context, relPath)
                                if (ok) {
                                    editorFilePath = relPath
                                    editorContent = contentOrErr
                                    editorDirty = false
                                    editorStatus = ""
                                } else {
                                    editorStatus = contentOrErr.ifBlank { "Unable to open '$relPath' (missing or > 256 KB)" }
                                }
                            },
                            onBackToList = {
                                editorFilePath = ""
                                editorDirty = false
                                refreshWorkspaceFiles()
                            },
                            onContentChange = {
                                editorContent = it
                                editorDirty = true
                            },
                            onSaveFile = {
                                val saved = AntigravityRuntimeManager.writeWorkspaceFile(context, editorFilePath, editorContent)
                                if (saved != null) {
                                    editorDirty = false
                                    editorStatus = "Saved '$editorFilePath' (${editorContent.length} chars)"
                                    refreshWorkspaceFiles()
                                    if (isHtmlPath(editorFilePath)) {
                                        AntigravityHubService.notifyHtmlWritten(editorFilePath)
                                        previewReloadNonce += 1
                                    }
                                } else {
                                    editorStatus = "Save blocked (invalid path or > 256 KB)"
                                }
                            },
                            onCreateNewFile = { relPath ->
                                val initial = if (isHtmlPath(relPath)) STARTER_HTML_TEMPLATE else ""
                                val created = AntigravityRuntimeManager.writeWorkspaceFile(context, relPath, initial)
                                if (created != null) {
                                    refreshWorkspaceFiles()
                                    editorFilePath = relPath.trim().replace('\\', '/').trimStart('/')
                                    editorContent = initial
                                    editorDirty = false
                                    editorStatus = "Created '$editorFilePath'"
                                    if (isHtmlPath(editorFilePath)) {
                                        AntigravityHubService.notifyHtmlWritten(editorFilePath)
                                    }
                                } else {
                                    editorStatus = "Invalid filename (blocked path traversal)"
                                }
                            },
                            onOpenInPreview = { relPath ->
                                if (editorFilePath == relPath && editorDirty) {
                                    AntigravityRuntimeManager.writeWorkspaceFile(context, relPath, editorContent)
                                    editorDirty = false
                                }
                                openHtmlPreview(relPath)
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    else -> {
                        // TAB 2: FETCH-SAFE SANDBOXED LIVE HTML PREVIEW
                        AntigravityPreviewTab(
                            htmlFiles = htmlFilePaths,
                            selectedHtmlPath = selectedPreviewPath,
                            isHubRunning = isHubRunning,
                            isExternalMode = isExternalMode,
                            reloadNonce = previewReloadNonce,
                            onSelectHtml = { chosen ->
                                selectedPreviewPath = chosen
                                previewReloadNonce += 1
                            },
                            onRefresh = {
                                refreshWorkspaceFiles()
                                previewReloadNonce += 1
                            },
                            onStartHub = {
                                AntigravityHubService.setExternalHubMode(context, false)
                                AntigravityHubService.startHub(context, externalMode = false, geminiApiKey = geminiApiKey)
                                previewReloadNonce += 1
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PendingApprovalGuardCard(
    approval: PendingHubApproval,
    onApprove: () -> Unit,
    onReject: () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1A1405))
            .border(1.5.dp, AmberWarning, RoundedCornerShape(12.dp))
            .padding(11.dp)
            .testTag("antigravity_pending_approval_card")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Shield,
                contentDescription = "Approval Required",
                tint = AmberWarning,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = approval.title,
                    color = AmberWarning,
                    fontSize = 12.2.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = approval.detail,
                    color = Color.White,
                    fontSize = 11.2.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        if (approval.voicePromptActive) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = "Voice Listening",
                    tint = ElectricCyan,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "Live Voice listening (say Yes / No) or tap a button below",
                    color = ElectricCyan,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onApprove,
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldSuccess,
                    contentColor = Color.Black
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("antigravity_approve_action_btn")
            ) {
                Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("Approve", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
            }

            OutlinedButton(
                onClick = onReject,
                border = BorderStroke(1.2.dp, PulseRose),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("antigravity_reject_action_btn")
            ) {
                Icon(Icons.Default.Close, contentDescription = null, tint = PulseRose, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(5.dp))
                Text("Reject", color = PulseRose, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
    }
}

@Composable
private fun PreviewReadyBanner(
    filePath: String,
    onOpenPreview: () -> Unit,
    onDismissBanner: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(EmeraldSuccess.copy(alpha = 0.16f))
            .border(1.dp, EmeraldSuccess, RoundedCornerShape(11.dp))
            .clickable(onClick = onOpenPreview)
            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            .testTag("antigravity_preview_ready_banner")
    ) {
        Icon(
            imageVector = Icons.Default.Language,
            contentDescription = "Preview Ready",
            tint = EmeraldSuccess,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Preview Ready: $filePath",
                color = EmeraldSuccess,
                fontSize = 11.2.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Tap to open live in sandboxed Preview tab",
                color = Color(0xFFD6F5E3),
                fontSize = 9.8.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        IconButton(
            onClick = onDismissBanner,
            modifier = Modifier
                .size(40.dp)
                .testTag("antigravity_preview_banner_dismiss_btn")
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Dismiss Preview Banner",
                tint = HudMuted,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun HudTabPill(
    label: String,
    selected: Boolean,
    accent: Color,
    indicatorColor: Color?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.2f) else Color.Transparent,
        shape = RoundedCornerShape(8.dp),
        border = if (selected) BorderStroke(1.dp, accent.copy(alpha = 0.7f)) else null,
        modifier = modifier
            .height(40.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            if (indicatorColor != null) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(indicatorColor)
                )
                Spacer(modifier = Modifier.width(5.dp))
            }
            Text(
                text = label,
                color = if (selected) accent else HudMuted,
                fontSize = 10.6.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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

private fun isHtmlPath(path: String): Boolean {
    val low = path.lowercase(Locale.ROOT)
    return low.endsWith(".html") || low.endsWith(".htm")
}
