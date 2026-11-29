package com.example.ui.screens

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.service.AntigravityBrowserBridge
import com.example.service.AntigravityHubService
import com.example.service.AntigravityMiniAppsManager
import com.example.service.AntigravityRuntimeManager
import com.example.service.MiniAppManifest
import com.example.service.PrivateSpaceVault
import com.example.service.VaultCategory
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.PulseRose

private val AvBorder = Color(0xFF233554)
private val AvMuted = Color(0xFF8FA7CC)
private val AvDark = ObsidianBackground

/**
 * Tab 5: Real AntiGem Mini-Apps Catalog & Sandboxed Full-Screen Runner with
 * isolated per-app persistent key-value storage (`window.ArcherMiniApp`).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AntigravityMiniAppsTab(
    onRequestBuildMiniApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<MiniAppManifest>>(emptyList()) }
    var runningApp by remember { mutableStateOf<MiniAppManifest?>(null) }
    var feedback by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = AntigravityMiniAppsManager.ensureSeededAndList(context)
    }

    val activeApp = runningApp
    if (activeApp != null) {
        val webViewRef = remember { mutableStateOf<WebView?>(null) }
        DisposableEffect(activeApp.id) {
            onDispose {
                webViewRef.value?.let { wv ->
                    runCatching {
                        wv.onPause()
                        wv.stopLoading()
                        wv.loadUrl("about:blank")
                        wv.removeJavascriptInterface("ArcherMiniApp")
                        (wv.parent as? android.view.ViewGroup)?.removeView(wv)
                        wv.removeAllViews()
                        wv.destroy()
                    }
                }
                webViewRef.value = null
            }
        }

        Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ObsidianCard)
                    .border(1.dp, EmeraldSuccess.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                IconButton(
                    onClick = { runningApp = null },
                    modifier = Modifier.size(44.dp).testTag("miniapp_runner_back_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Mini-Apps", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("${activeApp.icon}  ${activeApp.name}", color = EmeraldSuccess, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                    Text("Sandboxed Mini-App • Isolated Storage", color = AvMuted, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AvDark)
                    .border(1.dp, AvBorder, RoundedCornerShape(12.dp))
            ) {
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

                            addJavascriptInterface(
                                MiniAppScopedStorageBridge(ctx.applicationContext, activeApp.id),
                                "ArcherMiniApp"
                            )
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val uri = request?.url ?: return true
                                    return !AntigravityBrowserBridge.isAllowedBrowserUri(uri)
                                }
                            }
                            val (ok, html) = AntigravityRuntimeManager.readWorkspaceFile(ctx, activeApp.entryRelativePath)
                            val body = if (ok) html else "<html><body style='background:#050A08;color:#FF5C8A;font-family:monospace;padding:24px;'>Mini-App entry missing.</body></html>"
                            loadDataWithBaseURL(
                                AntigravityHubService.HUB_PREVIEW_BASE_URL + activeApp.entryRelativePath,
                                body,
                                "text/html",
                                "UTF-8",
                                null
                            )
                            webViewRef.value = this
                        }
                    },
                    modifier = Modifier.fillMaxSize().testTag("miniapp_runner_webview")
                )
            }
        }
        return
    }

    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianCard)
                .border(1.dp, AvBorder, RoundedCornerShape(12.dp))
                .padding(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("MINI-APPS LAUNCHER", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                Text("${apps.size} installed • Isolated per-app storage", color = AvMuted, fontSize = 9.8.sp, fontFamily = FontFamily.Monospace)
            }
            Button(
                onClick = onRequestBuildMiniApp,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = Color.Black),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(40.dp).testTag("miniapps_build_ai_btn")
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Build with AI", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold)
            }
        }

        if (feedback.isNotBlank()) {
            Text(feedback, color = EmeraldSuccess, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("miniapps_catalog_list")
        ) {
            items(apps, key = { it.id }) { app ->
                val accent = runCatching { Color(android.graphics.Color.parseColor(app.accentHex)) }.getOrDefault(EmeraldSuccess)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ObsidianCard)
                        .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .clickable { runningApp = app }
                        .padding(12.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(accent.copy(alpha = 0.16f))
                            .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(11.dp))
                    ) {
                        Text(app.icon, color = accent, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.name, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                        Text(app.description, color = AvMuted, fontSize = 10.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Surface(
                        color = accent,
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .height(38.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .clickable { runningApp = app }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp)) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Open", tint = Color.Black, modifier = Modifier.size(16.dp))
                            Text("Open", color = Color.Black, fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    IconButton(
                        onClick = {
                            if (AntigravityMiniAppsManager.deleteMiniApp(context, app.id)) {
                                apps = AntigravityMiniAppsManager.listMiniApps(context)
                                feedback = "Removed '${app.name}'"
                            }
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete Mini-App", tint = PulseRose.copy(alpha = 0.8f), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

private class MiniAppScopedStorageBridge(
    private val appContext: Context,
    private val appId: String
) {
    @JavascriptInterface
    fun getItem(key: String): String = AntigravityMiniAppsManager.kvGet(appContext, appId, key)

    @JavascriptInterface
    fun setItem(key: String, value: String): Boolean = AntigravityMiniAppsManager.kvSet(appContext, appId, key, value)
}

/**
 * Tab 6: AES-256-GCM Encrypted Private Space Vault (locked by Master PIN,
 * strictly isolated outside workspace so AI agents & MCP tools can NEVER read it).
 */
