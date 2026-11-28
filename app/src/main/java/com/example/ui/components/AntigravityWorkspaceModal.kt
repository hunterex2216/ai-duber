package com.example.ui.components

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.service.AntigravityHubEngine
import com.example.service.HybridAdbBridgeEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AntigravityWorkspaceModal(
    onDismiss: () -> Unit,
    onAskAgent: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hubState by AntigravityHubEngine.state.collectAsState()
    val adbState by HybridAdbBridgeEngine.state.collectAsState()

    val workspaceRoot = remember {
        File(context.filesDir, "antigravity_workspace").apply {
            if (!exists()) mkdirs()
            val indexFile = File(this, "index.html")
            if (!indexFile.exists()) {
                indexFile.writeText(
                    """
                    <!DOCTYPE html>
                    <html>
                    <head>
                      <meta name="viewport" content="width=device-width, initial-scale=1.0">
                      <style>
                        body { background: #050912; color: #00E5FF; font-family: monospace; padding: 24px; }
                        .card { border: 1px solid #00E5FF55; border-radius: 12px; padding: 16px; background: #0B1324; }
                      </style>
                    </head>
                    <body>
                      <div class="card">
                        <h2>⚡ Archer Antigravity Workspace</h2>
                        <p>Edit files or ask the AI Agent to build anything live.</p>
                      </div>
                    </body>
                    </html>
                    """.trimIndent()
                )
            }
        }
    }

    var activeTab by remember { mutableStateOf("FILES") } // FILES, EDITOR, PREVIEW, HUB_ADB
    var filesList by remember { mutableStateOf<List<File>>(emptyList()) }
    var selectedFile by remember { mutableStateOf<File?>(null) }
    var editorText by remember { mutableStateOf("") }
    var newFileName by remember { mutableStateOf("") }
    var statusBanner by remember { mutableStateOf("Workspace প্রস্তুত") }

    var hubUrlDraft by remember(hubState.hubUrl) { mutableStateOf(hubState.hubUrl) }
    var adbTargetDraft by remember { mutableStateOf("127.0.0.1:5555") }
    var adbCmdDraft by remember { mutableStateOf("getprop ro.product.model") }
    var adbOutput by remember { mutableStateOf("") }

    fun refreshFiles() {
        val list = workspaceRoot.listFiles()?.sortedBy { it.name }.orEmpty()
        filesList = list
        if (selectedFile == null && list.isNotEmpty()) {
            val first = list.first()
            selectedFile = first
            editorText = runCatching { first.readText() }.getOrDefault("")
        }
    }

    LaunchedEffect(Unit) {
        refreshFiles()
        AntigravityHubEngine.init(context)
        HybridAdbBridgeEngine.refreshBridgeStatus(context)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF2050912))
            .padding(10.dp)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF0B1324),
            border = BorderStroke(1.dp, Color(0xFF00E5FF).copy(alpha = 0.5f))
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "⚡ ANTIGRAVITY WORKSPACE IDE",
                            color = Color(0xFF00E5FF),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = statusBanner,
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("✕ বন্ধ", color = Color(0xFFF87171), fontWeight = FontWeight.Bold)
                    }
                }

                // Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "FILES" to "📁 Files",
                        "EDITOR" to "📝 Editor",
                        "PREVIEW" to "🌐 Preview",
                        "CHECKPOINTS" to "🕒 History",
                        "HUB_ADB" to "🔌 Hub & ADB"
                    ).forEach { (id, label) ->
                        val selected = activeTab == id
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (selected) Color(0xFF00E5FF) else Color(0xFF101C33),
                            border = BorderStroke(1.dp, if (selected) Color(0xFF00E5FF) else Color(0xFF334155)),
                            modifier = Modifier.clickable { activeTab = id }
                        ) {
                            Text(
                                text = label,
                                color = if (selected) Color(0xFF050912) else Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                // Content
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeTab) {
                        "FILES" -> {
                            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = newFileName,
                                        onValueChange = { newFileName = it },
                                        singleLine = true,
                                        placeholder = { Text("new_file.html / .kt", color = Color(0xFF64748B), fontSize = 12.sp) },
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White,
                                            focusedBorderColor = Color(0xFF00E5FF),
                                            unfocusedBorderColor = Color(0xFF334155)
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = {
                                            val name = newFileName.trim()
                                            if (name.isNotBlank()) {
                                                val f = File(workspaceRoot, name)
                                                f.parentFile?.mkdirs()
                                                if (!f.exists()) f.writeText("")
                                                newFileName = ""
                                                selectedFile = f
                                                editorText = ""
                                                refreshFiles()
                                                activeTab = "EDITOR"
                                                statusBanner = "তৈরি হয়েছে: $name"
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF), contentColor = Color(0xFF050912))
                                    ) {
                                        Text("+ Create", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }

                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(filesList) { file ->
                                        val isSel = selectedFile?.absolutePath == file.absolutePath
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedFile = file
                                                    editorText = runCatching { file.readText() }.getOrDefault("")
                                                    activeTab = "EDITOR"
                                                },
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isSel) Color(0xFF172554) else Color(0xFF101C33),
                                            border = BorderStroke(1.dp, if (isSel) Color(0xFF00E5FF) else Color(0xFF1E293B))
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(12.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "📄 ${file.name}",
                                                    color = Color.White,
                                                    fontSize = 13.sp,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                                Text(
                                                    text = "${file.length()} B",
                                                    color = Color(0xFF94A3B8),
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        "EDITOR" -> {
                            Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = selectedFile?.name ?: "No file selected",
                                        color = Color(0xFF38BDF8),
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Button(
                                            onClick = {
                                                selectedFile?.let {
                                                    it.writeText(editorText)
                                                    statusBanner = "✅ সেভ হয়েছে: ${it.name}"
                                                    refreshFiles()
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color(0xFF050912))
                                        ) {
                                            Text("Save", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                val f = selectedFile?.name ?: "index.html"
                                                onAskAgent("Workspace ফাইল $f আপডেট বা ইম্প্রুভ করে দাও।")
                                                onDismiss()
                                            },
                                            border = BorderStroke(1.dp, Color(0xFF00E5FF))
                                        ) {
                                            Text("Ask AI", color = Color(0xFF00E5FF), fontSize = 12.sp)
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = editorText,
                                    onValueChange = { editorText = it },
                                    textStyle = TextStyle(
                                        color = Color(0xFFE2E8F0),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp
                                    ),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = Color(0xFF00E5FF),
                                        unfocusedBorderColor = Color(0xFF334155)
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                )
                            }
                        }

                        "PREVIEW" -> {
                            val htmlContent = remember(selectedFile, editorText, filesList) {
                                val htmlFile = filesList.firstOrNull { it.name.endsWith(".html", ignoreCase = true) }
                                if (selectedFile?.name?.endsWith(".html", ignoreCase = true) == true) {
                                    editorText
                                } else {
                                    runCatching { htmlFile?.readText() }.getOrNull() ?: "<h3>No index.html found in workspace</h3>"
                                }
                            }
                            AndroidView(
                                factory = { ctx ->
                                    WebView(ctx).apply {
                                        setBackgroundColor(android.graphics.Color.parseColor("#050912"))
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        webViewClient = WebViewClient()
                                        tag = htmlContent
                                        loadDataWithBaseURL("https://localhost/", htmlContent, "text/html", "UTF-8", null)
                                    }
                                },
                                update = { webView ->
                                    if (webView.tag != htmlContent) {
                                        webView.tag = htmlContent
                                        webView.loadDataWithBaseURL("https://localhost/", htmlContent, "text/html", "UTF-8", null)
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }

                        "CHECKPOINTS" -> {
                            val checkpoints = remember(filesList, statusBanner) {
                                com.example.service.AntigravityFileAgent.listCheckpoints(context)
                            }
                            if (checkpoints.isEmpty()) {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "এখনো কোনো ফাইল চেকপয়েন্ট তৈরি হয়নি।",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 12.sp
                                    )
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    items(checkpoints) { cp ->
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = Color(0xFF101C33),
                                            border = BorderStroke(1.dp, Color(0xFF334155)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(10.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(cp.fileName, color = Color.White, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                                                    Text(cp.timestampLabel, color = Color(0xFF94A3B8), fontSize = 10.sp)
                                                }
                                                Button(
                                                    onClick = {
                                                        val msg = com.example.service.AntigravityFileAgent.restoreCheckpoint(context, cp.id)
                                                        statusBanner = msg
                                                        refreshFiles()
                                                        selectedFile?.let { editorText = runCatching { it.readText() }.getOrDefault("") }
                                                    },
                                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF), contentColor = Color(0xFF050912))
                                                ) {
                                                    Text("Restore", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        "HUB_ADB" -> {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // Antigravity Hub Section
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF101C33),
                                    border = BorderStroke(1.dp, Color(0xFF334155)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "🚀 Antigravity Hub & Login",
                                            color = Color(0xFF00E5FF),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = hubState.statusBn,
                                            color = Color(0xFFCBD5E1),
                                            fontSize = 11.sp
                                        )
                                        OutlinedTextField(
                                            value = hubUrlDraft,
                                            onValueChange = { hubUrlDraft = it },
                                            singleLine = true,
                                            label = { Text("Hub URL", fontSize = 11.sp) },
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = Color.White,
                                                unfocusedTextColor = Color.White,
                                                focusedBorderColor = Color(0xFF00E5FF),
                                                unfocusedBorderColor = Color(0xFF334155)
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = {
                                                    AntigravityHubEngine.setHubUrl(context, hubUrlDraft)
                                                    scope.launch { AntigravityHubEngine.checkHubHealthAndAuth(context) }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF), contentColor = Color(0xFF050912)),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Connect Hub", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    scope.launch { AntigravityHubEngine.triggerHubLogin(context, "google") }
                                                },
                                                border = BorderStroke(1.dp, Color(0xFF38BDF8)),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Google Login", color = Color(0xFF38BDF8), fontSize = 12.sp)
                                            }
                                        }
                                    }
                                }

                                // Wireless ADB Section
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFF101C33),
                                    border = BorderStroke(1.dp, Color(0xFF334155)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "🔌 Wireless ADB & Shell",
                                            color = Color(0xFF4ADE80),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = adbState.statusBn,
                                            color = Color(0xFFCBD5E1),
                                            fontSize = 11.sp
                                        )
                                        OutlinedTextField(
                                            value = adbTargetDraft,
                                            onValueChange = { adbTargetDraft = it },
                                            singleLine = true,
                                            label = { Text("IP:Port (e.g. 127.0.0.1:5555)", fontSize = 11.sp) },
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = Color.White,
                                                unfocusedTextColor = Color.White,
                                                focusedBorderColor = Color(0xFF4ADE80),
                                                unfocusedBorderColor = Color(0xFF334155)
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(
                                                onClick = {
                                                    scope.launch {
                                                        val parts = adbTargetDraft.trim().split(":")
                                                        val host = parts.getOrNull(0).orEmpty()
                                                        val port = parts.getOrNull(1)?.toIntOrNull() ?: 5555
                                                        HybridAdbBridgeEngine.saveLastWirelessTarget(context, host, port)
                                                        val (_, msg) = HybridAdbBridgeEngine.connectWirelessAdb(context, adbTargetDraft.trim())
                                                        adbOutput = msg
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color(0xFF050912)),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text("Connect ADB", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    runCatching {
                                                        val i = android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                                                        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        context.startActivity(i)
                                                    }
                                                },
                                                border = BorderStroke(1.dp, Color(0xFF4ADE80))
                                            ) {
                                                Text("Wireless Debug", color = Color(0xFF4ADE80), fontSize = 11.sp)
                                            }
                                        }
                                        OutlinedTextField(
                                            value = adbCmdDraft,
                                            onValueChange = { adbCmdDraft = it },
                                            singleLine = true,
                                            label = { Text("ADB / Shell Command", fontSize = 11.sp) },
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = Color.White,
                                                unfocusedTextColor = Color.White,
                                                focusedBorderColor = Color(0xFF38BDF8),
                                                unfocusedBorderColor = Color(0xFF334155)
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        Button(
                                            onClick = {
                                                scope.launch {
                                                    val (_, out) = withContext(Dispatchers.IO) {
                                                        HybridAdbBridgeEngine.handleCliCommand(context, listOf("shell", adbCmdDraft))
                                                    }
                                                    adbOutput = out.ifBlank { "(no output)" }
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF050912)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Run Command", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                        if (adbOutput.isNotBlank()) {
                                            Text(
                                                text = adbOutput,
                                                color = Color(0xFF94A3B8),
                                                fontSize = 11.sp,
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
        }
    }
}
