package com.example.ui.screens

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.service.AntigravityHubService
import com.example.service.AntigravityRuntimeManager
import com.example.service.WorkspaceFileEntry
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianCard
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

private val TabBorder = Color(0xFF143122)
private val TabMuted = Color(0xFF7FA392)
private val TabSurfaceDark = Color(0xFF030805)

/**
 * Tab 2 of [AntigravityWorkspaceSheet]: File Explorer & Monospace Code Editor
 * scoped strictly to `filesDir/linux_root/workspace`.
 */
@Composable
fun AntigravityFilesAndCodeTab(
    files: List<WorkspaceFileEntry>,
    selectedFilePath: String,
    fileContent: String,
    isDirty: Boolean,
    statusMessage: String,
    onRefresh: () -> Unit,
    onSelectFile: (String) -> Unit,
    onBackToList: () -> Unit,
    onContentChange: (String) -> Unit,
    onSaveFile: () -> Unit,
    onCreateNewFile: (String) -> Unit,
    onOpenInPreview: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showCreateBar by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (selectedFilePath.isBlank()) {
            // FILE LIST TOOLBAR
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ObsidianCard)
                    .border(1.dp, TabBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SANDBOX WORKSPACE",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "${files.size} file(s) • linux_root/workspace",
                        color = TabMuted,
                        fontSize = 9.8.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("workspace_files_refresh_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Workspace Files",
                            tint = ElectricCyan,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    Button(
                        onClick = { showCreateBar = !showCreateBar },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = EmeraldSuccess,
                            contentColor = Color.Black
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(44.dp)
                            .testTag("workspace_new_file_btn")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("New File", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            // INLINE CREATE FILE BAR
            if (showCreateBar) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ObsidianCard)
                        .border(1.dp, EmeraldSuccess.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newFileName,
                        onValueChange = { newFileName = it },
                        placeholder = {
                            Text(
                                "e.g. index.html or app.js",
                                color = TabMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = Color.White,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldSuccess,
                            unfocusedBorderColor = TabBorder,
                            focusedContainerColor = TabSurfaceDark,
                            unfocusedContainerColor = TabSurfaceDark,
                            cursorColor = EmeraldSuccess
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("workspace_new_file_input")
                    )
                    Button(
                        onClick = {
                            val clean = newFileName.trim()
                            if (clean.isNotBlank()) {
                                onCreateNewFile(clean)
                                newFileName = ""
                                showCreateBar = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = Color.Black
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("workspace_create_file_confirm_btn")
                    ) {
                        Text("Create", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }

            if (statusMessage.isNotBlank()) {
                Text(
                    text = statusMessage,
                    color = ElectricCyan,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }

            // WORKSPACE FILE LIST
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(TabSurfaceDark)
                    .border(1.dp, TabBorder, RoundedCornerShape(12.dp))
            ) {
                if (files.isEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(20.dp)
                    ) {
                        Text(
                            text = "No files in workspace yet.\nAsk Antigravity in Console to build an HTML app, or create a file right here.",
                            color = TabMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 18.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        OutlinedButton(
                            onClick = { onCreateNewFile("index.html") },
                            border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("workspace_create_starter_html_btn")
                        ) {
                            Icon(Icons.Default.Language, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Create Starter index.html", color = EmeraldSuccess, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("workspace_files_list")
                    ) {
                        items(files, key = { it.relativePath }) { entry ->
                            val isHtml = entry.relativePath.lowercase(Locale.ROOT).let {
                                it.endsWith(".html") || it.endsWith(".htm")
                            }
                            val isCode = entry.relativePath.lowercase(Locale.ROOT).let {
                                it.endsWith(".js") || it.endsWith(".css") || it.endsWith(".json") || it.endsWith(".kt") || it.endsWith(".py")
                            }
                            val accent = when {
                                isHtml -> EmeraldSuccess
                                isCode -> ElectricCyan
                                else -> TabMuted
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ObsidianCard)
                                    .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                    .clickable { onSelectFile(entry.relativePath) }
                                    .padding(horizontal = 10.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        isHtml -> Icons.Default.Language
                                        isCode -> Icons.Default.Code
                                        else -> Icons.Default.Description
                                    },
                                    contentDescription = entry.relativePath,
                                    tint = accent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.relativePath,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = formatByteSize(entry.sizeBytes),
                                        color = TabMuted,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                if (isHtml) {
                                    Surface(
                                        color = EmeraldSuccess.copy(alpha = 0.18f),
                                        shape = RoundedCornerShape(8.dp),
                                        border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.6f)),
                                        modifier = Modifier
                                            .height(36.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onOpenInPreview(entry.relativePath) }
                                    ) {
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier.padding(horizontal = 10.dp)
                                        ) {
                                            Text(
                                                text = "Preview",
                                                color = EmeraldSuccess,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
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
        } else {
            // CODE EDITOR TOOLBAR
            val isHtmlFile = selectedFilePath.lowercase(Locale.ROOT).let {
                it.endsWith(".html") || it.endsWith(".htm")
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ObsidianCard)
                    .border(1.dp, TabBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconButton(
                    onClick = onBackToList,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("workspace_editor_back_btn")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Workspace Files",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = selectedFilePath + if (isDirty) " *" else "",
                        color = if (isDirty) AmberWarning else Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${fileContent.length} chars",
                        color = TabMuted,
                        fontSize = 9.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }

                if (isHtmlFile) {
                    OutlinedButton(
                        onClick = { onOpenInPreview(selectedFilePath) },
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .height(44.dp)
                            .testTag("workspace_editor_preview_btn")
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Preview", color = ElectricCyan, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Button(
                    onClick = onSaveFile,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldSuccess,
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(44.dp)
                        .testTag("workspace_save_file_btn")
                ) {
                    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Save", fontSize = 10.8.sp, fontWeight = FontWeight.ExtraBold)
                }
            }

            if (statusMessage.isNotBlank()) {
                Text(
                    text = statusMessage,
                    color = EmeraldSuccess,
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
            }

            // MONOSPACE CODE EDITOR
            OutlinedTextField(
                value = fileContent,
                onValueChange = onContentChange,
                textStyle = TextStyle(
                    color = Color(0xFFD6F5E3),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.8.sp,
                    lineHeight = 17.sp
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = EmeraldSuccess,
                    unfocusedBorderColor = TabBorder,
                    focusedContainerColor = TabSurfaceDark,
                    unfocusedContainerColor = TabSurfaceDark,
                    cursorColor = EmeraldSuccess
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("workspace_code_editor_input")
            )
        }
    }
}

/**
 * Tab 3 of [AntigravityWorkspaceSheet]: Sandboxed Live HTML / Web App Preview served via
 * `http://127.0.0.1:1235/preview/` (fetch-safe same-origin loopback) with offline fallback.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AntigravityPreviewTab(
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
    var pickerExpanded by remember { mutableStateOf(false) }
    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    val activeHtml = remember(htmlFiles, selectedHtmlPath) {
        when {
            selectedHtmlPath.isNotBlank() && selectedHtmlPath in htmlFiles -> selectedHtmlPath
            htmlFiles.isNotEmpty() -> htmlFiles.first()
            else -> ""
        }
    }
    val useLoopbackHub = isHubRunning && !isExternalMode

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            webViewRef.value = null
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // TOP PREVIEW TOOLBAR
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianCard)
                .border(1.dp, TabBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Surface(
                    color = TabSurfaceDark,
                    shape = RoundedCornerShape(9.dp),
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable(enabled = htmlFiles.isNotEmpty()) { pickerExpanded = true }
                        .testTag("workspace_preview_file_picker")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = null,
                                tint = EmeraldSuccess,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = activeHtml.ifBlank { "No HTML files in workspace" },
                                color = if (activeHtml.isNotBlank()) Color.White else TabMuted,
                                fontSize = 11.2.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.ArrowDropDown,
                            contentDescription = "Select HTML File",
                            tint = TabMuted
                        )
                    }
                }

                DropdownMenu(
                    expanded = pickerExpanded,
                    onDismissRequest = { pickerExpanded = false },
                    modifier = Modifier.background(ObsidianCard)
                ) {
                    htmlFiles.forEach { file ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = file,
                                    color = if (file == activeHtml) EmeraldSuccess else Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            },
                            onClick = {
                                pickerExpanded = false
                                onSelectHtml(file)
                            }
                        )
                    }
                }
            }

            IconButton(
                onClick = onRefresh,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("workspace_preview_refresh_btn")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Reload Preview",
                    tint = ElectricCyan,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // LOOPBACK SERVER STATUS BAR
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .background(TabSurfaceDark)
                .border(1.dp, TabBorder, RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (useLoopbackHub && activeHtml.isNotBlank()) {
                    "🔒 ${AntigravityHubService.HUB_PREVIEW_BASE_URL}$activeHtml"
                } else if (activeHtml.isNotBlank()) {
                    "⚡ Inline sandbox preview (Start Built-in Hub for live fetch)"
                } else {
                    "🔒 Sandboxed Loopback Preview (127.0.0.1:1235/preview/)"
                },
                color = if (useLoopbackHub) EmeraldSuccess else AmberWarning,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (!useLoopbackHub) {
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    color = EmeraldSuccess.copy(alpha = 0.2f),
                    shape = RoundedCornerShape(7.dp),
                    border = BorderStroke(1.dp, EmeraldSuccess.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .height(32.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .clickable(onClick = onStartHub)
                        .testTag("workspace_preview_start_hub_btn")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = EmeraldSuccess, modifier = Modifier.size(14.dp))
                        Text("Start Hub", color = EmeraldSuccess, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }

        // SANDBOXED WEBVIEW OR EMPTY STATE
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(TabSurfaceDark)
                .border(1.dp, EmeraldSuccess.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
        ) {
            if (activeHtml.isBlank()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(20.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Language,
                        contentDescription = null,
                        tint = TabMuted,
                        modifier = Modifier.size(34.dp)
                    )
                    Text(
                        text = "No HTML app ready to preview yet.\n\nTry sending a prompt in Console such as:\n\"Build a dark neon scientific calculator in index.html\"",
                        color = TabMuted,
                        fontSize = 11.5.sp,
                        lineHeight = 18.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            } else {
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
                            settings.builtInZoomControls = false
                            settings.displayZoomControls = false

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val uri = request?.url ?: return true
                                    return !isAllowedPreviewUri(uri)
                                }
                            }
                            webViewRef.value = this
                        }
                    },
                    update = { webView ->
                        if (webView.tag != loadSignature) {
                            webView.tag = loadSignature
                            if (useLoopbackHub) {
                                val safeEncodedPath = activeHtml
                                    .split('/')
                                    .filter { it.isNotBlank() }
                                    .joinToString("/") { seg ->
                                        URLEncoder.encode(seg, StandardCharsets.UTF_8.name()).replace("+", "%20")
                                    }
                                webView.loadUrl(AntigravityHubService.HUB_PREVIEW_BASE_URL + safeEncodedPath)
                            } else {
                                val (ok, contentOrErr) = AntigravityRuntimeManager.readWorkspaceFile(context, activeHtml)
                                val htmlText = if (ok) {
                                    contentOrErr
                                } else {
                                    "<html><body style='background:#050A08;color:#7FA392;font-family:monospace;padding:24px;'>Unable to read $activeHtml</body></html>"
                                }
                                webView.loadDataWithBaseURL(
                                    AntigravityHubService.HUB_PREVIEW_BASE_URL,
                                    htmlText,
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("workspace_preview_webview")
                )
            }
        }
    }
}

private fun isAllowedPreviewUri(uri: Uri): Boolean {
    val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
    val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
    val path = uri.path.orEmpty()
    return when {
        scheme == "http" && host == "127.0.0.1" && uri.port == AntigravityHubService.HUB_PORT &&
            (path == "/preview" || path.startsWith("/preview/")) -> true
        scheme == "https" && host.isNotBlank() -> true
        else -> false
    }
}

private fun formatByteSize(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
    }
}
