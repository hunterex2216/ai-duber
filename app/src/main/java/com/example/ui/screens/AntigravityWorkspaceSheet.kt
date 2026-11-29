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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.example.service.AdbConnectionStatus
import com.example.service.AgentChatMessage
import com.example.service.AntigravityAdbBridge
import com.example.service.AntigravityAuthManager
import com.example.service.AntigravityGitEngine
import com.example.service.AntigravityHubService
import com.example.service.AntigravityMiniAppsManager
import com.example.service.AntigravityProviderRouter
import com.example.service.AntigravityQuotaTracker
import com.example.service.AntigravityRuntimeManager
import com.example.service.AntigravitySessionStore
import com.example.service.ArcherMultimodalMcpServer
import com.example.service.DiffLineKind
import com.example.service.FileDiffArtifact
import com.example.service.GoogleDriveMemorySyncService
import com.example.service.PendingHubApproval
import com.example.service.PrivateSpaceVault
import com.example.service.QuotaHealthState
import com.example.service.SubagentEvent
import com.example.service.SubagentStatus
import com.example.service.WorkspaceFileEntry
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NeuralViolet
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private val HudBorder = Color(0xFF233554)
private val HudMuted = Color(0xFF8FA7CC)

/**
 * Full-Screen AntiGem Holographic Mobile IDE & Agentic Workspace inside Archer AI.
 *
 * Keeps Voice Home as the main root screen and opens this edge-to-edge full-screen IDE with:
 * - Collapsible Holographic Side Drawer (Multi-Session History + File Tree Explorer with Git badges)
 * - In-IDE Live Voice Pulse toggle & Model + Live Quota Gauge header selector
 * - 6 Clean Bottom HUD Views:
 *   0 = Agent (Streaming Thoughts, Subagent Trackers, Interactive Unified Diffs w/ Revert, Hybrid Guard)
 *   1 = Editor (Persistent Multi-Tab Syntax-Highlighted IDE + Find/Replace + Quick-Keys)
 *   2 = Git (Built-in Branch/Stage/Diff/Commit/History Client + Drive Backup)
 *   3 = Shell (Sandbox + Wireless ADB TCP + Termux Companion Bridge + Quick-Keys)
 *   4 = Web (Built-in Dev Browser, Localhost Preview & DevTools Console)
 *   5 = Hub+ (Models & Live Quota Gauges / Google Login, Mini-Apps Catalog, AES-256-GCM Private Vault)
 */
