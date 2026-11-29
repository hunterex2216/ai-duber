package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.service.AntigravityAdbBridge
import com.example.service.AntigravityGitEngine
import com.example.service.DiffLineKind
import com.example.service.FileDiffArtifact
import com.example.service.GitFileChangeType
import com.example.service.GitFileStatus
import com.example.service.GoogleDriveMemorySyncService
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NeuralViolet
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceVariant
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.launch

private val GitBorder = Color(0xFF233554)
private val GitMuted = Color(0xFF8FA7CC)

/**
 * Built-in AntiGem Git Client styled in Archer Holographic HUD.
 * Provides real branch management, staged/unstaged status, inline unified red/green diffs,
 * commits, commit timeline, discard/revert, Ask-Before-Save Drive backup, and ADB git status probe.
 */
@Composable
fun AntigravityGitClientTab(
    onOpenFileInEditor: (String) -> Unit,
    onWorkspaceChanged: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gitState by AntigravityGitEngine.state.collectAsState()
    val adbState by AntigravityAdbBridge.state.collectAsState()

    var commitMessage by remember { mutableStateOf("") }
    var branchMenuOpen by remember { mutableStateOf(false) }
    var showNewBranchBar by remember { mutableStateOf(false) }
    var newBranchInput by remember { mutableStateOf("") }
    var expandedDiffPath by remember { mutableStateOf<String?>(null) }
    var expandedDiffArtifact by remember { mutableStateOf<FileDiffArtifact?>(null) }
    var pendingDiscardPath by remember { mutableStateOf<String?>(null) }
    var showDriveConfirm by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf("") }
    var adbGitOutput by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        AntigravityGitEngine.refreshStatus(context)
    }

    fun inspectDiff(path: String) {
        if (expandedDiffPath == path) {
            expandedDiffPath = null
            expandedDiffArtifact = null
        } else {
            expandedDiffPath = path
            expandedDiffArtifact = AntigravityGitEngine.computeFileDiff(context, path)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBackground)
            .testTag("antigravity_git_client_tab"),
        contentPadding = PaddingValues(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. HEADER: BRANCH SWITCHER + ACTIONS
        item {
            Surface(
                color = ObsidianSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box {
                            Surface(
                                color = ElectricCyan.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(9.dp),
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .clickable { branchMenuOpen = true }
                                    .testTag("git_branch_selector")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AccountTree,
                                        contentDescription = "Active Branch",
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = gitState.currentBranch,
                                        color = ElectricCyan,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = branchMenuOpen,
                                onDismissRequest = { branchMenuOpen = false },
                                modifier = Modifier.background(ObsidianCard)
                            ) {
                                gitState.branches.forEach { b ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = if (b == gitState.currentBranch) "● $b" else b,
                                                color = if (b == gitState.currentBranch) ElectricCyan else Color(0xFFEAF0FF),
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 12.sp
                                            )
                                        },
                                        onClick = {
                                            branchMenuOpen = false
                                            val (_, msg) = AntigravityGitEngine.createOrSwitchBranch(context, b)
                                            statusBanner = msg
                                            onWorkspaceChanged()
                                        }
                                    )
                                }
                            }
                        }

                        Surface(
                            color = NeuralViolet.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, NeuralViolet.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .clickable { showNewBranchBar = !showNewBranchBar }
                                .testTag("git_new_branch_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = "New Branch", tint = NeuralViolet, modifier = Modifier.size(15.dp))
                                Text("Branch", color = NeuralViolet, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        IconButton(
                            onClick = { showDriveConfirm = true },
                            modifier = Modifier.size(48.dp).testTag("git_drive_backup_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudUpload,
                                contentDescription = "Backup Git Snapshot to Drive",
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                AntigravityGitEngine.refreshStatus(context, "Refreshed status")
                                onWorkspaceChanged()
                                if (AntigravityAdbBridge.isConnected()) {
                                    scope.launch { adbGitOutput = AntigravityGitEngine.queryAdbGitStatus() }
                                }
                            },
                            modifier = Modifier.size(48.dp).testTag("git_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Refresh Git Status",
                                tint = ElectricCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    AnimatedVisibility(visible = showNewBranchBar) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = newBranchInput,
                                onValueChange = { newBranchInput = it },
                                placeholder = { Text("feat/new-branch", fontSize = 11.sp, color = GitMuted) },
                                singleLine = true,
                                textStyle = TextStyle(color = Color(0xFFEAF0FF), fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = NeuralViolet,
                                    unfocusedBorderColor = GitBorder,
                                    focusedContainerColor = ObsidianBackground,
                                    unfocusedContainerColor = ObsidianBackground
                                ),
                                modifier = Modifier.weight(1f).testTag("git_new_branch_input")
                            )
                            Button(
                                onClick = {
                                    val (ok, msg) = AntigravityGitEngine.createOrSwitchBranch(context, newBranchInput)
                                    statusBanner = msg
                                    if (ok) {
                                        newBranchInput = ""
                                        showNewBranchBar = false
                                        onWorkspaceChanged()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = NeuralViolet, contentColor = Color.White),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.height(48.dp)
                            ) {
                                Text("Create", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    // Commit composer
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = commitMessage,
                            onValueChange = { commitMessage = it },
                            placeholder = { Text("Commit message (stages all if none staged)...", fontSize = 11.sp, color = GitMuted) },
                            singleLine = true,
                            textStyle = TextStyle(color = Color(0xFFEAF0FF), fontSize = 12.sp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = GitBorder,
                                focusedContainerColor = ObsidianBackground,
                                unfocusedContainerColor = ObsidianBackground
                            ),
                            modifier = Modifier.weight(1f).testTag("git_commit_message_input")
                        )
                        Button(
                            onClick = {
                                val (ok, msg) = AntigravityGitEngine.commit(context, commitMessage)
                                statusBanner = msg
                                if (ok) {
                                    commitMessage = ""
                                    expandedDiffPath = null
                                    expandedDiffArtifact = null
                                    onWorkspaceChanged()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBackground),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(48.dp).testTag("git_commit_button")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Commit", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }

                    val feedback = statusBanner.ifBlank { gitState.lastMessage }
                    if (feedback.isNotBlank()) {
                        Text(
                            text = feedback,
                            color = EmeraldSuccess,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    if (adbState.status == com.example.service.AdbConnectionStatus.CONNECTED && adbGitOutput.isNotBlank()) {
                        Surface(
                            color = ObsidianBackground,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, NeuralViolet.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "ADB Device Git:\n$adbGitOutput",
                                color = Color(0xFFD5E4FF),
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            }
        }

        // 2. STAGED CHANGES
        if (gitState.stagedFiles.isNotEmpty()) {
            item {
                GitSectionHeader(
                    title = "STAGED CHANGES (${gitState.stagedFiles.size})",
                    accent = EmeraldSuccess,
                    actionLabel = "Unstage All",
                    onAction = { AntigravityGitEngine.unstageAll(context) }
                )
            }
            items(gitState.stagedFiles, key = { "staged_${it.path}" }) { entry ->
                GitFileStatusRow(
                    entry = entry,
                    isExpanded = expandedDiffPath == entry.path,
                    diffArtifact = if (expandedDiffPath == entry.path) expandedDiffArtifact else null,
                    onToggleStage = { AntigravityGitEngine.unstageFile(context, entry.path) },
                    onInspectDiff = { inspectDiff(entry.path) },
                    onOpenInEditor = { onOpenFileInEditor(entry.path) },
                    onRequestDiscard = { pendingDiscardPath = entry.path }
                )
            }
        }

        // 3. UNSTAGED / WORKING TREE CHANGES
        item {
            GitSectionHeader(
                title = "CHANGES (${gitState.unstagedFiles.size})",
                accent = AmberWarning,
                actionLabel = if (gitState.unstagedFiles.isNotEmpty()) "Stage All" else "",
                onAction = { AntigravityGitEngine.stageAll(context) }
            )
        }

        if (gitState.unstagedFiles.isEmpty() && gitState.stagedFiles.isEmpty()) {
            item {
                Surface(
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, GitBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "✓ Working tree clean on branch '${gitState.currentBranch}'. Edit or create files with the Agent or Editor to track changes.",
                        color = GitMuted,
                        fontSize = 11.5.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(gitState.unstagedFiles, key = { "unstaged_${it.path}" }) { entry ->
                GitFileStatusRow(
                    entry = entry,
                    isExpanded = expandedDiffPath == entry.path,
                    diffArtifact = if (expandedDiffPath == entry.path) expandedDiffArtifact else null,
                    onToggleStage = { AntigravityGitEngine.stageFile(context, entry.path) },
                    onInspectDiff = { inspectDiff(entry.path) },
                    onOpenInEditor = { onOpenFileInEditor(entry.path) },
                    onRequestDiscard = { pendingDiscardPath = entry.path }
                )
            }
        }

        // 4. COMMIT HISTORY TIMELINE
        item {
            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 2.dp)
            ) {
                Icon(Icons.Default.History, contentDescription = null, tint = NeuralViolet, modifier = Modifier.size(16.dp))
                Text(
                    text = "COMMIT TIMELINE (${gitState.commits.size})",
                    color = NeuralViolet,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        if (gitState.commits.isEmpty()) {
            item {
                Text(
                    text = "No commits yet on '${gitState.currentBranch}'. Enter a commit message above to create your first snapshot.",
                    color = GitMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
        } else {
            items(gitState.commits.take(25), key = { it.hash }) { commit ->
                Surface(
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(11.dp),
                    border = BorderStroke(1.dp, GitBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                    ) {
                        Surface(
                            color = NeuralViolet.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, NeuralViolet.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = commit.shortHash,
                                color = ElectricCyan,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = commit.message,
                                color = Color(0xFFEAF0FF),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${commit.branch} • ${commit.filesChanged} file${if (commit.filesChanged == 1) "" else "s"} • ${commit.timestampLabel}",
                                color = GitMuted,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }

    // Discard Confirmation Dialog
    val discardTarget = pendingDiscardPath
    if (discardTarget != null) {
        AlertDialog(
            onDismissRequest = { pendingDiscardPath = null },
            containerColor = ObsidianCard,
            title = { Text("Discard changes?", color = PulseRose, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Text(
                    "Revert '$discardTarget' back to the last commit (or delete if untracked)? This cannot be undone.",
                    color = Color(0xFFEAF0FF),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val msg = AntigravityGitEngine.discardFileChanges(context, discardTarget)
                        statusBanner = msg
                        pendingDiscardPath = null
                        expandedDiffPath = null
                        expandedDiffArtifact = null
                        onWorkspaceChanged()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PulseRose, contentColor = Color.White)
                ) {
                    Text("Discard")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDiscardPath = null }) {
                    Text("Cancel", color = GitMuted)
                }
            }
        )
    }

    // Ask-Before-Save Google Drive Snapshot Confirmation Dialog
    if (showDriveConfirm) {
        AlertDialog(
            onDismissRequest = { showDriveConfirm = false },
            containerColor = ObsidianCard,
            title = { Text("Ask-Before-Save: Drive Git Backup", color = ElectricCyan, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Text(
                    "Upload a Markdown Git snapshot of branch '${gitState.currentBranch}' (${gitState.commits.size} commits) to Google Drive /AI_OS_Memory?",
                    color = Color(0xFFEAF0FF),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDriveConfirm = false
                        val md = AntigravityGitEngine.buildDriveSnapshotMarkdown(context)
                        scope.launch {
                            val title = "git_snapshot_${gitState.currentBranch}_${System.currentTimeMillis() / 1000}.md"
                            val ok = GoogleDriveMemorySyncService.backupGeneratedFileToDrive(
                                context = context,
                                fileName = title,
                                mimeType = "text/markdown",
                                contentBytes = md.toByteArray(Charsets.UTF_8),
                                summaryDescription = "Antigravity Git snapshot (${gitState.currentBranch})"
                            )
                            statusBanner = if (ok) "☁ Saved Git snapshot '$title' to Google Drive /AI_OS_Memory"
                            else "Connect Google Drive first to back up Git snapshots."
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBackground)
                ) {
                    Text("Save to Drive")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDriveConfirm = false }) {
                    Text("Cancel", color = GitMuted)
                }
            }
        )
    }
}

@Composable
private fun GitSectionHeader(
    title: String,
    accent: Color,
    actionLabel: String,
    onAction: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 2.dp)
    ) {
        Text(
            text = title,
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = FontFamily.Monospace
        )
        if (actionLabel.isNotBlank()) {
            OutlinedButton(
                onClick = onAction,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Text(actionLabel, color = accent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun GitFileStatusRow(
    entry: GitFileStatus,
    isExpanded: Boolean,
    diffArtifact: FileDiffArtifact?,
    onToggleStage: () -> Unit,
    onInspectDiff: () -> Unit,
    onOpenInEditor: () -> Unit,
    onRequestDiscard: () -> Unit
) {
    val badgeColor = when (entry.changeType) {
        GitFileChangeType.ADDED -> EmeraldSuccess
        GitFileChangeType.MODIFIED -> AmberWarning
        GitFileChangeType.UNTRACKED -> ElectricCyan
        GitFileChangeType.DELETED -> PulseRose
    }

    Surface(
        color = ObsidianSurface,
        shape = RoundedCornerShape(11.dp),
        border = BorderStroke(1.dp, if (isExpanded) ElectricCyan.copy(alpha = 0.55f) else GitBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onInspectDiff() }
                    .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(5.dp),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.6f))
                ) {
                    Text(
                        text = entry.changeType.badge,
                        color = badgeColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                Text(
                    text = entry.path,
                    color = Color(0xFFEAF0FF),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                IconButton(onClick = onInspectDiff, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Difference, contentDescription = "Toggle Diff", tint = ElectricCyan, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onOpenInEditor, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Code, contentDescription = "Open in Editor", tint = NeuralViolet, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onRequestDiscard, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Default.Restore, contentDescription = "Discard Changes", tint = PulseRose, modifier = Modifier.size(17.dp))
                }
                IconButton(onClick = onToggleStage, modifier = Modifier.size(40.dp)) {
                    Icon(
                        imageVector = if (entry.isStaged) Icons.Default.Remove else Icons.Default.Add,
                        contentDescription = if (entry.isStaged) "Unstage" else "Stage",
                        tint = if (entry.isStaged) AmberWarning else EmeraldSuccess,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            AnimatedVisibility(visible = isExpanded && diffArtifact != null) {
                val diff = diffArtifact ?: return@AnimatedVisibility
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ObsidianBackground)
                        .padding(8.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Text("+${diff.addedCount}", color = EmeraldSuccess, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text("-${diff.removedCount}", color = PulseRose, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Text(
                            text = if (diff.isNewFile) "new file" else "unified diff",
                            color = GitMuted,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        diff.lines.take(80).forEach { line ->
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
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(bg)
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
