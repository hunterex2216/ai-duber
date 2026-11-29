package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.viewinterop.AndroidView
import com.example.service.AntigravityBrowserBridge
import com.example.service.AntigravityHubService
import com.example.service.AdbConnectionStatus
import com.example.service.AntigravityAdbBridge
import com.example.service.AntigravityRuntimeManager
import com.example.service.AntigravityTerminalEngine
import com.example.service.SandboxShellLineKind
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NeuralViolet
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private val TbBorder = Color(0xFF233554)
private val TbMuted = Color(0xFF8FA7CC)
private val TbDark = ObsidianBackground

/**
 * Tab 3: Real Interactive Android Linux Shell Terminal Emulator with streaming output,
 * persistent sandbox CWD, command history navigation, CTRL-C process kill, and Quick-Keys.
 */
@Composable
fun AntigravityTerminalTab(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val lines by AntigravityTerminalEngine.lines.collectAsState()
    val isRunning by AntigravityTerminalEngine.isRunning.collectAsState()
    val cwd by AntigravityTerminalEngine.relativeCwd.collectAsState()
    val history by AntigravityTerminalEngine.commandHistory.collectAsState()
    val adbState by AntigravityAdbBridge.state.collectAsState()

    var cmdInput by remember { mutableStateOf("") }
    var historyCursor by remember { mutableIntStateOf(-1) }
    var adbPanelExpanded by remember { mutableStateOf(false) }
    var termuxPanelExpanded by remember { mutableStateOf(false) }
    var adbShellMode by remember { mutableStateOf(false) }
    var adbHostInput by remember(adbState.host) { mutableStateOf(adbState.host) }
    var adbPortInput by remember(adbState.port) { mutableStateOf(adbState.port.toString()) }
    var adbOutputNote by remember { mutableStateOf("") }
    var termuxNote by remember { mutableStateOf("") }
    val isExternalHubMode by AntigravityHubService.isExternalHubMode.collectAsState()
    val isHubHealthy by AntigravityHubService.isHubHealthy.collectAsState()
    val termuxInstalled = remember { AntigravityHubService.isTermuxInstalled(context) }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        AntigravityAdbBridge.initialize(context)
    }

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.lastIndex)
        }
    }

    val isAdbConnected = adbState.status == AdbConnectionStatus.CONNECTED

    val executeCmd: () -> Unit = {
        val clean = cmdInput.trim()
        if (clean.isNotBlank()) {
            cmdInput = ""
            historyCursor = -1
            if (adbShellMode && isAdbConnected) {
                scope.launch {
                    val (_, out) = AntigravityAdbBridge.execShell(clean, 12_000L)
                    adbOutputNote = out.take(400)
                }
            } else {
                AntigravityTerminalEngine.runInteractiveCommand(context, clean)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        // SHELL & WIRELESS ADB HEADER BAR
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(ObsidianCard)
                .border(1.dp, TbBorder, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Terminal, contentDescription = null, tint = if (adbShellMode && isAdbConnected) ElectricCyan else EmeraldSuccess, modifier = Modifier.size(16.dp))
                Text(
                    text = if (adbShellMode && isAdbConnected) "adb@${adbState.host}:${adbState.port}" else "archer@sandbox:~/$cwd",
                    color = if (adbShellMode && isAdbConnected) ElectricCyan else EmeraldSuccess,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = if (isExternalHubMode) NeuralViolet.copy(alpha = 0.22f) else ObsidianSurface,
                    shape = RoundedCornerShape(7.dp),
                    border = BorderStroke(1.dp, if (isExternalHubMode || termuxInstalled) NeuralViolet.copy(alpha = 0.65f) else TbBorder),
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .clickable {
                            termuxPanelExpanded = !termuxPanelExpanded
                            if (termuxPanelExpanded) adbPanelExpanded = false
                        }
                        .testTag("terminal_termux_toggle_btn")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(
                            text = if (isExternalHubMode) "● Termux" else "Termux",
                            color = NeuralViolet,
                            fontSize = 9.8.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                Surface(
                    color = if (isAdbConnected) EmeraldSuccess.copy(alpha = 0.2f) else ElectricCyan.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(7.dp),
                    border = BorderStroke(1.dp, if (isAdbConnected) EmeraldSuccess else ElectricCyan.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .clickable {
                            adbPanelExpanded = !adbPanelExpanded
                            if (adbPanelExpanded) termuxPanelExpanded = false
                        }
                        .testTag("terminal_adb_toggle_btn")
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(
                            text = if (isAdbConnected) "● ADB LIVE" else "ADB TCP",
                            color = if (isAdbConnected) EmeraldSuccess else ElectricCyan,
                            fontSize = 9.8.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
                if (isRunning) {
                    Surface(
                        color = PulseRose.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(7.dp),
                        border = BorderStroke(1.dp, PulseRose),
                        modifier = Modifier
                            .height(32.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .clickable { AntigravityTerminalEngine.sendCtrlC() }
                            .testTag("terminal_ctrl_c_btn")
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text("CTRL-C", color = PulseRose, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                IconButton(
                    onClick = { AntigravityTerminalEngine.clear() },
                    modifier = Modifier.size(34.dp).testTag("terminal_clear_btn")
                ) {
                    Icon(Icons.Default.DeleteSweep, contentDescription = "Clear Terminal", tint = TbMuted, modifier = Modifier.size(18.dp))
                }
            }
        }

        // COLLAPSIBLE TERMUX COMPANION BRIDGE PANEL
        if (termuxPanelExpanded) {
            Column(
                verticalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianSurface)
                    .border(1.dp, NeuralViolet.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                    .padding(10.dp)
                    .testTag("termux_companion_panel")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "TERMUX COMPANION BRIDGE (127.0.0.1:1235)",
                        color = NeuralViolet,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = if (termuxInstalled) "INSTALLED" else "OPTIONAL",
                        color = if (termuxInstalled) EmeraldSuccess else AmberWarning,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Text(
                    text = "Run `agy --hub` in Termux or keep Built-in Kotlin Engine active. Switch anytime without losing sessions.",
                    color = TbMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = {
                            AntigravityHubService.setExternalHubMode(context, !isExternalHubMode)
                            scope.launch {
                                val ok = AntigravityHubService.checkHubHealth()
                                termuxNote = if (!isExternalHubMode) {
                                    if (ok) "✓ Attached to External Termux Hub (127.0.0.1:1235)"
                                    else "External mode enabled — start `agy --hub` in Termux on port 1235."
                                } else {
                                    "✓ Switched back to Built-in Kotlin Engine."
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isExternalHubMode) ElectricCyan else NeuralViolet,
                            contentColor = if (isExternalHubMode) ObsidianBackground else Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.weight(1f).height(40.dp)
                    ) {
                        Text(
                            text = if (isExternalHubMode) "Use Built-in Kotlin" else "Attach Termux Hub",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Button(
                        onClick = {
                            val (_, msg) = AntigravityHubService.launchTermuxCompanion(context)
                            termuxNote = msg
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ObsidianCard, contentColor = ElectricCyan),
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text("Open Termux", fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (termuxNote.isNotBlank() || isHubHealthy) {
                    Text(
                        text = termuxNote.ifBlank { "Loopback Hub 127.0.0.1:1235: ${if (isHubHealthy) "HEALTHY" else "STANDBY"}" },
                        color = if (isHubHealthy) EmeraldSuccess else ElectricCyan,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // COLLAPSIBLE WIRELESS ADB TCP CONTROL PANEL
        if (adbPanelExpanded) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(1.dp, if (isAdbConnected) EmeraldSuccess.copy(alpha = 0.6f) else ElectricCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "WIRELESS ADB TCP • RSA ${adbState.keyFingerprint.take(11)}",
                        color = if (isAdbConnected) EmeraldSuccess else ElectricCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                    if (isAdbConnected) {
                        Surface(
                            color = if (adbShellMode) ElectricCyan else TbDark,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, ElectricCyan),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { adbShellMode = !adbShellMode }
                                .testTag("adb_route_shell_toggle")
                        ) {
                            Text(
                                text = if (adbShellMode) "Input: ADB" else "Input: Sandbox",
                                color = if (adbShellMode) Color.Black else ElectricCyan,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Text(
                    text = adbState.statusMessage,
                    color = if (adbState.status == AdbConnectionStatus.ERROR) PulseRose else TbMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = adbHostInput,
                        onValueChange = { adbHostInput = it },
                        label = { Text("Host (127.0.0.1 / LAN)", fontSize = 9.5.sp, color = TbMuted) },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = TbBorder,
                            focusedContainerColor = TbDark,
                            unfocusedContainerColor = TbDark
                        ),
                        modifier = Modifier.weight(1.4f).testTag("adb_host_input")
                    )
                    OutlinedTextField(
                        value = adbPortInput,
                        onValueChange = { adbPortInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("Port", fontSize = 9.5.sp, color = TbMuted) },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = TbBorder,
                            focusedContainerColor = TbDark,
                            unfocusedContainerColor = TbDark
                        ),
                        modifier = Modifier.weight(0.75f).testTag("adb_port_input")
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                if (isAdbConnected) {
                                    adbShellMode = false
                                    AntigravityAdbBridge.disconnect()
                                } else {
                                    val portInt = adbPortInput.toIntOrNull() ?: 5555
                                    val (ok, msg) = AntigravityAdbBridge.connect(context, adbHostInput, portInt)
                                    adbOutputNote = msg
                                    if (ok) adbShellMode = true
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isAdbConnected) PulseRose else EmeraldSuccess,
                            contentColor = Color.Black
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier.height(48.dp).testTag("adb_connect_btn")
                    ) {
                        Text(
                            text = if (isAdbConnected) "Stop" else "Connect",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }

                if (isAdbConnected) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "Battery" to "dumpsys battery | head -n 12",
                            "3P Apps" to "pm list packages -3 | head -n 15",
                            "Screen Size" to "wm size",
                            "Home" to "input keyevent 3"
                        ).forEach { (label, adbCmd) ->
                            Surface(
                                color = TbDark,
                                shape = RoundedCornerShape(7.dp),
                                border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .clickable {
                                        scope.launch {
                                            val (_, out) = AntigravityAdbBridge.execShell(adbCmd, 10_000L)
                                            adbOutputNote = "$ $adbCmd\n$out".take(450)
                                        }
                                    }
                            ) {
                                Text(
                                    text = label,
                                    color = EmeraldSuccess,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                if (adbOutputNote.isNotBlank()) {
                    Text(
                        text = adbOutputNote,
                        color = Color(0xFFD5F5E3),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(TbDark)
                            .border(1.dp, TbBorder, RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    )
                }
            }
        }

        // LIVE TERMINAL OUTPUT STREAM
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(TbDark)
                .border(1.dp, if (isRunning) ElectricCyan.copy(alpha = 0.7f) else EmeraldSuccess.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.fillMaxSize().testTag("terminal_output_list")
            ) {
                items(lines, key = { it.id }) { item ->
                    val color = when (item.kind) {
                        SandboxShellLineKind.PROMPT -> EmeraldSuccess
                        SandboxShellLineKind.STDOUT -> Color(0xFFD6F5E3)
                        SandboxShellLineKind.STDERR -> PulseRose
                        SandboxShellLineKind.SYSTEM -> ElectricCyan
                    }
                    Text(
                        text = item.text,
                        color = color,
                        fontSize = 11.2.sp,
                        lineHeight = 15.5.sp,
                        fontWeight = if (item.kind == SandboxShellLineKind.PROMPT) FontWeight.Bold else FontWeight.Normal,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // TERMUX / ANTIGEM QUICK-KEYS STRIP
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            val quickKeys: List<Pair<String, () -> Unit>> = listOf(
                "CTRL-C" to { AntigravityTerminalEngine.sendCtrlC() },
                "↑" to {
                    if (history.isNotEmpty()) {
                        historyCursor = if (historyCursor < 0) history.lastIndex else (historyCursor - 1).coerceAtLeast(0)
                        cmdInput = history[historyCursor]
                    }
                },
                "↓" to {
                    if (history.isNotEmpty() && historyCursor >= 0) {
                        if (historyCursor >= history.lastIndex) {
                            historyCursor = -1
                            cmdInput = ""
                        } else {
                            historyCursor += 1
                            cmdInput = history[historyCursor]
                        }
                    }
                },
                "ls -la" to { AntigravityTerminalEngine.runInteractiveCommand(context, "ls -la") },
                "pwd" to { AntigravityTerminalEngine.runInteractiveCommand(context, "pwd") },
                "uname -a" to { AntigravityTerminalEngine.runInteractiveCommand(context, "uname -a") },
                "TAB" to { cmdInput += "  " },
                "|" to { cmdInput += " | " },
                ">" to { cmdInput += " > " },
                "~" to { cmdInput += "~/" },
                "/" to { cmdInput += "/" },
                "-" to { cmdInput += "-" }
            )
            quickKeys.forEach { (label, action) ->
                Surface(
                    color = ObsidianCard,
                    shape = RoundedCornerShape(7.dp),
                    border = BorderStroke(1.dp, if (label == "CTRL-C") PulseRose.copy(alpha = 0.6f) else TbBorder),
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .clickable(onClick = action)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 9.dp)) {
                        Text(
                            text = label,
                            color = if (label == "CTRL-C") PulseRose else ElectricCyan,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        // SHELL COMMAND INPUT BAR
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = cmdInput,
                onValueChange = { cmdInput = it },
                placeholder = {
                    Text("$ ls -la, find ., grep, sh script.sh...", color = TbMuted, fontSize = 11.2.sp, fontFamily = FontFamily.Monospace)
                },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = EmeraldSuccess,
                    unfocusedBorderColor = TbBorder,
                    focusedContainerColor = ObsidianCard,
                    unfocusedContainerColor = ObsidianCard,
                    cursorColor = EmeraldSuccess
                ),
                shape = RoundedCornerShape(11.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { executeCmd() }),
                modifier = Modifier.weight(1f).testTag("terminal_cmd_input")
            )
            IconButton(
                onClick = if (isRunning) { { AntigravityTerminalEngine.sendCtrlC() } } else executeCmd,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (isRunning) PulseRose else EmeraldSuccess)
                    .testTag("terminal_cmd_send_btn")
            ) {
                Icon(
                    imageVector = if (isRunning) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                    contentDescription = if (isRunning) "Stop Command" else "Run Command",
                    tint = Color.Black,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * Tab 4: AntiGem Built-in Web Browser, Local Dev Server Previewer (`127.0.0.1:1235/preview/` &
 * localhost ports), DevTools JS Console Drawer, and Browser Automation MCP WebView Bridge.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AntigravityBrowserTab(
    htmlFiles: List<String>,
    selectedHtmlPath: String,
    isHubRunning: Boolean,
    isExternalMode: Boolean,
    reloadNonce: Int,
    onSelectHtml: (String) -> Unit,
    onRefresh: () -> Unit,
    onStartHub: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val browserState by AntigravityBrowserBridge.state.collectAsState()
    val pendingNavUrl by AntigravityBrowserBridge.pendingNavUrl.collectAsState()

    var addressInput by remember { mutableStateOf("") }
    var pickerExpanded by remember { mutableStateOf(false) }
    var showDevTools by remember { mutableStateOf(false) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    val activeHtml = remember(htmlFiles, selectedHtmlPath) {
        when {
            selectedHtmlPath.isNotBlank() && selectedHtmlPath in htmlFiles -> selectedHtmlPath
            htmlFiles.isNotEmpty() -> htmlFiles.first()
            else -> ""
        }
    }
    val useLoopbackHub = isHubRunning && !isExternalMode

    LaunchedEffect(browserState.currentUrl) {
        if (browserState.currentUrl.isNotBlank()) {
            addressInput = browserState.currentUrl
        }
    }

    LaunchedEffect(pendingNavUrl) {
        val url = AntigravityBrowserBridge.consumePendingNavUrl()
        if (!url.isNullOrBlank()) {
            addressInput = url
            webViewRef.value?.loadUrl(url)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.let { wv ->
                AntigravityBrowserBridge.detachWebView(wv)
                runCatching {
                    wv.onPause()
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            webViewRef.value = null
        }
    }

    val navigateToInput: () -> Unit = {
        val safeUrl = AntigravityBrowserBridge.resolveTargetUrl(addressInput)
        if (safeUrl != null) {
            webViewRef.value?.loadUrl(safeUrl)
        } else {
            AntigravityBrowserBridge.appendConsoleLog("ERROR", "Blocked URL scheme. Use https://, http://127.0.0.1:<port>, or workspace HTML.")
        }
    }

    val errorCount = browserState.consoleLogs.count { it.level == "ERROR" }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // BROWSER ADDRESS & NAVIGATION BAR
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(ObsidianCard)
                .border(1.dp, TbBorder, RoundedCornerShape(10.dp))
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            IconButton(
                onClick = { webViewRef.value?.takeIf { it.canGoBack() }?.goBack() },
                enabled = browserState.canGoBack,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = if (browserState.canGoBack) Color.White else TbMuted.copy(alpha = 0.4f), modifier = Modifier.size(17.dp))
            }
            IconButton(
                onClick = { webViewRef.value?.takeIf { it.canGoForward() }?.goForward() },
                enabled = browserState.canGoForward,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward", tint = if (browserState.canGoForward) Color.White else TbMuted.copy(alpha = 0.4f), modifier = Modifier.size(17.dp))
            }
            OutlinedTextField(
                value = addressInput,
                onValueChange = { addressInput = it },
                placeholder = { Text("http://127.0.0.1:1235/preview/index.html or https://...", color = TbMuted, fontSize = 10.sp) },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = EmeraldSuccess,
                    unfocusedBorderColor = TbBorder,
                    focusedContainerColor = TbDark,
                    unfocusedContainerColor = TbDark
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { navigateToInput() }),
                modifier = Modifier.weight(1f).testTag("browser_address_input")
            )
            IconButton(
                onClick = {
                    onRefresh()
                    webViewRef.value?.reload()
                },
                modifier = Modifier.size(38.dp).testTag("workspace_preview_refresh_btn")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = ElectricCyan, modifier = Modifier.size(18.dp))
            }
        }

        // WORKSPACE HTML PICKER + DEVTOOLS CONSOLE TOGGLE + HUB STATUS
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Surface(
                    color = TbDark,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.42f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = htmlFiles.isNotEmpty()) { pickerExpanded = true }
                        .testTag("workspace_preview_file_picker")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Language, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(14.dp))
                            Text(
                                text = activeHtml.ifBlank { "No workspace HTML" },
                                color = if (activeHtml.isNotBlank()) Color.White else TbMuted,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = TbMuted, modifier = Modifier.size(18.dp))
                    }
                }
                DropdownMenu(
                    expanded = pickerExpanded,
                    onDismissRequest = { pickerExpanded = false },
                    modifier = Modifier.background(ObsidianCard)
                ) {
                    htmlFiles.forEach { file ->
                        DropdownMenuItem(
                            text = { Text(file, color = if (file == activeHtml) EmeraldSuccess else Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp) },
                            onClick = {
                                pickerExpanded = false
                                onSelectHtml(file)
                            }
                        )
                    }
                }
            }

            if (!useLoopbackHub) {
                Surface(
                    color = EmeraldSuccess.copy(alpha = 0.18f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, EmeraldSuccess),
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onStartHub)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(14.dp))
                        Text("Hub", color = EmeraldSuccess, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            Surface(
                color = if (showDevTools) ElectricCyan.copy(alpha = 0.2f) else ObsidianCard,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (errorCount > 0) PulseRose else if (showDevTools) ElectricCyan else TbBorder),
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showDevTools = !showDevTools }
                    .testTag("browser_devtools_toggle_btn")
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(horizontal = 8.dp)) {
                    Icon(Icons.Default.BugReport, contentDescription = "JS Console", tint = if (errorCount > 0) PulseRose else ElectricCyan, modifier = Modifier.size(14.dp))
                    Text(
                        text = if (errorCount > 0) "JS ($errorCount err)" else "Console (${browserState.consoleLogs.size})",
                        color = if (errorCount > 0) PulseRose else ElectricCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        // SANDBOXED WEBVIEW CONNECTED TO BROWSER AUTOMATION MCP
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(TbDark)
                .border(1.dp, EmeraldSuccess.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
        ) {
            val loadSignature = "$activeHtml|$reloadNonce|$useLoopbackHub"
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#050A08"))
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        @Suppress("DEPRECATION")
                        settings.allowFileAccessFromFileURLs = false
                        @Suppress("DEPRECATION")
                        settings.allowUniversalAccessFromFileURLs = false
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val uri = request?.url ?: return true
                                return !AntigravityBrowserBridge.isAllowedBrowserUri(uri)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                AntigravityBrowserBridge.updatePageState(
                                    url = url.orEmpty(),
                                    title = view?.title.orEmpty(),
                                    isLoading = false,
                                    canGoBack = view?.canGoBack() ?: false,
                                    canGoForward = view?.canGoForward() ?: false
                                )
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                if (consoleMessage != null) {
                                    val lvl = when (consoleMessage.messageLevel()) {
                                        ConsoleMessage.MessageLevel.ERROR -> "ERROR"
                                        ConsoleMessage.MessageLevel.WARNING -> "WARN"
                                        else -> "LOG"
                                    }
                                    AntigravityBrowserBridge.appendConsoleLog(lvl, consoleMessage.message().orEmpty())
                                }
                                return true
                            }
                        }
                        webViewRef.value = this
                        AntigravityBrowserBridge.attachWebView(this)
                    }
                },
                update = { webView ->
                    if (webView.tag != loadSignature) {
                        webView.tag = loadSignature
                        val queued = AntigravityBrowserBridge.consumePendingNavUrl()
                        when {
                            !queued.isNullOrBlank() -> webView.loadUrl(queued)
                            activeHtml.isNotBlank() && useLoopbackHub -> {
                                val safeEncodedPath = activeHtml.split('/').filter { it.isNotBlank() }
                                    .joinToString("/") { URLEncoder.encode(it, StandardCharsets.UTF_8.name()).replace("+", "%20") }
                                val target = AntigravityHubService.HUB_PREVIEW_BASE_URL + safeEncodedPath
                                addressInput = target
                                webView.loadUrl(target)
                            }
                            activeHtml.isNotBlank() -> {
                                val (ok, content) = AntigravityRuntimeManager.readWorkspaceFile(context, activeHtml)
                                val html = if (ok) content else "<html><body style='background:#050A08;color:#7FA392;font-family:monospace;padding:24px;'>Unable to read $activeHtml</body></html>"
                                addressInput = AntigravityHubService.HUB_PREVIEW_BASE_URL + activeHtml
                                webView.loadDataWithBaseURL(AntigravityHubService.HUB_PREVIEW_BASE_URL, html, "text/html", "UTF-8", null)
                            }
                            else -> {
                                webView.loadDataWithBaseURL(
                                    AntigravityHubService.HUB_PREVIEW_BASE_URL,
                                    "<html><body style='background:#050A08;color:#7FA392;font-family:monospace;padding:24px;'><h3>Archer Built-in Browser &amp; Automation MCP</h3><p>Enter a localhost dev server URL (e.g. http://127.0.0.1:5173), an HTTPS URL, or create an HTML app in Agent / Editor.</p></body></html>",
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxSize().testTag("workspace_preview_webview")
            )
        }

        // COLLAPSIBLE DEVTOOLS JS CONSOLE DRAWER
        AnimatedVisibility(visible = showDevTools) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(145.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(TbDark)
                    .border(1.dp, ElectricCyan.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("DEVTOOLS JS CONSOLE (MCP DOM BRIDGE LIVE)", color = ElectricCyan, fontSize = 9.8.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                    Text(
                        text = "Clear",
                        color = TbMuted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.clickable { AntigravityBrowserBridge.clearConsoleLogs() }
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                if (browserState.consoleLogs.isEmpty()) {
                    Text("No console output yet.", color = TbMuted, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        items(browserState.consoleLogs, key = { it.id }) { log ->
                            val c = when (log.level) {
                                "ERROR" -> PulseRose
                                "WARN" -> AmberWarning
                                else -> Color(0xFFD6F5E3)
                            }
                            Text(
                                text = "[${log.timestamp}] ${log.level}: ${log.message}",
                                color = c,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}
