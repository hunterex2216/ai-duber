package com.example.ui.screens

import android.content.Context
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Difference
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.service.AntigravityChatArtifacts
import com.example.service.AntigravityGitEngine
import com.example.service.AntigravityHubService
import com.example.service.AntigravityRuntimeManager
import com.example.service.DiffLineKind
import com.example.service.WorkspaceFileEntry
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NeuralViolet
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.PulseRose
import java.util.Locale

private val EditorBorder = Color(0xFF233554)
private val EditorMuted = Color(0xFF8FA7CC)
private val EditorGutterBg = Color(0xFF0A1020)

data class OpenEditorTab(
    val path: String,
    val savedContent: String,
    val fieldValue: TextFieldValue,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList()
) {
    val content: String get() = fieldValue.text
    val isDirty: Boolean get() = content != savedContent
}

/**
 * Hoisted multi-tab editor state so open code tabs, cursor positions, and undo/redo history
 * survive switching between Agent, Editor, Git, Shell, and Browser tabs in the Full-Screen IDE.
 */
@Stable
class IdeEditorController {
    val openTabs = mutableStateListOf<OpenEditorTab>()
    var activeTabPath by mutableStateOf("")
    var statusMessage by mutableStateOf("")

    val activeTab: OpenEditorTab?
        get() = openTabs.firstOrNull { it.path == activeTabPath }

    fun openFile(context: Context, relPath: String): Boolean {
        val clean = relPath.trim()
        if (clean.isBlank()) return false
        val existingIdx = openTabs.indexOfFirst { it.path == clean }
        if (existingIdx >= 0) {
            // Reload from disk if tab isn't dirty (so agent edits show up immediately!)
            val tab = openTabs[existingIdx]
            if (!tab.isDirty) {
                val (ok, fresh) = AntigravityRuntimeManager.readWorkspaceFile(context, clean)
                if (ok && fresh != tab.content) {
                    openTabs[existingIdx] = tab.copy(
                        savedContent = fresh,
                        fieldValue = TextFieldValue(fresh, TextRange(0))
                    )
                }
            }
            activeTabPath = clean
            statusMessage = ""
            return true
        }
        val (ok, textOrErr) = AntigravityRuntimeManager.readWorkspaceFile(context, clean)
        return if (ok) {
            openTabs.add(
                OpenEditorTab(
                    path = clean,
                    savedContent = textOrErr,
                    fieldValue = TextFieldValue(textOrErr, TextRange(0))
                )
            )
            activeTabPath = clean
            statusMessage = ""
            true
        } else {
            statusMessage = textOrErr
            false
        }
    }

    fun closeTab(path: String) {
        val idx = openTabs.indexOfFirst { it.path == path }
        if (idx < 0) return
        openTabs.removeAt(idx)
        if (activeTabPath == path) {
            activeTabPath = openTabs.getOrNull((idx - 1).coerceAtLeast(0))?.path.orEmpty()
        }
    }

    fun updateActiveTab(transform: (OpenEditorTab) -> OpenEditorTab) {
        val idx = openTabs.indexOfFirst { it.path == activeTabPath }
        if (idx >= 0) {
            openTabs[idx] = transform(openTabs[idx])
        }
    }

    fun saveActiveTab(context: Context, onWorkspaceChanged: () -> Unit) {
        val tab = activeTab ?: return
        val written = AntigravityRuntimeManager.writeWorkspaceFile(context, tab.path, tab.content)
        if (written != null) {
            updateActiveTab { it.copy(savedContent = it.content) }
            AntigravityGitEngine.refreshStatus(context)
            onWorkspaceChanged()
            statusMessage = "✓ Saved ${tab.path} (${tab.content.length} chars)"
            val low = tab.path.lowercase(Locale.ROOT)
            if (low.endsWith(".html") || low.endsWith(".htm")) {
                AntigravityHubService.notifyHtmlWritten(tab.path)
            }
        } else {
            statusMessage = "Save blocked (invalid path or > 256 KB)"
        }
    }
}

/**
 * Full-Screen AntiGem Multi-Tab Syntax-Highlighted Code Editor styled in Archer Holographic HUD.
 * Features persistent tabs, synchronized line numbers, reliable Find & Replace with match navigation,
 * auto-indent, undo/redo, live unified diff view, and cursor-aware mobile coding quick-keys.
 */