@Composable
fun AntigravityPrivateSpaceTab(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isInitialized by PrivateSpaceVault.isInitialized.collectAsState()
    val isUnlocked by PrivateSpaceVault.isUnlocked.collectAsState()
    val entries by PrivateSpaceVault.entries.collectAsState()

    var pinInput by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf("") }
    var showAddForm by remember { mutableStateOf(false) }
    var showRestoreForm by remember { mutableStateOf(false) }
    var restorePayload by remember { mutableStateOf("") }

    var newTitle by remember { mutableStateOf("") }
    var newCategory by remember { mutableStateOf(VaultCategory.API_KEY) }
    var newSecret by remember { mutableStateOf("") }
    var newNotes by remember { mutableStateOf("") }
    var revealedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(Unit) {
        PrivateSpaceVault.refreshState(context)
    }

    if (!isUnlocked) {
        // LOCKED / SETUP PRIVATE SPACE SCREEN
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(ObsidianCard)
                .border(1.dp, AmberWarning.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .padding(18.dp)
        ) {
            Spacer(modifier = Modifier.height(10.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(58.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(AmberWarning.copy(alpha = 0.16f))
                    .border(1.5.dp, AmberWarning, RoundedCornerShape(16.dp))
            ) {
                Icon(Icons.Default.Shield, contentDescription = "Private Space", tint = AmberWarning, modifier = Modifier.size(30.dp))
            }
            Text(
                text = if (isInitialized) "PRIVATE SPACE LOCKED" else "CREATE PRIVATE SPACE VAULT",
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "Encrypted with AES-256-GCM + PBKDF2-SHA256.\nStored completely outside the AI workspace — AI agents, Terminal, and MCP tools can NEVER read this vault.",
                color = AvMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontFamily = FontFamily.Monospace
            )

            OutlinedTextField(
                value = pinInput,
                onValueChange = { pinInput = it },
                placeholder = { Text(if (isInitialized) "Enter Master PIN / Passphrase" else "Create Master PIN (min 4 chars)", color = AvMuted, fontSize = 11.5.sp) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AmberWarning,
                    unfocusedBorderColor = AvBorder,
                    focusedContainerColor = AvDark,
                    unfocusedContainerColor = AvDark
                ),
                modifier = Modifier.fillMaxWidth().testTag("vault_pin_input")
            )

            Button(
                onClick = {
                    val (ok, msg) = if (isInitialized) {
                        PrivateSpaceVault.unlock(context, pinInput)
                    } else {
                        PrivateSpaceVault.setupVault(context, pinInput)
                    }
                    statusMsg = msg
                    if (ok) pinInput = ""
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("vault_unlock_btn")
            ) {
                Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isInitialized) "Unlock Vault" else "Create Encrypted Vault", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
            }

            OutlinedButton(
                onClick = { showRestoreForm = !showRestoreForm },
                border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth().height(44.dp)
            ) {
                Icon(Icons.Default.Restore, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Restore Encrypted Backup", color = ElectricCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }

            if (showRestoreForm) {
                OutlinedTextField(
                    value = restorePayload,
                    onValueChange = { restorePayload = it },
                    placeholder = { Text("Paste encrypted backup JSON...", color = AvMuted, fontSize = 10.5.sp) },
                    maxLines = 3,
                    textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = ElectricCyan, unfocusedBorderColor = AvBorder),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val (ok, msg) = PrivateSpaceVault.importEncryptedBackup(context, restorePayload)
                        statusMsg = msg
                        if (ok) {
                            restorePayload = ""
                            showRestoreForm = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Text("Import Encrypted Backup", fontWeight = FontWeight.ExtraBold)
                }
            }

            if (statusMsg.isNotBlank()) {
                Text(statusMsg, color = AmberWarning, fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            }
        }
        return
    }

    // UNLOCKED PRIVATE SPACE VAULT
    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(11.dp))
                .background(ObsidianCard)
                .border(1.dp, EmeraldSuccess.copy(alpha = 0.5f), RoundedCornerShape(11.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("🔓 PRIVATE SPACE UNLOCKED", color = EmeraldSuccess, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                Text("${entries.size} AES-256-GCM encrypted secret(s) • AI-isolated", color = AvMuted, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                IconButton(
                    onClick = {
                        val backup = PrivateSpaceVault.exportEncryptedBackup(context)
                        if (backup != null) {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Archer Encrypted Vault Backup", backup))
                            statusMsg = "Encrypted backup copied (ciphertext only)"
                        }
                    },
                    modifier = Modifier.size(40.dp).testTag("vault_backup_btn")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy Encrypted Backup", tint = ElectricCyan, modifier = Modifier.size(18.dp))
                }
                Button(
                    onClick = {
                        PrivateSpaceVault.lock()
                        revealedIds = emptySet()
                        statusMsg = "Vault locked."
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PulseRose, contentColor = Color.Black),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(38.dp).testTag("vault_lock_btn")
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(3.dp))
                    Text("Lock", fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }

        Button(
            onClick = { showAddForm = !showAddForm },
            colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
            modifier = Modifier.fillMaxWidth().height(44.dp).testTag("vault_add_secret_toggle_btn")
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(5.dp))
            Text(if (showAddForm) "Cancel New Secret" else "Add Encrypted Secret", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
        }

        if (showAddForm) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(11.dp))
                    .background(ObsidianCard)
                    .border(1.dp, EmeraldSuccess.copy(alpha = 0.5f), RoundedCornerShape(11.dp))
                    .padding(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    VaultCategory.entries.forEach { cat ->
                        val sel = cat == newCategory
                        Surface(
                            color = if (sel) ElectricCyan.copy(alpha = 0.22f) else AvDark,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (sel) ElectricCyan else AvBorder),
                            modifier = Modifier.height(32.dp).clip(RoundedCornerShape(8.dp)).clickable { newCategory = cat }
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                                Text(cat.label, color = if (sel) ElectricCyan else AvMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = newTitle,
                    onValueChange = { newTitle = it },
                    placeholder = { Text("Title (e.g. GitHub Token / OpenAI Key)", color = AvMuted, fontSize = 11.sp) },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = EmeraldSuccess, unfocusedBorderColor = AvBorder),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newSecret,
                    onValueChange = { newSecret = it },
                    placeholder = { Text("Secret value / password / 2FA code", color = AvMuted, fontSize = 11.sp) },
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = EmeraldSuccess, unfocusedBorderColor = AvBorder),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (PrivateSpaceVault.addEntry(context, newTitle, newCategory, newSecret, newNotes)) {
                            newTitle = ""
                            newSecret = ""
                            newNotes = ""
                            showAddForm = false
                            statusMsg = "Secret encrypted & saved."
                        } else {
                            statusMsg = "Title and secret value are required."
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().height(44.dp).testTag("vault_save_secret_btn")
                ) {
                    Text("Encrypt & Save", fontWeight = FontWeight.ExtraBold)
                }
            }
        }

        if (statusMsg.isNotBlank()) {
            Text("✓ $statusMsg", color = ElectricCyan, fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.fillMaxWidth().weight(1f).testTag("vault_entries_list")
        ) {
            if (entries.isEmpty()) {
                item {
                    Text(
                        text = "Your encrypted vault is empty. Store API keys, passwords, 2FA backup codes, or private notes safely here.",
                        color = AvMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            items(entries, key = { it.id }) { item ->
                val revealed = item.id in revealedIds
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(ObsidianCard)
                        .border(1.dp, AvBorder, RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, fontFamily = FontFamily.Monospace)
                            Text(item.category.label, color = AmberWarning, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                        }
                        Row {
                            IconButton(
                                onClick = {
                                    revealedIds = if (revealed) revealedIds - item.id else revealedIds + item.id
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(if (revealed) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = "Reveal", tint = ElectricCyan, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText(item.title, item.value))
                                    statusMsg = "Copied '${item.title}'"
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = EmeraldSuccess, modifier = Modifier.size(17.dp))
                            }
                            IconButton(
                                onClick = {
                                    PrivateSpaceVault.deleteEntry(context, item.id)
                                    statusMsg = "Deleted '${item.title}'"
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = PulseRose, modifier = Modifier.size(17.dp))
                            }
                        }
                    }
                    Text(
                        text = if (revealed) item.value else "•".repeat(item.value.length.coerceIn(8, 22)),
                        color = if (revealed) EmeraldSuccess else AvMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}
