package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.service.AgentTerminalEngine
import com.example.service.AutonomousAgentBrain
import com.example.service.TerminalLine
import com.example.service.TerminalLineKind
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.launch

enum class TerminalStreamFilter(val id: String, val labelBn: String) {
    ALL("ALL", "সব লগ"),
    AGENT_LOGS("LOGS", "এজেন্ট লগ"),
    SANDBOX("SANDBOX", "স্যান্ডবক্স আউটপুট"),
    DIAGNOSTICS("DIAG", "ডায়াগনস্টিকস ও ত্রুটি")
}

private val ConsoleCanvasDark = Color(0xFF030805)
private val ConsoleBorderDark = Color(0xFF143122)
private val ConsoleMutedGreen = Color(0xFF7FA392)
private val ConsoleStdoutMint = Color(0xFFD6F5E3)

/**
 * Reusable real-time, scrollable internal terminal display component for Jetpack Compose.
 * Streams live internal agent reasoning logs, sandboxed code execution outputs, and diagnostic
 * messages directly from [AgentTerminalEngine] and [AutonomousAgentBrain] with filter chips,
 * smart auto-scroll, clipboard export, and blinking live execution cursor.
 */
@Composable
fun TerminalInterface(
    modifier: Modifier = Modifier,
    entriesOverride: List<TerminalLine>? = null,
    sandboxOutputOverride: String? = null,
    diagnosticSummaryOverride: String? = null,
    isRunningOverride: Boolean? = null,
    activeStatusLabelOverride: String? = null,
    onClearConsole: () -> Unit = { AgentTerminalEngine.clearConsole() }
) {
    val termState by AgentTerminalEngine.state.collectAsState()
    val brainState by AutonomousAgentBrain.state.collectAsState()
    val clipboard = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()

    val entries = entriesOverride ?: termState.entries
    val sandboxOutput = sandboxOutputOverride ?: termState.lastSandboxConsoleOutput
    val diagnosticSummary = diagnosticSummaryOverride ?: termState.lastCodeAuditSummary
    val isRunning = isRunningOverride ?: (termState.isRunningCommand || brainState.isActive)
    val activeLabel = activeStatusLabelOverride ?: when {
        brainState.isActive -> "${brainState.mode.labelBn} (Step ${brainState.currentStepIndex}/${brainState.maxSteps})"
        termState.activeCommandLabel.isNotBlank() -> termState.activeCommandLabel
        else -> "READY • 100% RAM + Google Drive"
    }

    var activeFilter by remember { mutableStateOf(TerminalStreamFilter.ALL) }
    var copiedFeedback by remember { mutableStateOf(false) }

    val filteredEntries by remember(entries, activeFilter) {
        derivedStateOf {
            when (activeFilter) {
                TerminalStreamFilter.ALL -> entries
                TerminalStreamFilter.AGENT_LOGS -> entries.filter {
                    it.kind == TerminalLineKind.THOUGHT ||
                        it.kind == TerminalLineKind.COMMAND ||
                        it.kind == TerminalLineKind.SUCCESS
                }
                TerminalStreamFilter.SANDBOX -> entries.filter {
                    it.kind == TerminalLineKind.STDOUT ||
                        it.kind == TerminalLineKind.COMMAND ||
                        it.text.contains("Sandbox", ignoreCase = true) ||
                        it.text.contains("JSON", ignoreCase = true) ||
                        it.text.contains("run ", ignoreCase = true)
                }
                TerminalStreamFilter.DIAGNOSTICS -> entries.filter {
                    it.kind == TerminalLineKind.STDERR ||
                        it.kind == TerminalLineKind.SYSTEM ||
                        it.kind == TerminalLineKind.RISK_GATE ||
                        it.text.contains("Audit", ignoreCase = true) ||
                        it.text.contains("DIAGNOSTICS", ignoreCase = true) ||
                        it.text.contains("PING", ignoreCase = true) ||
                        it.text.contains("HTTP", ignoreCase = true)
                }
            }
        }
    }

    val listState = rememberLazyListState()
    val isAtBottom by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            layoutInfo.totalItemsCount <= 1 || lastVisible >= layoutInfo.totalItemsCount - 2
        }
    }

    LaunchedEffect(filteredEntries.size, isRunning) {
        if (filteredEntries.isNotEmpty() && isAtBottom) {
            listState.animateScrollToItem(filteredEntries.lastIndex)
        }
    }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            kotlinx.coroutines.delay(1400L)
            copiedFeedback = false
        }
    }

    val cursorAlpha = if (isRunning) {
        val infinite = rememberInfiniteTransition(label = "terminalCursorBlink")
        val a by infinite.animateFloat(
            initialValue = 0.2f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(480), RepeatMode.Reverse),
            label = "cursorAlpha"
        )
        a
    } else 1f

    Column(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(ConsoleCanvasDark)
            .border(1.dp, EmeraldSuccess.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
            .testTag("terminal_interface_root")
    ) {
        // 1. Live Status & Utility Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianCard)
                .padding(horizontal = 10.dp, vertical = 4.dp),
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
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (isRunning) ElectricCyan else EmeraldSuccess)
                        .alpha(cursorAlpha)
                )
                Text(
                    text = activeLabel,
                    color = if (isRunning) ElectricCyan else ConsoleMutedGreen,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "${filteredEntries.size}L",
                    color = ConsoleMutedGreen,
                    fontSize = 9.5.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(end = 4.dp)
                )
                IconButton(
                    onClick = {
                        val dump = filteredEntries.joinToString("\n") { line ->
                            val ec = line.exitCode?.let { " [EXIT $it]" } ?: ""
                            "[${line.timestamp}] [${line.actor}/${line.kind}]$ec ${line.text}"
                        }
                        clipboard.setText(AnnotatedString(dump))
                        copiedFeedback = true
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("terminal_copy_logs_button")
                ) {
                    Icon(
                        imageVector = if (copiedFeedback) Icons.Default.CheckCircle else Icons.Default.ContentCopy,
                        contentDescription = "টার্মিনাল লগ কপি করুন",
                        tint = if (copiedFeedback) EmeraldSuccess else ConsoleMutedGreen,
                        modifier = Modifier.size(16.dp)
                    )
                }
                IconButton(
                    onClick = onClearConsole,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("terminal_clear_logs_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "কনসোল পরিষ্কার করুন",
                        tint = ConsoleMutedGreen,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // 2. Real-Time Stream Filter Chips Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianBackground)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            TerminalStreamFilter.entries.forEach { filter ->
                val selected = activeFilter == filter
                val chipAccent = when (filter) {
                    TerminalStreamFilter.ALL -> EmeraldSuccess
                    TerminalStreamFilter.AGENT_LOGS -> ElectricCyan
                    TerminalStreamFilter.SANDBOX -> Color.White
                    TerminalStreamFilter.DIAGNOSTICS -> AmberWarning
                }
                Surface(
                    color = if (selected) chipAccent.copy(alpha = 0.16f) else ObsidianCard,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (selected) chipAccent.copy(alpha = 0.7f) else ConsoleBorderDark
                    ),
                    modifier = Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { activeFilter = filter }
                        .testTag("terminal_filter_${filter.id.lowercase()}")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = when (filter) {
                                TerminalStreamFilter.ALL -> Icons.Default.Terminal
                                TerminalStreamFilter.AGENT_LOGS -> Icons.Default.Psychology
                                TerminalStreamFilter.SANDBOX -> Icons.Default.PlayArrow
                                TerminalStreamFilter.DIAGNOSTICS -> Icons.Default.BugReport
                            },
                            contentDescription = null,
                            tint = if (selected) chipAccent else ConsoleMutedGreen,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = filter.labelBn,
                            color = if (selected) chipAccent else ConsoleMutedGreen,
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 3. Optional Pinned Sandbox Execution Output or Diagnostic Summary Banner
        if (activeFilter == TerminalStreamFilter.SANDBOX && sandboxOutput.isNotBlank()) {
            Surface(
                color = ObsidianSurface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Text(
                        text = "⚡ LATEST SANDBOX STDOUT",
                        color = ElectricCyan,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = sandboxOutput.take(800),
                        color = Color.White,
                        fontSize = 10.8.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 15.sp
                    )
                }
            }
        } else if (activeFilter == TerminalStreamFilter.DIAGNOSTICS && diagnosticSummary.isNotBlank()) {
            Surface(
                color = ObsidianSurface,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, AmberWarning.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Text(
                        text = "🔍 LATEST CODE DIAGNOSTICS",
                        color = AmberWarning,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = diagnosticSummary.take(800),
                        color = ConsoleStdoutMint,
                        fontSize = 10.6.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        // 4. Main Scrollable Monospace Output Stream
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (filteredEntries.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(20.dp)
                ) {
                    Text(
                        text = "এই ফিল্টারে এখনো কোনো টার্মিনাল আউটপুট বা ডায়াগনস্টিক লগ নেই।",
                        color = ConsoleMutedGreen,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("terminal_log_lazy_column")
                ) {
                    items(filteredEntries, key = { it.id }) { line ->
                        TerminalLogLineRow(line = line)
                    }

                    if (isRunning) {
                        item(key = "live_blinking_cursor") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .padding(top = 4.dp, start = 4.dp)
                                    .alpha(cursorAlpha)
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

            // Floating "Jump to Latest" button when user scrolls up
            this@Column.AnimatedVisibility(
                visible = !isAtBottom && filteredEntries.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
            ) {
                Surface(
                    color = EmeraldSuccess,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable {
                            coroutineScope.launch {
                                if (filteredEntries.isNotEmpty()) {
                                    listState.animateScrollToItem(filteredEntries.lastIndex)
                                }
                            }
                        }
                        .testTag("terminal_scroll_to_bottom_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowDownward,
                            contentDescription = "সর্বশেষ লগে যান",
                            tint = Color.Black,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "লাইভ",
                            color = Color.Black,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TerminalLogLineRow(line: TerminalLine) {
    val accent = when (line.kind) {
        TerminalLineKind.COMMAND -> EmeraldSuccess
        TerminalLineKind.THOUGHT -> ElectricCyan
        TerminalLineKind.STDOUT -> ConsoleStdoutMint
        TerminalLineKind.STDERR -> PulseRose
        TerminalLineKind.SUCCESS -> EmeraldSuccess
        TerminalLineKind.RISK_GATE -> AmberWarning
        TerminalLineKind.SYSTEM -> ConsoleMutedGreen
    }
    val kindBadge = when (line.kind) {
        TerminalLineKind.COMMAND -> "CMD"
        TerminalLineKind.THOUGHT -> "BRAIN"
        TerminalLineKind.STDOUT -> "OUT"
        TerminalLineKind.STDERR -> "ERR"
        TerminalLineKind.SUCCESS -> "DONE"
        TerminalLineKind.RISK_GATE -> "RISK"
        TerminalLineKind.SYSTEM -> "DIAG"
    }
    val highlightedBlock = line.kind == TerminalLineKind.COMMAND ||
        line.kind == TerminalLineKind.RISK_GATE ||
        line.kind == TerminalLineKind.STDERR

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (highlightedBlock) {
                    Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(accent.copy(alpha = 0.08f))
                        .border(0.8.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp)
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = line.timestamp,
                    color = accent.copy(alpha = 0.55f),
                    fontSize = 8.8.sp,
                    fontFamily = FontFamily.Monospace
                )
                Surface(
                    color = accent.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        text = "${line.actor}:$kindBadge",
                        color = accent,
                        fontSize = 8.2.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            line.exitCode?.let { code ->
                Text(
                    text = if (code == 0) "EXIT 0 ✓" else "EXIT $code ✕",
                    color = if (code == 0) EmeraldSuccess else PulseRose,
                    fontSize = 8.8.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = line.text,
            color = accent,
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