@Composable
fun AntigravityMobileIdeTab(
    controller: IdeEditorController,
    files: List<WorkspaceFileEntry>,
    onOpenDrawerExplorer: () -> Unit,
    onRefreshFiles: () -> Unit,
    onOpenInBrowser: (String) -> Unit,
    onPinMiniApp: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val activeTab = controller.activeTab

    var showFindReplace by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var activeMatchIdx by remember { mutableIntStateOf(0) }
    var showDiffMode by remember { mutableStateOf(false) }

    val matchOffsets = remember(activeTab?.content, findQuery) {
        val text = activeTab?.content.orEmpty()
        val q = findQuery
        if (q.isBlank() || text.isEmpty()) emptyList()
        else {
            val out = mutableListOf<Int>()
            var pos = text.indexOf(q, startIndex = 0, ignoreCase = true)
            while (pos >= 0 && out.size < 500) {
                out.add(pos)
                pos = text.indexOf(q, startIndex = pos + q.length, ignoreCase = true)
            }
            out
        }
    }

    fun jumpToMatch(index: Int) {
        if (matchOffsets.isEmpty()) return
        val wrapped = ((index % matchOffsets.size) + matchOffsets.size) % matchOffsets.size
        activeMatchIdx = wrapped
        val start = matchOffsets[wrapped]
        val end = (start + findQuery.length).coerceAtMost(activeTab?.content?.length ?: start)
        controller.updateActiveTab { tab ->
            tab.copy(fieldValue = tab.fieldValue.copy(selection = TextRange(start, end)))
        }
    }

    fun insertAtCursor(insertText: String, cursorBackOffset: Int = 0) {
        val tab = controller.activeTab ?: return
        val fv = tab.fieldValue
        val start = fv.selection.min.coerceIn(0, fv.text.length)
        val end = fv.selection.max.coerceIn(start, fv.text.length)
        val nextText = fv.text.substring(0, start) + insertText + fv.text.substring(end)
        val nextCursor = (start + insertText.length - cursorBackOffset).coerceIn(0, nextText.length)
        controller.updateActiveTab { cur ->
            cur.copy(
                fieldValue = TextFieldValue(nextText, TextRange(nextCursor)),
                undoStack = (cur.undoStack + cur.content).takeLast(40),
                redoStack = emptyList()
            )
        }
    }

    fun applySmartEdit(newVal: TextFieldValue) {
        val tab = controller.activeTab ?: return
        val oldText = tab.content
        if (newVal.text == oldText) {
            controller.updateActiveTab { it.copy(fieldValue = newVal) }
            return
        }

        // Auto-indent when user presses Enter (single '\n' inserted)
        var finalVal = newVal
        if (newVal.text.length == oldText.length + 1) {
            val cursor = newVal.selection.start
            if (cursor > 0 && cursor <= newVal.text.length && newVal.text[cursor - 1] == '\n') {
                val prevLineStart = newVal.text.lastIndexOf('\n', startIndex = (cursor - 2).coerceAtLeast(0)) + 1
                val prevLine = newVal.text.substring(prevLineStart, cursor - 1)
                val leadingSpaces = prevLine.takeWhile { it == ' ' || it == '\t' }
                val extraIndent = if (prevLine.trimEnd().endsWith("{") || prevLine.trimEnd().endsWith(":")) "  " else ""
                val indent = leadingSpaces + extraIndent
                if (indent.isNotEmpty()) {
                    val inserted = newVal.text.substring(0, cursor) + indent + newVal.text.substring(cursor)
                    finalVal = TextFieldValue(inserted, TextRange(cursor + indent.length))
                }
            }
        }

        controller.updateActiveTab { cur ->
            val pushUndo = if (cur.undoStack.lastOrNull() != cur.content) {
                (cur.undoStack + cur.content).takeLast(40)
            } else cur.undoStack
            cur.copy(
                fieldValue = finalVal,
                undoStack = pushUndo,
                redoStack = emptyList()
            )
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianBackground)
            .testTag("antigravity_code_editor_tab")
    ) {
        // 1. MULTI-TAB BAR + EXPLORER TRIGGER
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(ObsidianSurface)
                .padding(horizontal = 6.dp, vertical = 5.dp)
        ) {
            Surface(
                color = ElectricCyan.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                modifier = Modifier
                    .height(38.dp)
                    .clickable { onOpenDrawerExplorer() }
                    .testTag("editor_open_explorer_drawer")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 9.dp)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = "Explorer", tint = ElectricCyan, modifier = Modifier.size(15.dp))
                    Text("Files", color = ElectricCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
            ) {
                controller.openTabs.forEach { tab ->
                    val isSelected = tab.path == controller.activeTabPath
                    val fileName = tab.path.substringAfterLast('/')
                    Surface(
                        color = if (isSelected) ElectricCyan.copy(alpha = 0.16f) else ObsidianBackground,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, if (isSelected) ElectricCyan.copy(alpha = 0.8f) else EditorBorder),
                        modifier = Modifier
                            .height(38.dp)
                            .clickable {
                                controller.activeTabPath = tab.path
                                showDiffMode = false
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(start = 9.dp, end = 4.dp)
                        ) {
                            Text(
                                text = (if (tab.isDirty) "● " else "") + fileName,
                                color = if (isSelected) ElectricCyan else Color(0xFFD5E4FF),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = { controller.closeTab(tab.path) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close $fileName", tint = EditorMuted, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                }
            }
        }

        // 2. EDITOR ACTION TOOLBAR (Undo, Redo, Find, Diff, Preview, Save)
        if (activeTab != null) {
            val isHtml = activeTab.path.lowercase(Locale.ROOT).let { it.endsWith(".html") || it.endsWith(".htm") }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianCard)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                IconButton(
                    onClick = {
                        val prev = activeTab.undoStack.lastOrNull() ?: return@IconButton
                        controller.updateActiveTab { cur ->
                            cur.copy(
                                fieldValue = TextFieldValue(prev, TextRange(prev.length)),
                                undoStack = cur.undoStack.dropLast(1),
                                redoStack = (cur.redoStack + cur.content).takeLast(40)
                            )
                        }
                    },
                    enabled = activeTab.undoStack.isNotEmpty(),
                    modifier = Modifier.size(40.dp).testTag("editor_undo_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Undo,
                        contentDescription = "Undo",
                        tint = if (activeTab.undoStack.isNotEmpty()) ElectricCyan else EditorMuted.copy(alpha = 0.35f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = {
                        val next = activeTab.redoStack.lastOrNull() ?: return@IconButton
                        controller.updateActiveTab { cur ->
                            cur.copy(
                                fieldValue = TextFieldValue(next, TextRange(next.length)),
                                redoStack = cur.redoStack.dropLast(1),
                                undoStack = (cur.undoStack + cur.content).takeLast(40)
                            )
                        }
                    },
                    enabled = activeTab.redoStack.isNotEmpty(),
                    modifier = Modifier.size(40.dp).testTag("editor_redo_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.Redo,
                        contentDescription = "Redo",
                        tint = if (activeTab.redoStack.isNotEmpty()) ElectricCyan else EditorMuted.copy(alpha = 0.35f),
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = { showFindReplace = !showFindReplace },
                    modifier = Modifier.size(40.dp).testTag("editor_find_replace_toggle")
                ) {
                    Icon(
                        Icons.Default.Search,
                        contentDescription = "Find & Replace",
                        tint = if (showFindReplace) ElectricCyan else EditorMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }

                IconButton(
                    onClick = { showDiffMode = !showDiffMode },
                    modifier = Modifier.size(40.dp).testTag("editor_diff_toggle")
                ) {
                    Icon(
                        Icons.Default.Difference,
                        contentDescription = "Live Diff",
                        tint = if (showDiffMode) NeuralViolet else EditorMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (isHtml) {
                    IconButton(
                        onClick = {
                            if (activeTab.isDirty) controller.saveActiveTab(context, onRefreshFiles)
                            onOpenInBrowser(activeTab.path)
                        },
                        modifier = Modifier.size(40.dp).testTag("editor_preview_html_button")
                    ) {
                        Icon(Icons.Default.Language, contentDescription = "Preview HTML", tint = EmeraldSuccess, modifier = Modifier.size(18.dp))
                    }
                    IconButton(
                        onClick = {
                            if (activeTab.isDirty) controller.saveActiveTab(context, onRefreshFiles)
                            onPinMiniApp(activeTab.path)
                        },
                        modifier = Modifier.size(40.dp).testTag("editor_pin_miniapp_button")
                    ) {
                        Icon(Icons.Default.Apps, contentDescription = "Pin as Mini-App", tint = NeuralViolet, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.weight(1f))

                Text(
                    text = "${activeTab.content.count { it == '\n' } + 1}L",
                    color = EditorMuted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(end = 6.dp)
                )

                Button(
                    onClick = { controller.saveActiveTab(context, onRefreshFiles) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (activeTab.isDirty) ElectricCyan else ObsidianSurface,
                        contentColor = if (activeTab.isDirty) ObsidianBackground else EmeraldSuccess
                    ),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(36.dp).testTag("editor_save_button")
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (activeTab.isDirty) "Save*" else "Saved", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                }
            }

            // 3. RELIABLE FIND & REPLACE BAR
            AnimatedVisibility(visible = showFindReplace) {
                Surface(
                    color = ObsidianSurface,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = findQuery,
                                onValueChange = {
                                    findQuery = it
                                    activeMatchIdx = 0
                                },
                                placeholder = { Text("Find...", fontSize = 11.sp, color = EditorMuted) },
                                singleLine = true,
                                textStyle = TextStyle(color = Color(0xFFEAF0FF), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = ElectricCyan,
                                    unfocusedBorderColor = EditorBorder,
                                    focusedContainerColor = ObsidianBackground,
                                    unfocusedContainerColor = ObsidianBackground
                                ),
                                modifier = Modifier.weight(1f).testTag("editor_find_input")
                            )
                            Text(
                                text = if (matchOffsets.isEmpty()) "0/0" else "${(activeMatchIdx.coerceIn(0, matchOffsets.lastIndex)) + 1}/${matchOffsets.size}",
                                color = if (matchOffsets.isNotEmpty()) ElectricCyan else EditorMuted,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                            IconButton(
                                onClick = { jumpToMatch(activeMatchIdx - 1) },
                                enabled = matchOffsets.isNotEmpty(),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous Match", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { jumpToMatch(activeMatchIdx + 1) },
                                enabled = matchOffsets.isNotEmpty(),
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next Match", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = replaceQuery,
                                onValueChange = { replaceQuery = it },
                                placeholder = { Text("Replace with...", fontSize = 11.sp, color = EditorMuted) },
                                singleLine = true,
                                textStyle = TextStyle(color = Color(0xFFEAF0FF), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = NeuralViolet,
                                    unfocusedBorderColor = EditorBorder,
                                    focusedContainerColor = ObsidianBackground,
                                    unfocusedContainerColor = ObsidianBackground
                                ),
                                modifier = Modifier.weight(1f).testTag("editor_replace_input")
                            )
                            OutlinedButton(
                                onClick = {
                                    if (findQuery.isBlank() || matchOffsets.isEmpty()) return@OutlinedButton
                                    val idx = activeMatchIdx.coerceIn(0, matchOffsets.lastIndex)
                                    val start = matchOffsets[idx]
                                    val end = (start + findQuery.length).coerceAtMost(activeTab.content.length)
                                    val replaced = activeTab.content.substring(0, start) + replaceQuery + activeTab.content.substring(end)
                                    controller.updateActiveTab { cur ->
                                        cur.copy(
                                            fieldValue = TextFieldValue(replaced, TextRange(start + replaceQuery.length)),
                                            undoStack = (cur.undoStack + cur.content).takeLast(40),
                                            redoStack = emptyList()
                                        )
                                    }
                                    controller.statusMessage = "Replaced 1 occurrence"
                                },
                                enabled = matchOffsets.isNotEmpty(),
                                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.height(40.dp)
                            ) {
                                Text("Replace", color = ElectricCyan, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                            Button(
                                onClick = {
                                    if (findQuery.isBlank() || matchOffsets.isEmpty()) return@Button
                                    val count = matchOffsets.size
                                    val replaced = activeTab.content.replace(findQuery, replaceQuery, ignoreCase = true)
                                    controller.updateActiveTab { cur ->
                                        cur.copy(
                                            fieldValue = TextFieldValue(replaced, TextRange(0)),
                                            undoStack = (cur.undoStack + cur.content).takeLast(40),
                                            redoStack = emptyList()
                                        )
                                    }
                                    controller.statusMessage = "Replaced $count match${if (count == 1) "" else "es"}"
                                },
                                enabled = matchOffsets.isNotEmpty(),
                                colors = ButtonDefaults.buttonColors(containerColor = NeuralViolet, contentColor = Color.White),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.height(40.dp).testTag("editor_replace_all_button")
                            ) {
                                Text("All", fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        if (controller.statusMessage.isNotBlank()) {
            Text(
                text = controller.statusMessage,
                color = EmeraldSuccess,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }

        // 4. MAIN CODE VIEWPORT OR EMPTY STATE
        if (activeTab == null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(18.dp)
            ) {
                Surface(
                    color = ObsidianSurface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Icon(Icons.Default.Code, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(34.dp))
                        Text(
                            text = "Holographic Multi-Tab Code Editor",
                            color = Color(0xFFEAF0FF),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Open any file from the collapsible Explorer drawer, or tap a file below to start editing with syntax highlighting, auto-indent, and live Git diffs.",
                            color = EditorMuted,
                            fontSize = 12.sp
                        )
                        Button(
                            onClick = onOpenDrawerExplorer,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = ObsidianBackground),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.height(44.dp)
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open File Explorer Drawer", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
                        }

                        val quickFiles = files.filter { !it.isDirectory }.take(5)
                        if (quickFiles.isNotEmpty()) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                            ) {
                                Text("QUICK OPEN", color = NeuralViolet, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                quickFiles.forEach { entry ->
                                    Surface(
                                        color = ObsidianBackground,
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, EditorBorder),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { controller.openFile(context, entry.relativePath) }
                                    ) {
                                        Text(
                                            text = entry.relativePath,
                                            color = ElectricCyan,
                                            fontSize = 11.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else if (showDiffMode) {
            val diff = remember(activeTab.savedContent, activeTab.content, activeTab.path) {
                AntigravityChatArtifacts.computeUnifiedDiff(
                    filePath = activeTab.path,
                    oldText = activeTab.savedContent,
                    newText = activeTab.content
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "LIVE DIFF vs SAVED: ${activeTab.path} (+${diff.addedCount} / -${diff.removedCount})",
                    color = ElectricCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                if (diff.lines.isEmpty()) {
                    Text("✓ No unsaved changes in ${activeTab.path}", color = EmeraldSuccess, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                } else {
                    diff.lines.forEach { line ->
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
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.background(bg).padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        } else {
            // SYNCHRONIZED GUTTER + SYNTAX-HIGHLIGHTED EDITOR
            val verticalScroll = rememberScrollState()
            val horizontalScroll = rememberScrollState()
            val lineCount = remember(activeTab.content) { activeTab.content.count { it == '\n' } + 1 }
            val ext = remember(activeTab.path) { activeTab.path.substringAfterLast('.', "").lowercase(Locale.ROOT) }
            val syntaxTransformation = remember(ext, findQuery) {
                HolographicSyntaxTransformation(ext = ext, highlightQuery = findQuery)
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(verticalScroll)
            ) {
                // Synchronized line numbers gutter
                Column(
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier
                        .background(EditorGutterBg)
                        .padding(start = 6.dp, end = 8.dp, top = 10.dp, bottom = 24.dp)
                ) {
                    val gutterText = remember(lineCount) {
                        (1..lineCount).joinToString("\n")
                    }
                    Text(
                        text = gutterText,
                        color = EditorMuted.copy(alpha = 0.55f),
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(horizontalScroll)
                        .padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 24.dp)
                ) {
                    BasicTextField(
                        value = activeTab.fieldValue,
                        onValueChange = { applySmartEdit(it) },
                        textStyle = TextStyle(
                            color = Color(0xFFEAF0FF),
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        cursorBrush = SolidColor(ElectricCyan),
                        visualTransformation = syntaxTransformation,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("editor_code_input")
                    )
                }
            }

            // 5. MOBILE CODING QUICK-KEYS STRIP
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianSurface)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = 5.dp)
                    .testTag("editor_quick_keys_bar")
            ) {
                val quickKeys = listOf(
                    "TAB" to ("  " to 0),
                    "{ }" to ("{}" to 1),
                    "( )" to ("()" to 1),
                    "[ ]" to ("[]" to 1),
                    "< >" to ("<>" to 1),
                    ";" to (";" to 0),
                    "=" to (" = " to 0),
                    "\"" to ("\"\"" to 1),
                    "->" to (" -> " to 0),
                    "/" to ("/" to 0),
                    ":" to (":" to 0),
                    "$" to ("$" to 0)
                )
                quickKeys.forEach { (label, pair) ->
                    Surface(
                        color = ObsidianBackground,
                        shape = RoundedCornerShape(7.dp),
                        border = BorderStroke(1.dp, EditorBorder),
                        modifier = Modifier
                            .height(34.dp)
                            .clickable { insertAtCursor(pair.first, pair.second) }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 10.dp)
                        ) {
                            Text(
                                text = label,
                                color = ElectricCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }
    }
}

private class HolographicSyntaxTransformation(
    private val ext: String,
    private val highlightQuery: String
) : VisualTransformation {

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (raw.isEmpty() || raw.length > 60_000) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val highlighted = buildAnnotatedString {
            append(raw)

            // Keywords (Neural Violet)
            KEYWORD_REGEX.findAll(raw).forEach { m ->
                addStyle(SpanStyle(color = NeuralViolet, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
            }

            // HTML/XML Tags (Electric Cyan)
            if (ext in setOf("html", "htm", "xml", "jsx", "tsx")) {
                TAG_REGEX.findAll(raw).forEach { m ->
                    addStyle(SpanStyle(color = ElectricCyan, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
                }
            }

            // Numbers (Amber)
            NUMBER_REGEX.findAll(raw).forEach { m ->
                addStyle(SpanStyle(color = AmberWarning), m.range.first, m.range.last + 1)
            }

            // Strings (Emerald)
            STRING_REGEX.findAll(raw).forEach { m ->
                addStyle(SpanStyle(color = EmeraldSuccess), m.range.first, m.range.last + 1)
            }

            // Comments (Muted Slate)
            COMMENT_REGEX.findAll(raw).forEach { m ->
                addStyle(SpanStyle(color = Color(0xFF62789B)), m.range.first, m.range.last + 1)
            }

            // Active Find Query Highlight
            if (highlightQuery.isNotBlank()) {
                var pos = raw.indexOf(highlightQuery, startIndex = 0, ignoreCase = true)
                var count = 0
                while (pos >= 0 && count < 300) {
                    addStyle(
                        SpanStyle(background = ElectricCyan.copy(alpha = 0.35f), color = Color.White, fontWeight = FontWeight.Bold),
                        pos,
                        (pos + highlightQuery.length).coerceAtMost(raw.length)
                    )
                    pos = raw.indexOf(highlightQuery, startIndex = pos + highlightQuery.length, ignoreCase = true)
                    count++
                }
            }
        }
        return TransformedText(highlighted, OffsetMapping.Identity)
    }

    companion object {
        private val KEYWORD_REGEX = Regex(
            "\\b(fun|val|var|class|object|interface|data|sealed|enum|return|if|else|when|for|while|import|package|suspend|private|public|override|const|let|function|async|await|export|default|from|def|try|catch|finally|throw|new|true|false|null|void|struct|fn|pub|use|mod|impl)\\b"
        )
        private val TAG_REGEX = Regex("</?[a-zA-Z][a-zA-Z0-9-]*")
        private val NUMBER_REGEX = Regex("\\b\\d+(\\.\\d+)?\\b")
        private val STRING_REGEX = Regex("\"([^\"\\\\]|\\\\.)*\"|'([^'\\\\]|\\\\.)*'|`([^`\\\\]|\\\\.)*`")
        private val COMMENT_REGEX = Regex("//[^\\n]*|#[^\\n]*|/\\*[\\s\\S]*?\\*/")
    }
}