@Composable
fun AntigravityWorkspaceSheet(
    geminiApiKey: String,
    isLiveVoiceActive: Boolean = false,
    isVoiceSpeaking: Boolean = false,
    onToggleLiveVoice: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val mcpState by ArcherMultimodalMcpServer.state.collectAsState()
    val isHubRunning by AntigravityHubService.isHubRunning.collectAsState()
    val isExternalMode by AntigravityHubService.isExternalHubMode.collectAsState()
    val isHubHealthy by AntigravityHubService.isHubHealthy.collectAsState()
    val isTaskRunning by AntigravityHubService.isTaskRunning.collectAsState()
    val consoleLines by AntigravityHubService.consoleLines.collectAsState()
    val chatMessages by AntigravityHubService.chatMessages.collectAsState()
    val selectedModel by AntigravityHubService.selectedModel.collectAsState()
    val availableModels by AntigravityHubService.availableModels.collectAsState()
    val pendingApproval by AntigravityHubService.pendingApproval.collectAsState()
    val lastPreviewableHtmlPath by AntigravityHubService.lastPreviewableHtmlPath.collectAsState()
    val isVaultUnlocked by PrivateSpaceVault.isUnlocked.collectAsState()
    val authState by AntigravityAuthManager.state.collectAsState()
    val adbState by AntigravityAdbBridge.state.collectAsState()
    val driveState by GoogleDriveMemorySyncService.state.collectAsState()
    val gitState by AntigravityGitEngine.state.collectAsState()
    val quotaMap by AntigravityQuotaTracker.state.collectAsState()
    val sessions by AntigravitySessionStore.sessions.collectAsState()
    val activeSessionId by AntigravitySessionStore.activeSessionId.collectAsState()

    // 0=Agent, 1=Editor, 2=Git, 3=Shell, 4=Web, 5=Hub+
    var selectedTab by remember { mutableIntStateOf(0) }
    // Inside Hub+: 0=Account+Quota, 1=Mini-Apps, 2=Vault
    var hubSubTab by remember { mutableIntStateOf(0) }
    var drawerSection by remember { mutableIntStateOf(1) } // 0=Sessions, 1=Explorer
    var controlsExpanded by remember { mutableStateOf(false) }
    var showRawLogs by remember { mutableStateOf(false) }
    var modelMenuExpanded by remember { mutableStateOf(false) }
    var taskInput by remember { mutableStateOf("") }
    var actionFeedback by remember { mutableStateOf("") }

    val editorController = remember { IdeEditorController() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val chatListState = rememberLazyListState()
    val rawLogListState = rememberLazyListState()

    var workspaceFiles by remember { mutableStateOf<List<WorkspaceFileEntry>>(emptyList()) }
    var selectedPreviewPath by remember { mutableStateOf("") }
    var previewReloadNonce by remember { mutableIntStateOf(0) }

    val refreshWorkspaceFiles: () -> Unit = {
        val loaded = AntigravityRuntimeManager.listAllWorkspaceFilesRecursive(context)
        workspaceFiles = loaded
        AntigravityGitEngine.refreshStatus(context)
        val htmls = loaded.filter { !it.isDirectory }.map { it.relativePath }.filter { isHtmlFilePath(it) }
        if (selectedPreviewPath.isBlank() && htmls.isNotEmpty()) {
            selectedPreviewPath = htmls.first()
        }
    }

    LaunchedEffect(Unit) {
        AntigravityAuthManager.initialize(context)
        AntigravityProviderRouter.initialize(context)
        AntigravityAdbBridge.initialize(context)
        AntigravityHubService.initializeSessions(context)
        AntigravityRuntimeManager.refreshStatus(context)
        AntigravityHubService.checkHubHealth()
        AntigravityHubService.refreshAvailableModels(context)
        PrivateSpaceVault.refreshState(context)
        refreshWorkspaceFiles()
    }

    LaunchedEffect(selectedTab, lastPreviewableHtmlPath, chatMessages.size) {
        if (selectedTab in listOf(1, 2, 4) || lastPreviewableHtmlPath.isNotBlank()) {
            refreshWorkspaceFiles()
        }
    }

    LaunchedEffect(actionFeedback) {
        if (actionFeedback.isNotBlank()) {
            delay(2800L)
            actionFeedback = ""
        }
    }

    LaunchedEffect(chatMessages.size, selectedTab, showRawLogs) {
        if (selectedTab == 0 && !showRawLogs && chatMessages.isNotEmpty()) {
            chatListState.animateScrollToItem(chatMessages.lastIndex)
        }
    }

    LaunchedEffect(consoleLines.size, selectedTab, showRawLogs) {
        if (selectedTab == 0 && showRawLogs && consoleLines.isNotEmpty()) {
            rawLogListState.animateScrollToItem(consoleLines.lastIndex)
        }
    }

    val openInBrowser: (String) -> Unit = { relPath ->
        refreshWorkspaceFiles()
        selectedPreviewPath = relPath
        previewReloadNonce += 1
        selectedTab = 4
    }

    val openInEditor: (String) -> Unit = { relPath ->
        if (editorController.openFile(context, relPath)) {
            selectedTab = 1
        }
        scope.launch { drawerState.close() }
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
        workspaceFiles.filter { !it.isDirectory }.map { it.relativePath }.filter { isHtmlFilePath(it) }
    }

    val activeSessionTitle = remember(sessions, activeSessionId) {
        sessions.firstOrNull { it.id == activeSessionId }?.title ?: "Antigravity Brain"
    }

    val activeProvider = remember(selectedModel) {
        AntigravityProviderRouter.resolveProviderForModel(selectedModel)
    }
    val activeQuota = quotaMap[activeProvider] ?: AntigravityQuotaTracker.snapshotForModel(selectedModel)
    val gitPendingCount = gitState.stagedFiles.size + gitState.unstagedFiles.size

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
            when {
                drawerState.isOpen -> scope.launch { drawerState.close() }
                selectedTab != 0 -> selectedTab = 0
                else -> onDismiss()
            }
        }

        val ideMainScaffold: @Composable (Boolean) -> Unit = { isWideTablet ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF0A1224), ObsidianBackground, Color(0xFF050811))
                        )
                    )
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .testTag("antigravity_fullscreen_ide")
            ) {
                // 1. TOP HOLOGRAPHIC HUD HEADER BAR
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurface.copy(alpha = 0.94f))
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                ) {
                    if (!isWideTablet) {
                        IconButton(
                            onClick = {
                                drawerSection = if (selectedTab == 1) 1 else 0
                                scope.launch { drawerState.open() }
                            },
                            modifier = Modifier.size(44.dp).testTag("ide_drawer_menu_button")
                        ) {
                            Icon(Icons.Default.Menu, contentDescription = "Open Sessions & Explorer", tint = ElectricCyan, modifier = Modifier.size(21.dp))
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isTaskRunning -> ElectricCyan
                                            isHubRunning || isHubHealthy -> EmeraldSuccess
                                            else -> AmberWarning
                                        }
                                    )
                            )
                            Text(
                                text = activeSessionTitle,
                                color = Color(0xFFEAF0FF),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val adbTag = if (adbState.status == AdbConnectionStatus.CONNECTED) "ADB✓" else "A11y"
                        val driveTag = if (driveState.isConnected) "Drive✓" else "Local"
                        val mcpTag = if (mcpState.isRunning) "15 MCP✓" else "15 MCP"
                        Text(
                            text = "${gitState.currentBranch} • $mcpTag • $driveTag • $adbTag",
                            color = HudMuted,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Model + Live Quota Pill Selector
                    Box {
                        val quotaTint = when (activeQuota.health) {
                            QuotaHealthState.THROTTLED -> AmberWarning
                            QuotaHealthState.ERROR -> PulseRose
                            QuotaHealthState.ACTIVE -> ElectricCyan
                            else -> NeuralViolet
                        }
                        Surface(
                            color = quotaTint.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, quotaTint.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .height(38.dp)
                                .clickable { modelMenuExpanded = true }
                                .testTag("ide_model_quota_pill")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.padding(horizontal = 8.dp)
                            ) {
                                Column {
                                    Text(
                                        text = selectedModel.take(14),
                                        color = ElectricCyan,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "RPM ${activeQuota.requestsLastMinute}/${activeQuota.rpmLimitHint}" +
                                            if (activeQuota.avgLatencyMs > 0) " • ${activeQuota.avgLatencyMs}ms" else "",
                                        color = quotaTint,
                                        fontSize = 8.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1
                                    )
                                }
                                Icon(Icons.Default.ArrowDropDown, contentDescription = "Select Model", tint = ElectricCyan, modifier = Modifier.size(16.dp))
                            }
                        }

                        DropdownMenu(
                            expanded = modelMenuExpanded,
                            onDismissRequest = { modelMenuExpanded = false },
                            modifier = Modifier.background(ObsidianCard)
                        ) {
                            availableModels.forEach { model ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (model == selectedModel) "● $model" else model,
                                            color = if (model == selectedModel) ElectricCyan else Color(0xFFEAF0FF),
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    },
                                    onClick = {
                                        modelMenuExpanded = false
                                        AntigravityHubService.setSelectedModel(model)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "⚙ View Live Quota & Add Keys...",
                                        color = NeuralViolet,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                },
                                onClick = {
                                    modelMenuExpanded = false
                                    hubSubTab = 0
                                    selectedTab = 5
                                }
                            )
                        }
                    }

                    // Mini Live Voice Pulse Trigger (hands-free Multimodal Live right from IDE!)
                    Surface(
                        color = if (isLiveVoiceActive) ElectricCyan.copy(alpha = 0.22f) else ObsidianCard,
                        shape = CircleShape,
                        border = BorderStroke(
                            1.2.dp,
                            when {
                                isVoiceSpeaking -> EmeraldSuccess
                                isLiveVoiceActive -> ElectricCyan
                                else -> HudBorder
                            }
                        ),
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable { onToggleLiveVoice() }
                            .testTag("ide_voice_pulse_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = if (isLiveVoiceActive) "Stop Live Voice" else "Start Live Voice",
                                tint = when {
                                    isVoiceSpeaking -> EmeraldSuccess
                                    isLiveVoiceActive -> ElectricCyan
                                    else -> HudMuted
                                },
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Return to Voice Home
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(44.dp).testTag("ide_close_return_voice_home")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Return to Voice Home", tint = HudMuted, modifier = Modifier.size(20.dp))
                    }
                }

                // Thin glowing HUD divider
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(ElectricCyan.copy(alpha = 0.6f), NeuralViolet.copy(alpha = 0.5f), ElectricCyan.copy(alpha = 0.15f))
                            )
                        )
                )

                // Toast / Action Feedback Strip
                AnimatedVisibility(visible = actionFeedback.isNotBlank()) {
                    Text(
                        text = actionFeedback,
                        color = EmeraldSuccess,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ObsidianCard)
                            .padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }

                // 2. MAIN VIEWPORT CONTENT
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    when (selectedTab) {
                        0 -> {
                            AntigravityAgentConsoleView(
                                chatMessages = chatMessages,
                                consoleLines = consoleLines,
                                isHubRunning = isHubRunning,
                                isExternalMode = isExternalMode,
                                isHubHealthy = isHubHealthy,
                                isTaskRunning = isTaskRunning,
                                isSignedIn = authState.isSignedIn,
                                pendingApproval = pendingApproval,
                                lastPreviewableHtmlPath = lastPreviewableHtmlPath,
                                controlsExpanded = controlsExpanded,
                                showRawLogs = showRawLogs,
                                taskInput = taskInput,
                                chatListState = chatListState,
                                rawLogListState = rawLogListState,
                                onToggleControls = { controlsExpanded = !controlsExpanded },
                                onToggleRawLogs = { showRawLogs = !showRawLogs },
                                onTaskInputChange = { taskInput = it },
                                onDispatchTask = dispatchTask,
                                onOpenInBrowser = openInBrowser,
                                onOpenInEditor = openInEditor,
                                onRevertDiff = { diff ->
                                    val msg = AntigravityHubService.revertFileDiff(context, diff)
                                    refreshWorkspaceFiles()
                                    actionFeedback = msg
                                },
                                onStartStopHub = {
                                    if (isHubRunning) AntigravityHubService.stopHub(context)
                                    else AntigravityHubService.startHub(context, isExternalMode, geminiApiKey)
                                },
                                onToggleExternalMode = {
                                    AntigravityHubService.setExternalHubMode(context, !isExternalMode)
                                },
                                onNewSession = {
                                    AntigravityHubService.startNewSession(context)
                                    actionFeedback = "Started new agent session"
                                },
                                onOpenSessionsDrawer = {
                                    drawerSection = 0
                                    scope.launch { drawerState.open() }
                                },
                                onCopyText = { text ->
                                    copyToClipboard(context, "Antigravity Output", text)
                                    actionFeedback = "Copied to clipboard"
                                }
                            )
                        }

                        1 -> {
                            AntigravityMobileIdeTab(
                                controller = editorController,
                                files = workspaceFiles,
                                onOpenDrawerExplorer = {
                                    drawerSection = 1
                                    scope.launch { drawerState.open() }
                                },
                                onRefreshFiles = refreshWorkspaceFiles,
                                onOpenInBrowser = openInBrowser,
                                onPinMiniApp = { path ->
                                    val name = path.substringAfterLast('/').substringBeforeLast('.')
                                        .replaceFirstChar { it.uppercase() }
                                    val (ok, html) = AntigravityRuntimeManager.readWorkspaceFile(context, path)
                                    if (ok) {
                                        AntigravityMiniAppsManager.saveMiniApp(
                                            context = context,
                                            id = name.lowercase(Locale.ROOT),
                                            name = name,
                                            description = "Pinned from $path",
                                            icon = "⚡",
                                            accentHex = "#00E5FF",
                                            htmlContent = html
                                        )
                                        actionFeedback = "Pinned '$name' as Mini-App"
                                        hubSubTab = 1
                                        selectedTab = 5
                                    } else {
                                        actionFeedback = "Unable to read $path for Mini-App"
                                    }
                                }
                            )
                        }

                        2 -> {
                            AntigravityGitClientTab(
                                onOpenFileInEditor = openInEditor,
                                onWorkspaceChanged = refreshWorkspaceFiles
                            )
                        }

                        3 -> {
                            AntigravityTerminalTab(
                                modifier = Modifier.padding(8.dp)
                            )
                        }

                        4 -> {
                            AntigravityBrowserTab(
                                htmlFiles = htmlFilePaths,
                                selectedHtmlPath = selectedPreviewPath,
                                isHubRunning = isHubRunning,
                                isExternalMode = isExternalMode,
                                reloadNonce = previewReloadNonce,
                                onSelectHtml = { selectedPreviewPath = it },
                                onRefresh = refreshWorkspaceFiles,
                                onStartHub = { AntigravityHubService.startHub(context, isExternalMode, geminiApiKey) },
                                modifier = Modifier.padding(8.dp)
                            )
                        }

                        5 -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Segmented switcher: Models & Quota | Mini-Apps | Private Vault
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    HubSubTabChip(
                                        label = "Models & Quota",
                                        selected = hubSubTab == 0,
                                        accent = ElectricCyan,
                                        onClick = { hubSubTab = 0 },
                                        modifier = Modifier.weight(1f).testTag("hub_subtab_models")
                                    )
                                    HubSubTabChip(
                                        label = "Mini-Apps",
                                        selected = hubSubTab == 1,
                                        accent = NeuralViolet,
                                        onClick = { hubSubTab = 1 },
                                        modifier = Modifier.weight(1f).testTag("hub_subtab_apps")
                                    )
                                    HubSubTabChip(
                                        label = if (isVaultUnlocked) "Vault 🔓" else "Vault 🔒",
                                        selected = hubSubTab == 2,
                                        accent = EmeraldSuccess,
                                        onClick = { hubSubTab = 2 },
                                        modifier = Modifier.weight(1f).testTag("hub_subtab_vault")
                                    )
                                }

                                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                    when (hubSubTab) {
                                        0 -> AntigravityAccountTab()
                                        1 -> AntigravityMiniAppsTab(
                                            onRequestBuildMiniApp = {
                                                selectedTab = 0
                                                taskInput = "Create a sleek interactive HTML Mini-App in the workspace with clean neon styling"
                                            }
                                        )
                                        else -> AntigravityPrivateSpaceTab()
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. BOTTOM HOLOGRAPHIC IDE NAVIGATION BAR (6 Clean Tabs, 48dp+ Targets)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(HudBorder)
                )
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianSurface)
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("ide_bottom_nav_bar")
                ) {
                    IdeBottomNavItem(
                        icon = Icons.Default.Psychology,
                        label = "Agent",
                        selected = selectedTab == 0,
                        accent = ElectricCyan,
                        badge = if (isTaskRunning) "•" else "",
                        onClick = { selectedTab = 0 },
                        modifier = Modifier.weight(1f).testTag("ide_nav_agent")
                    )
                    IdeBottomNavItem(
                        icon = Icons.Default.Code,
                        label = "Editor",
                        selected = selectedTab == 1,
                        accent = ElectricCyan,
                        badge = if (editorController.openTabs.isNotEmpty()) "${editorController.openTabs.size}" else "",
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.weight(1f).testTag("ide_nav_editor")
                    )
                    IdeBottomNavItem(
                        icon = Icons.Default.AccountTree,
                        label = "Git",
                        selected = selectedTab == 2,
                        accent = NeuralViolet,
                        badge = if (gitPendingCount > 0) "$gitPendingCount" else "",
                        onClick = { selectedTab = 2 },
                        modifier = Modifier.weight(1f).testTag("ide_nav_git")
                    )
                    IdeBottomNavItem(
                        icon = Icons.Default.Terminal,
                        label = "Shell",
                        selected = selectedTab == 3,
                        accent = EmeraldSuccess,
                        badge = if (adbState.status == AdbConnectionStatus.CONNECTED) "ADB" else "",
                        onClick = { selectedTab = 3 },
                        modifier = Modifier.weight(1f).testTag("ide_nav_shell")
                    )
                    IdeBottomNavItem(
                        icon = Icons.Default.Language,
                        label = "Web",
                        selected = selectedTab == 4,
                        accent = ElectricCyan,
                        badge = if (lastPreviewableHtmlPath.isNotBlank()) "•" else "",
                        onClick = { selectedTab = 4 },
                        modifier = Modifier.weight(1f).testTag("ide_nav_web")
                    )
                    IdeBottomNavItem(
                        icon = Icons.Default.Tune,
                        label = "Hub+",
                        selected = selectedTab == 5,
                        accent = NeuralViolet,
                        badge = if (authState.isSignedIn) "✓" else "",
                        onClick = { selectedTab = 5 },
                        modifier = Modifier.weight(1f).testTag("ide_nav_hub")
                    )
                }
            }
        }

        // Responsive Tablet Split Pane vs Phone ModalNavigationDrawer
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isWideTablet = maxWidth >= 840.dp
            if (isWideTablet) {
                Row(modifier = Modifier.fillMaxSize().background(ObsidianBackground)) {
                    AntigravityIdeDrawerContent(
                        workspaceFiles = workspaceFiles,
                        activeEditorPath = editorController.activeTabPath,
                        initialSection = drawerSection,
                        onSelectSession = { sid ->
                            AntigravityHubService.switchSession(context, sid)
                            selectedTab = 0
                        },
                        onCreateNewSession = {
                            AntigravityHubService.startNewSession(context)
                            selectedTab = 0
                        },
                        onOpenFile = openInEditor,
                        onWorkspaceChanged = refreshWorkspaceFiles
                    )
                    Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(HudBorder))
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        ideMainScaffold(true)
                    }
                }
            } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    drawerContent = {
                        ModalDrawerSheet(
                            drawerContainerColor = ObsidianBackground,
                            drawerContentColor = Color(0xFFEAF0FF),
                            modifier = Modifier.width(304.dp)
                        ) {
                            AntigravityIdeDrawerContent(
                                workspaceFiles = workspaceFiles,
                                activeEditorPath = editorController.activeTabPath,
                                initialSection = drawerSection,
                                onSelectSession = { sid ->
                                    AntigravityHubService.switchSession(context, sid)
                                    selectedTab = 0
                                    scope.launch { drawerState.close() }
                                },
                                onCreateNewSession = {
                                    AntigravityHubService.startNewSession(context)
                                    selectedTab = 0
                                    scope.launch { drawerState.close() }
                                },
                                onOpenFile = openInEditor,
                                onWorkspaceChanged = refreshWorkspaceFiles
                            )
                        }
                    }
                ) {
                    ideMainScaffold(false)
                }
            }
        }
    }
}

