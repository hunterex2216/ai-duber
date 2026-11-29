package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import com.example.service.AgentSessionRecord
import com.example.service.AntigravityGitEngine
import com.example.service.AntigravityHubService
import com.example.service.AntigravityRuntimeManager
import com.example.service.AntigravitySessionStore
import com.example.service.GitFileChangeType
import com.example.service.GoogleDriveMemorySyncService
import com.example.service.WorkspaceFileEntry
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NeuralViolet
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.PulseRose
import kotlinx.coroutines.launch
import java.util.Locale

private val DrawerBorder = Color(0xFF233554)
private val DrawerMuted = Color(0xFF8FA7CC)

/**
 * Collapsible AntiGem IDE Side Drawer styled in Archer Holographic HUD.
 * Hosts two switchable panels:
 * 0 = Multi-Session Conversation History (New, Switch, Rename, Delete, Drive Backup)
 * 1 = Collapsible Workspace File Explorer Tree (Folders, Git Badges M/A/?, CRUD, Open in Editor)
 */
@Composable
fun AntigravityIdeDrawerContent(
    workspaceFiles: List<WorkspaceFileEntry>,
    activeEditorPath: String,
    initialSection: Int = 1,
    onSelectSession: (String) -> Unit,
    onCreateNewSession: () -> Unit,
    onOpenFile: (String) -> Unit,
    onWorkspaceChanged: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessions by AntigravitySessionStore.sessions.collectAsState()
    val activeSessionId by AntigravitySessionStore.activeSessionId.collectAsState()
    val gitState by AntigravityGitEngine.state.collectAsState()

    var section by remember(initialSection) { mutableIntStateOf(initialSection) }
    val collapsedDirs = remember { mutableStateMapOf<String, Boolean>() }

    var showCreateDialogMode by remember { mutableStateOf<String?>(null) } // "file" or "folder"
    var createPathInput by remember { mutableStateOf("") }
    var renameSessionTarget by remember { mutableStateOf<AgentSessionRecord?>(null) }
    var renameSessionText by remember { mutableStateOf("") }
    var backupSessionTarget by remember { mutableStateOf<AgentSessionRecord?>(null) }
    var drawerToast by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(304.dp)
            .background(ObsidianBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(10.dp)
            .testTag("antigravity_ide_drawer"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Drawer Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                Text(
                    text = "ANTIGEM WORKSPACE",
                    color = ElectricCyan,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Branch: ${gitState.currentBranch} • ${sessions.size} session${if (sessions.size == 1) "" else "s"}",
                    color = DrawerMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            IconButton(
                onClick = {
                    AntigravityGitEngine.refreshStatus(context)
                    onWorkspaceChanged()
                },
                modifier = Modifier.size(44.dp)
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Refresh Explorer", tint = ElectricCyan, modifier = Modifier.size(18.dp))
            }
        }

        // 2-Segment Switcher: Sessions | Explorer
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            DrawerSegmentPill(
                label = "Sessions (${sessions.size})",
                selected = section == 0,
                accent = NeuralViolet,
                onClick = { section = 0 },
                modifier = Modifier.weight(1f).testTag("drawer_tab_sessions")
            )
            DrawerSegmentPill(
                label = "Explorer (${workspaceFiles.count { !it.isDirectory }})",
                selected = section == 1,
                accent = ElectricCyan,
                onClick = { section = 1 },
                modifier = Modifier.weight(1f).testTag("drawer_tab_explorer")
            )
        }

        if (drawerToast.isNotBlank()) {
            Text(
                text = drawerToast,
                color = EmeraldSuccess,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 2
            )
        }

        if (section == 0) {
            // MULTI-SESSION HISTORY
            Button(
                onClick = onCreateNewSession,
                colors = ButtonDefaults.buttonColors(containerColor = NeuralViolet, contentColor = Color.White),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("drawer_new_session_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("New Agent Session", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(sessions, key = { it.id }) { session ->
                    val isActive = session.id == activeSessionId
                    Surface(
                        color = if (isActive) NeuralViolet.copy(alpha = 0.16f) else ObsidianSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (isActive) NeuralViolet.copy(alpha = 0.7f) else DrawerBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectSession(session.id) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChatBubbleOutline,
                                contentDescription = null,
                                tint = if (isActive) ElectricCyan else DrawerMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = session.title,
                                    color = if (isActive) Color.White else Color(0xFFD5E4FF),
                                    fontSize = 12.sp,
                                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${session.messageCount} msgs • ${session.modelId.take(18)}",
                                    color = DrawerMuted,
                                    fontSize = 9.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = { backupSessionTarget = session },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.CloudUpload, contentDescription = "Save Session to Drive", tint = EmeraldSuccess, modifier = Modifier.size(15.dp))
                            }
                            IconButton(
                                onClick = {
                                    renameSessionTarget = session
                                    renameSessionText = session.title
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = "Rename Session", tint = ElectricCyan, modifier = Modifier.size(15.dp))
                            }
                            IconButton(
                                onClick = {
                                    AntigravityHubService.deleteSession(context, session.id)
                                    drawerToast = "Deleted session '${session.title}'"
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete Session", tint = PulseRose, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                }
            }
        } else {
            // COLLAPSIBLE FILE EXPLORER TREE
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Surface(
                    color = ElectricCyan.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clickable {
                            createPathInput = ""
                            showCreateDialogMode = "file"
                        }
                        .testTag("drawer_new_file_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.NoteAdd, contentDescription = "New File", tint = ElectricCyan, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("+ File", color = ElectricCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    color = NeuralViolet.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, NeuralViolet.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clickable {
                            createPathInput = ""
                            showCreateDialogMode = "folder"
                        }
                        .testTag("drawer_new_folder_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "New Folder", tint = NeuralViolet, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("+ Folder", color = NeuralViolet, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            val visibleEntries = remember(workspaceFiles, collapsedDirs.toMap()) {
                workspaceFiles.filter { entry ->
                    val parts = entry.relativePath.split('/')
                    var ancestor = ""
                    var hidden = false
                    for (i in 0 until parts.size - 1) {
                        ancestor = if (ancestor.isEmpty()) parts[i] else "$ancestor/${parts[i]}"
                        if (collapsedDirs[ancestor] == true) {
                            hidden = true
                            break
                        }
                    }
                    !hidden
                }
            }

            if (visibleEntries.isEmpty()) {
                Surface(
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, DrawerBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Workspace is empty. Tap + File or ask Antigravity to build a project.",
                        color = DrawerMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    items(visibleEntries, key = { it.relativePath }) { entry ->
                        val depth = entry.relativePath.count { it == '/' }
                        val isCollapsed = collapsedDirs[entry.relativePath] == true
                        val isSelected = !entry.isDirectory && entry.relativePath == activeEditorPath
                        val gitBadge = gitState.statusByPath[entry.relativePath]

                        Surface(
                            color = if (isSelected) ElectricCyan.copy(alpha = 0.14f) else Color.Transparent,
                            shape = RoundedCornerShape(8.dp),
                            border = if (isSelected) BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (entry.isDirectory) {
                                        collapsedDirs[entry.relativePath] = !isCollapsed
                                    } else {
                                        onOpenFile(entry.relativePath)
                                    }
                                }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        start = (8 + depth * 14).dp,
                                        end = 4.dp,
                                        top = 6.dp,
                                        bottom = 6.dp
                                    )
                            ) {
                                if (entry.isDirectory) {
                                    Icon(
                                        imageVector = if (isCollapsed) Icons.Default.ExpandMore else Icons.Default.ExpandLess,
                                        contentDescription = null,
                                        tint = DrawerMuted,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Icon(
                                        imageVector = if (isCollapsed) Icons.Default.Folder else Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        tint = AmberWarning,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Description,
                                        contentDescription = null,
                                        tint = fileTintForPath(entry.relativePath),
                                        modifier = Modifier.size(15.dp)
                                    )
                                }

                                Text(
                                    text = entry.name,
                                    color = if (isSelected) ElectricCyan else Color(0xFFEAF0FF),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = if (isSelected || entry.isDirectory) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )

                                if (gitBadge != null) {
                                    val badgeColor = when (gitBadge) {
                                        GitFileChangeType.ADDED -> EmeraldSuccess
                                        GitFileChangeType.MODIFIED -> AmberWarning
                                        GitFileChangeType.UNTRACKED -> ElectricCyan
                                        GitFileChangeType.DELETED -> PulseRose
                                    }
                                    Text(
                                        text = gitBadge.badge,
                                        color = badgeColor,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(horizontal = 4.dp)
                                    )
                                }

                                if (!entry.isDirectory) {
                                    IconButton(
                                        onClick = {
                                            if (AntigravityRuntimeManager.deleteWorkspacePath(context, entry.relativePath)) {
                                                AntigravityGitEngine.refreshStatus(context)
                                                onWorkspaceChanged()
                                                drawerToast = "Deleted ${entry.name}"
                                            }
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete ${entry.name}",
                                            tint = PulseRose.copy(alpha = 0.7f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Create File / Folder Dialog
    val createMode = showCreateDialogMode
    if (createMode != null) {
        AlertDialog(
            onDismissRequest = { showCreateDialogMode = null },
            containerColor = ObsidianCard,
            title = {
                Text(
                    text = if (createMode == "file") "Create Workspace File" else "Create Folder",
                    color = ElectricCyan,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                OutlinedTextField(
                    value = createPathInput,
                    onValueChange = { createPathInput = it },
                    placeholder = {
                        Text(
                            if (createMode == "file") "src/app.js or index.html" else "src/components",
                            fontSize = 12.sp,
                            color = DrawerMuted
                        )
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = Color(0xFFEAF0FF), fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = DrawerBorder,
                        focusedContainerColor = ObsidianBackground,
                        unfocusedContainerColor = ObsidianBackground
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val rel = createPathInput.trim()
                        if (rel.isNotBlank()) {
                            if (createMode == "file") {
                                val f = AntigravityRuntimeManager.writeWorkspaceFile(context, rel, "")
                                if (f != null) {
                                    AntigravityGitEngine.refreshStatus(context)
                                    onWorkspaceChanged()
                                    onOpenFile(rel)
                                }
                            } else {
                                if (AntigravityRuntimeManager.createWorkspaceDirectory(context, rel)) {
                                    onWorkspaceChanged()
                                }
                            }
                        }
                        showCreateDialogMode = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBackground)
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialogMode = null }) {
                    Text("Cancel", color = DrawerMuted)
                }
            }
        )
    }

    // Rename Session Dialog
    val renTarget = renameSessionTarget
    if (renTarget != null) {
        AlertDialog(
            onDismissRequest = { renameSessionTarget = null },
            containerColor = ObsidianCard,
            title = { Text("Rename Session", color = ElectricCyan, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                OutlinedTextField(
                    value = renameSessionText,
                    onValueChange = { renameSessionText = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Color(0xFFEAF0FF), fontSize = 13.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = DrawerBorder,
                        focusedContainerColor = ObsidianBackground,
                        unfocusedContainerColor = ObsidianBackground
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        AntigravityHubService.renameSession(context, renTarget.id, renameSessionText)
                        renameSessionTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBackground)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameSessionTarget = null }) {
                    Text("Cancel", color = DrawerMuted)
                }
            }
        )
    }

    // Ask-Before-Save Session Backup to Google Drive
    val bTarget = backupSessionTarget
    if (bTarget != null) {
        AlertDialog(
            onDismissRequest = { backupSessionTarget = null },
            containerColor = ObsidianCard,
            title = { Text("Ask-Before-Save: Drive Session Backup", color = EmeraldSuccess, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Text(
                    "Save session '${bTarget.title}' (${bTarget.messageCount} messages) to Google Drive /AI_OS_Memory?",
                    color = Color(0xFFEAF0FF),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val md = AntigravitySessionStore.exportSessionMarkdown(bTarget.id)
                        val safeName = bTarget.title.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "_").take(24)
                        backupSessionTarget = null
                        scope.launch {
                            val ok = GoogleDriveMemorySyncService.backupGeneratedFileToDrive(
                                context = context,
                                fileName = "session_${safeName}_${bTarget.id}.md",
                                mimeType = "text/markdown",
                                contentBytes = md.toByteArray(Charsets.UTF_8),
                                summaryDescription = "Antigravity Agent Session: ${bTarget.title}"
                            )
                            drawerToast = if (ok) "☁ Saved session to Google Drive" else "Connect Google Drive first"
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = ObsidianBackground)
                ) {
                    Text("Save to Drive")
                }
            },
            dismissButton = {
                TextButton(onClick = { backupSessionTarget = null }) {
                    Text("Cancel", color = DrawerMuted)
                }
            }
        )
    }
}

@Composable
private fun DrawerSegmentPill(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) accent.copy(alpha = 0.18f) else ObsidianSurface,
        shape = RoundedCornerShape(9.dp),
        border = BorderStroke(1.dp, if (selected) accent.copy(alpha = 0.75f) else DrawerBorder),
        modifier = modifier
            .height(42.dp)
            .clickable { onClick() }
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = label,
                color = if (selected) accent else DrawerMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

private fun fileTintForPath(path: String): Color {
    val ext = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
    return when (ext) {
        "kt", "kts", "java" -> NeuralViolet
        "html", "htm", "css" -> ElectricCyan
        "js", "ts", "jsx", "tsx", "py" -> AmberWarning
        "json", "md", "txt", "sh" -> EmeraldSuccess
        else -> Color(0xFF9EB4D8)
    }
}