@Composable
private fun AntigravityAgentConsoleView(
    chatMessages: List<AgentChatMessage>,
    consoleLines: List<String>,
    isHubRunning: Boolean,
    isExternalMode: Boolean,
    isHubHealthy: Boolean,
    isTaskRunning: Boolean,
    isSignedIn: Boolean,
    pendingApproval: PendingHubApproval?,
    lastPreviewableHtmlPath: String,
    controlsExpanded: Boolean,
    showRawLogs: Boolean,
    taskInput: String,
    chatListState: androidx.compose.foundation.lazy.LazyListState,
    rawLogListState: androidx.compose.foundation.lazy.LazyListState,
    onToggleControls: () -> Unit,
    onToggleRawLogs: () -> Unit,
    onTaskInputChange: (String) -> Unit,
    onDispatchTask: (String) -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onOpenInEditor: (String) -> Unit,
    onRevertDiff: (FileDiffArtifact) -> Unit,
    onStartStopHub: () -> Unit,
    onToggleExternalMode: () -> Unit,
    onNewSession: () -> Unit,
    onOpenSessionsDrawer: () -> Unit,
    onCopyText: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Compact Engine Telemetry & Controls Ribbon
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            SmallHudChip(
                label = if (isHubRunning || isHubHealthy) "● Hub Live" else "Start Hub",
                accent = if (isHubRunning || isHubHealthy) EmeraldSuccess else ElectricCyan,
                onClick = onStartStopHub
            )
            SmallHudChip(
                label = if (isExternalMode) "Termux Hub" else "Kotlin Engine",
                accent = NeuralViolet,
                onClick = onToggleExternalMode
            )
            SmallHudChip(
                label = if (showRawLogs) "Chat View" else "Raw Logs",
                accent = ElectricCyan,
                onClick = onToggleRawLogs
            )
            SmallHudChip(
                label = "+ New Session",
                accent = NeuralViolet,
                onClick = onNewSession
            )
            SmallHudChip(
                label = "History",
                accent = HudMuted,
                onClick = onOpenSessionsDrawer
            )
            SmallHudChip(
                label = if (controlsExpanded) "Hide Actions" else "Quick Tasks",
                accent = AmberWarning,
                onClick = onToggleControls
            )
        }

        // Collapsible Quick Starter Chips
        AnimatedVisibility(visible = controlsExpanded) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 2.dp)
            ) {
                listOf(
                    "Build Neon Calculator HTML" to "Build a responsive cyber-neon scientific calculator web app in index.html",
                    "Inspect Screen" to "Inspect my current Android screen and summarize what is visible",
                    "Load Drive Memory" to "/drive recent memory",
                    "List Workspace" to "List all files in my workspace and suggest next improvements"
                ).forEach { (label, prompt) ->
                    SmallHudChip(label = label, accent = ElectricCyan, onClick = { onDispatchTask(prompt) })
                }
            }
        }

        // 1-Tap Preview Ready Banner
        AnimatedVisibility(visible = lastPreviewableHtmlPath.isNotBlank()) {
            Surface(
                color = EmeraldSuccess.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "🌐 Preview Ready: $lastPreviewableHtmlPath",
                        color = EmeraldSuccess,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onOpenInBrowser(lastPreviewableHtmlPath) },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBackground),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("Open Web", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    IconButton(
                        onClick = { AntigravityHubService.clearPreviewBanner() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss", tint = HudMuted, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }

        // Hybrid Voice + Inline HUD Approval Guard Card
        if (pendingApproval != null) {
            Surface(
                color = AmberWarning.copy(alpha = 0.12f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.2.dp, AmberWarning.copy(alpha = 0.8f)),
                modifier = Modifier.fillMaxWidth().testTag("ide_hybrid_approval_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
                        Text(
                            text = pendingApproval.title,
                            color = AmberWarning,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    Text(
                        text = pendingApproval.detail,
                        color = Color(0xFFEAF0FF),
                        fontSize = 11.5.sp
                    )
                    if (pendingApproval.argumentsPreview.isNotBlank()) {
                        Text(
                            text = pendingApproval.argumentsPreview.take(200),
                            color = ElectricCyan,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = { AntigravityHubService.approvePendingAction() },
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBackground),
                            modifier = Modifier.weight(1f).height(42.dp).testTag("ide_approve_action_btn")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Approve", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold)
                        }
                        OutlinedButton(
                            onClick = { AntigravityHubService.rejectPendingAction() },
                            border = BorderStroke(1.dp, PulseRose),
                            modifier = Modifier.weight(1f).height(42.dp).testTag("ide_reject_action_btn")
                        ) {
                            Icon(Icons.Default.Close, contentDescription = null, tint = PulseRose, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reject", color = PulseRose, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // Main Chat Transcript or Raw Engine Logs
        if (showRawLogs) {
            LazyColumn(
                state = rawLogListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ObsidianSurface)
                    .border(1.dp, HudBorder, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(consoleLines) { _, line ->
                    val color = when {
                        line.contains("[ERR]") -> PulseRose
                        line.contains("[OK]") || line.contains("[PREVIEW]") -> EmeraldSuccess
                        line.contains("[BRAIN]") || line.contains("[MCP]") -> ElectricCyan
                        else -> Color(0xFFC9D9F2)
                    }
                    Text(text = line, color = color, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                }
            }
        } else if (chatMessages.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(14.dp)
            ) {
                Surface(
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.32f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(18.dp)
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(30.dp))
                        Text(
                            text = "Antigravity Main Brain Ready",
                            color = Color(0xFFEAF0FF),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = if (isSignedIn) {
                                "Speak via the Voice Pulse mic or type a goal below. Live subagents, unified code diffs, Git tracking, Wireless ADB, and Drive memory are ready."
                            } else {
                                "Sign in with Google or add Claude/OpenAI/OpenRouter keys in Hub+ to run autonomous builds, ADB actions, and Drive Brain tasks."
                            },
                            color = HudMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = chatListState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 4.dp)
            ) {
                items(chatMessages, key = { it.id }) { msg ->
                    HolographicAgentMessageCard(
                        msg = msg,
                        onOpenInEditor = onOpenInEditor,
                        onRevertDiff = onRevertDiff,
                        onCopy = { onCopyText(msg.text) }
                    )
                }
            }
        }

        // Bottom Prompt Composer
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = taskInput,
                onValueChange = onTaskInputChange,
                placeholder = {
                    Text(
                        text = "Ask Antigravity Main Brain, /adb <cmd>, or /drive <query>...",
                        color = HudMuted,
                        fontSize = 11.5.sp
                    )
                },
                maxLines = 3,
                textStyle = TextStyle(color = Color(0xFFEAF0FF), fontSize = 12.5.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = HudBorder,
                    focusedContainerColor = ObsidianSurface,
                    unfocusedContainerColor = ObsidianSurface,
                    cursorColor = ElectricCyan
                ),
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onDispatchTask(taskInput) }),
                modifier = Modifier.weight(1f).testTag("ide_agent_prompt_input")
            )

            Surface(
                color = if (isTaskRunning) PulseRose else ElectricCyan,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        if (isTaskRunning) AntigravityHubService.stopCurrentTask()
                        else onDispatchTask(taskInput)
                    }
                    .testTag("ide_agent_send_stop_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isTaskRunning) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                        contentDescription = if (isTaskRunning) "Stop Task" else "Send Task",
                        tint = if (isTaskRunning) Color.White else ObsidianBackground,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun HolographicAgentMessageCard(
    msg: AgentChatMessage,
    onOpenInEditor: (String) -> Unit,
    onRevertDiff: (FileDiffArtifact) -> Unit,
    onCopy: () -> Unit
) {
    var reasoningExpanded by remember(msg.id) { mutableStateOf(msg.isStreaming) }

    val cardBg = if (msg.isUser) ElectricCyan.copy(alpha = 0.12f) else ObsidianSurface
    val borderCol = if (msg.isUser) ElectricCyan.copy(alpha = 0.55f) else HudBorder

    Surface(
        color = cardBg,
        shape = RoundedCornerShape(13.dp),
        border = BorderStroke(1.dp, borderCol),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.padding(11.dp)
        ) {
            // Header row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (msg.isUser) "YOU" else "ANTIGRAVITY BRAIN",
                        color = if (msg.isUser) ElectricCyan else NeuralViolet,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                    if (!msg.isUser && msg.modelUsed.isNotBlank()) {
                        Text(
                            text = "• ${msg.modelUsed.take(22)}",
                            color = HudMuted,
                            fontSize = 9.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(msg.timestamp, color = HudMuted, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                    IconButton(onClick = onCopy, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = HudMuted, modifier = Modifier.size(14.dp))
                    }
                }
            }

            // Streaming indicator + live thought trace
            if (msg.isStreaming) {
                LinearProgressIndicator(
                    color = ElectricCyan,
                    trackColor = ObsidianBackground,
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                )
                if (msg.streamingThought.isNotBlank()) {
                    Text(
                        text = "💭 ${msg.streamingThought}",
                        color = ElectricCyan.copy(alpha = 0.9f),
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // Live Subagent Pills Tracker
            if (msg.subagents.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    msg.subagents.forEach { sub ->
                        SubagentTrackerPill(sub)
                    }
                }
            }

            // Main message body
            Text(
                text = msg.text,
                color = Color(0xFFEAF0FF),
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )

            // Collapsible Reasoning Trace Accordion
            if (msg.steps.isNotEmpty()) {
                Surface(
                    color = ObsidianBackground,
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, NeuralViolet.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { reasoningExpanded = !reasoningExpanded }
                                .padding(horizontal = 9.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = "Reasoning & Tool Trace (${msg.steps.size} step${if (msg.steps.size == 1) "" else "s"})",
                                color = NeuralViolet,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            Icon(
                                imageVector = if (reasoningExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = "Toggle Reasoning",
                                tint = NeuralViolet,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        AnimatedVisibility(visible = reasoningExpanded) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(start = 9.dp, end = 9.dp, bottom = 9.dp)
                            ) {
                                msg.steps.forEach { st ->
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(ObsidianCard)
                                            .padding(7.dp)
                                    ) {
                                        Text(
                                            text = "Step ${st.stepIndex} → ${st.toolName}(${st.argsSummary.take(60)})",
                                            color = ElectricCyan,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        if (st.thought.isNotBlank()) {
                                            Text(
                                                text = st.thought,
                                                color = Color(0xFFD5E4FF),
                                                fontSize = 10.5.sp
                                            )
                                        }
                                        if (st.observation.isNotBlank()) {
                                            Text(
                                                text = st.observation.take(180),
                                                color = HudMuted,
                                                fontSize = 9.5.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Interactive Unified Code Diff Cards (Open in Editor + 1-Tap Revert)
            msg.diffs.forEach { diff ->
                InteractiveDiffCard(
                    diff = diff,
                    onOpenInEditor = { onOpenInEditor(diff.filePath) },
                    onRevert = { onRevertDiff(diff) }
                )
            }
        }
    }
}

@Composable
private fun SubagentTrackerPill(event: SubagentEvent) {
    val color = when (event.status) {
        SubagentStatus.RUNNING -> ElectricCyan
        SubagentStatus.DONE -> EmeraldSuccess
        SubagentStatus.BLOCKED -> AmberWarning
        SubagentStatus.FAILED -> PulseRose
    }
    val statusGlyph = when (event.status) {
        SubagentStatus.RUNNING -> "◌"
        SubagentStatus.DONE -> "✓"
        SubagentStatus.BLOCKED -> "⊘"
        SubagentStatus.FAILED -> "✗"
    }
    val latText = if (event.latencyMs > 0L) " ${event.latencyMs}ms" else ""
    Surface(
        color = color.copy(alpha = 0.13f),
        shape = RoundedCornerShape(7.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.55f))
    ) {
        Text(
            text = "$statusGlyph ${event.role.displayName}$latText",
            color = color,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun InteractiveDiffCard(
    diff: FileDiffArtifact,
    onOpenInEditor: () -> Unit,
    onRevert: () -> Unit
) {
    var expanded by remember(diff.filePath, diff.addedCount) { mutableStateOf(true) }
    Surface(
        color = ObsidianBackground,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 9.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Difference, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                Text(
                    text = diff.filePath,
                    color = ElectricCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text("+${diff.addedCount}", color = EmeraldSuccess, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                Text("-${diff.removedCount}", color = PulseRose, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                IconButton(onClick = onOpenInEditor, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Code, contentDescription = "Open in Editor", tint = ElectricCyan, modifier = Modifier.size(15.dp))
                }
                IconButton(onClick = onRevert, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Restore, contentDescription = "Revert Edit", tint = AmberWarning, modifier = Modifier.size(15.dp))
                }
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = 6.dp, end = 6.dp, bottom = 8.dp)
                ) {
                    diff.lines.take(45).forEach { line ->
                        val bg = when (line.kind) {
                            DiffLineKind.ADDED -> EmeraldSuccess.copy(alpha = 0.14f)
                            DiffLineKind.REMOVED -> PulseRose.copy(alpha = 0.16f)
                            DiffLineKind.CONTEXT -> Color.Transparent
                        }
                        val fg = when (line.kind) {
                            DiffLineKind.ADDED -> Color(0xFFB9F6CA)
                            DiffLineKind.REMOVED -> Color(0xFFFFB4C8)
                            DiffLineKind.CONTEXT -> Color(0xFF9EB4D8)
                        }
                        val prefix = when (line.kind) {
                            DiffLineKind.ADDED -> "+"
                            DiffLineKind.REMOVED -> "-"
                            DiffLineKind.CONTEXT -> " "
                        }
                        Text(
                            text = "$prefix ${line.text}",
                            color = fg,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.background(bg).padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun IdeBottomNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    accent: Color,
    badge: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.16f) else Color.Transparent,
        shape = RoundedCornerShape(10.dp),
        border = if (selected) BorderStroke(1.dp, accent.copy(alpha = 0.65f)) else null,
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize().padding(horizontal = 2.dp)
        ) {
            Box {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (selected) accent else HudMuted,
                    modifier = Modifier.size(19.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    color = if (selected) accent else HudMuted,
                    fontSize = 9.5.sp,
                    fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                    maxLines = 1
                )
                if (badge.isNotBlank()) {
                    Text(
                        text = badge,
                        color = if (selected) Color.White else accent,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

@Composable
private fun HubSubTabChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.18f) else ObsidianSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (selected) accent.copy(alpha = 0.75f) else HudBorder),
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            Text(
                text = label,
                color = if (selected) accent else HudMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SmallHudChip(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        color = accent.copy(alpha = 0.13f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(
                text = label,
                color = accent,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

private fun isHtmlFilePath(path: String): Boolean {
    val low = path.lowercase(Locale.ROOT)
    return low.endsWith(".html") || low.endsWith(".htm")
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
