package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.material3.LinearProgressIndicator
import com.example.service.AntigravityAccount
import com.example.service.AntigravityAiProvider
import com.example.service.AntigravityAuthManager
import com.example.service.AntigravityHubService
import com.example.service.AntigravityProviderRouter
import com.example.service.AntigravityQuotaTracker
import com.example.service.ProviderQuotaSnapshot
import com.example.service.QuotaHealthState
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

private val AuthBorder = Color(0xFF233554)
private val AuthMuted = Color(0xFF8FA7CC)
private val AuthConsoleBg = ObsidianBackground

/**
 * Direct In-App Google Account & Antigravity OAuth2 Login Tab:
 * - 1-Tap Native Android Google Sign-In (`Identity.getAuthorizationClient`)
 * - Real Browser OAuth2 PKCE (S256) via loopback `http://127.0.0.1:1235/oauth/callback`
 * - Official `agy auth login` OAuth Bearer Token verification & CLI sync
 * - Multi-Account Switcher, Live Connection Test, and Sign Out (`/logout`)
 */
@Composable
fun AntigravityAccountTab(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authState by AntigravityAuthManager.state.collectAsState()
    val providerState by AntigravityProviderRouter.state.collectAsState()
    val quotaMap by AntigravityQuotaTracker.state.collectAsState()

    var pkceExpanded by remember { mutableStateOf(false) }
    var tokenImportExpanded by remember { mutableStateOf(false) }
    var multiProviderExpanded by remember { mutableStateOf(true) }
    var claudeKeyInput by remember { mutableStateOf("") }
    var openAiKeyInput by remember { mutableStateOf("") }
    var openRouterKeyInput by remember { mutableStateOf("") }
    var providerTestMsg by remember { mutableStateOf("") }
    var oauthClientIdInput by remember(authState.customOAuthClientId) {
        mutableStateOf(authState.customOAuthClientId)
    }
    var rawTokenInput by remember { mutableStateOf("") }
    var liveTestResult by remember { mutableStateOf("") }
    var isTestingLive by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        AntigravityProviderRouter.initialize(context)
        AntigravityQuotaTracker.initialize(context)
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg.isNotBlank()) {
            delay(2800L)
            toastMsg = ""
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. ACTIVE GOOGLE / ANTIGRAVITY ACCOUNT CARD
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianCard)
                .border(
                    1.dp,
                    if (authState.isSignedIn) EmeraldSuccess.copy(alpha = 0.6f) else AuthBorder,
                    RoundedCornerShape(12.dp)
                )
                .padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (authState.isSignedIn) EmeraldSuccess.copy(alpha = 0.16f)
                            else ElectricCyan.copy(alpha = 0.14f)
                        )
                        .border(
                            1.dp,
                            if (authState.isSignedIn) EmeraldSuccess else ElectricCyan.copy(alpha = 0.5f),
                            CircleShape
                        )
                ) {
                    Icon(
                        imageVector = if (authState.isSignedIn) Icons.Default.VerifiedUser else Icons.Default.AccountCircle,
                        contentDescription = "Google Account",
                        tint = if (authState.isSignedIn) EmeraldSuccess else ElectricCyan,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = authState.activeAccount?.displayName ?: "Antigravity Google Account",
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = authState.activeAccount?.email ?: "Not signed in yet",
                        color = if (authState.isSignedIn) EmeraldSuccess else AuthMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (authState.activeAccount != null) {
                        val acc = authState.activeAccount!!
                        val methodLabel = when (acc.authMethod) {
                            "GOOGLE_PLAY_OAUTH" -> "Android Google OAuth"
                            "BROWSER_PKCE" -> "Browser OAuth2 PKCE"
                            "AGY_TOKEN" -> "agy CLI OAuth Sync"
                            else -> acc.authMethod
                        }
                        val scopeLabel = if (acc.hasGeminiScope) "Gemini Scope ✓" else "Profile Scope"
                        Text(
                            text = "$methodLabel • $scopeLabel",
                            color = ElectricCyan,
                            fontSize = 9.8.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            // Status / Error Banner
            if (authState.errorMessage.isNotBlank()) {
                Text(
                    text = authState.errorMessage,
                    color = PulseRose,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(PulseRose.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 7.dp)
                )
            } else if (authState.statusMessage.isNotBlank()) {
                Text(
                    text = authState.statusMessage,
                    color = AuthMuted,
                    fontSize = 10.8.sp,
                    fontFamily = FontFamily.Monospace
                )
            }

            if (toastMsg.isNotBlank()) {
                Text(
                    text = toastMsg,
                    color = EmeraldSuccess,
                    fontSize = 10.8.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            // Primary 1-Tap Sign In with Google Button
            Button(
                onClick = { AntigravityAuthManager.startGoogleSignIn(context, includeGeminiCloudScope = true) },
                enabled = !authState.isSigningIn,
                colors = ButtonDefaults.buttonColors(
                    containerColor = EmeraldSuccess,
                    contentColor = Color.Black
                ),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(vertical = 12.dp, horizontal = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("antigravity_google_signin_btn")
            ) {
                if (authState.isSigningIn) {
                    CircularProgressIndicator(
                        color = Color.Black,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Connecting to Google...",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.5.sp
                    )
                } else {
                    Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (authState.isSignedIn) "Add / Re-Authorize Google Account" else "Sign in with Google",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.5.sp
                    )
                }
            }

            if (authState.isSignedIn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            if (!isTestingLive) {
                                isTestingLive = true
                                liveTestResult = "Testing live Google & Gemini OAuth connection..."
                                scope.launch {
                                    liveTestResult = AntigravityAuthManager.testActiveAccountLive(context)
                                    isTestingLive = false
                                }
                            }
                        },
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.65f)),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("antigravity_test_auth_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Test Connection", color = ElectricCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            AntigravityAuthManager.signOut(context)
                            liveTestResult = ""
                            toastMsg = "Signed out & wiped local OAuth token."
                        },
                        border = BorderStroke(1.dp, PulseRose.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("antigravity_signout_btn")
                    ) {
                        Icon(Icons.Default.Logout, contentDescription = null, tint = PulseRose, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sign Out", color = PulseRose, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                if (liveTestResult.isNotBlank()) {
                    Text(
                        text = liveTestResult,
                        color = if (liveTestResult.contains("✓")) EmeraldSuccess else AmberWarning,
                        fontSize = 10.6.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AuthConsoleBg)
                            .border(1.dp, AuthBorder, RoundedCornerShape(8.dp))
                            .padding(8.dp)
                    )
                }
            }
        }

        // 2. SAVED ACCOUNTS MULTI-ACCOUNT SWITCHER (AntiGem-style)
        if (authState.savedAccounts.isNotEmpty()) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(ObsidianCard)
                    .border(1.dp, AuthBorder, RoundedCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Text(
                    text = "SAVED GOOGLE ACCOUNTS (${authState.savedAccounts.size})",
                    color = AuthMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )

                authState.savedAccounts.forEach { acc ->
                    SavedAccountRow(
                        account = acc,
                        isActive = acc.email.equals(authState.activeAccount?.email, ignoreCase = true),
                        onSelect = {
                            AntigravityAuthManager.switchAccount(context, acc.email)
                            toastMsg = "Switched to ${acc.email}"
                        },
                        onRemove = {
                            AntigravityAuthManager.signOut(context, acc.email)
                            toastMsg = "Removed ${acc.email}"
                        }
                    )
                }
            }
        }

        // 3. BROWSER OAUTH2 PKCE (S256) VIA 127.0.0.1:1235/oauth/callback
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianCard)
                .border(1.dp, AuthBorder, RoundedCornerShape(12.dp))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { pkceExpanded = !pkceExpanded }
                    .padding(horizontal = 12.dp, vertical = 11.dp)
                    .testTag("antigravity_pkce_toggle")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Language, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    Column {
                        Text(
                            text = "Browser OAuth2 PKCE (127.0.0.1:1235)",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Chrome sign-in with auto loopback callback + refresh token",
                            color = AuthMuted,
                            fontSize = 10.sp
                        )
                    }
                }
                Icon(
                    imageVector = if (pkceExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = "Toggle Browser PKCE",
                    tint = AuthMuted
                )
            }

            AnimatedVisibility(visible = pkceExpanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AuthConsoleBg)
                            .border(1.dp, AuthBorder, RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Redirect URI", color = AuthMuted, fontSize = 9.5.sp, fontFamily = FontFamily.Monospace)
                            Text(
                                text = AntigravityAuthManager.OAUTH_CALLBACK_URL,
                                color = EmeraldSuccess,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        IconButton(
                            onClick = {
                                copyAuthText(context, "OAuth Callback", AntigravityAuthManager.OAUTH_CALLBACK_URL)
                                toastMsg = "Copied callback URL"
                            },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy Redirect URI", tint = ElectricCyan, modifier = Modifier.size(16.dp))
                        }
                    }

                    OutlinedTextField(
                        value = oauthClientIdInput,
                        onValueChange = { oauthClientIdInput = it },
                        label = { Text("Google OAuth Desktop Client ID", fontSize = 11.sp, color = AuthMuted) },
                        placeholder = { Text("xxxx.apps.googleusercontent.com", fontSize = 11.sp, color = AuthMuted.copy(alpha = 0.6f)) },
                        singleLine = true,
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = AuthBorder,
                            focusedContainerColor = AuthConsoleBg,
                            unfocusedContainerColor = AuthConsoleBg,
                            cursorColor = ElectricCyan
                        ),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("antigravity_pkce_client_id_input")
                    )

                    Button(
                        onClick = {
                            val (ok, msg) = AntigravityAuthManager.startBrowserPkceSignIn(context, oauthClientIdInput)
                            toastMsg = msg
                            if (!ok) {
                                liveTestResult = msg
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("antigravity_pkce_launch_btn")
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sign in via Chrome OAuth2", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    }
                }
            }
        }

        // 4. DIRECT `agy auth login` OAUTH TOKEN IMPORT & SYNC
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianCard)
                .border(1.dp, AuthBorder, RoundedCornerShape(12.dp))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { tokenImportExpanded = !tokenImportExpanded }
                    .padding(horizontal = 12.dp, vertical = 11.dp)
                    .testTag("antigravity_token_import_toggle")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Key, contentDescription = null, tint = AmberWarning, modifier = Modifier.size(18.dp))
                    Column {
                        Text(
                            text = "Sync Official agy CLI OAuth Token",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Verify & sync token into ~/.gemini/antigravity-cli/antigravity-oauth-token",
                            color = AuthMuted,
                            fontSize = 10.sp
                        )
                    }
                }
                Icon(
                    imageVector = if (tokenImportExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = "Toggle agy token import",
                    tint = AuthMuted
                )
            }

            AnimatedVisibility(visible = tokenImportExpanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                ) {
                    OutlinedTextField(
                        value = rawTokenInput,
                        onValueChange = { rawTokenInput = it },
                        label = { Text("Google / agy OAuth Access Token (ya29...)", fontSize = 11.sp, color = AuthMuted) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AmberWarning,
                            unfocusedBorderColor = AuthBorder,
                            focusedContainerColor = AuthConsoleBg,
                            unfocusedContainerColor = AuthConsoleBg,
                            cursorColor = AmberWarning
                        ),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("antigravity_agy_token_input")
                    )

                    Button(
                        onClick = {
                            AntigravityAuthManager.importVerifiedOAuthToken(context, rawTokenInput)
                            rawTokenInput = ""
                        },
                        enabled = !authState.isSigningIn && rawTokenInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AmberWarning,
                            contentColor = Color.Black
                        ),
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("antigravity_agy_token_verify_btn")
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Verify & Connect Token", fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                    }
                }
            }
        }

        // 5. MULTI-PROVIDER AI MODELS (CLAUDE, OPENAI, OPENROUTER) — HARDWARE ENCRYPTED
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianCard)
                .border(1.dp, ElectricCyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { multiProviderExpanded = !multiProviderExpanded }
                    .padding(horizontal = 12.dp, vertical = 11.dp)
                    .testTag("antigravity_multiprovider_toggle")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                    Column {
                        Text(
                            text = "Multi-Provider AI Models (Claude / OpenAI / OpenRouter)",
                            color = Color.White,
                            fontSize = 11.8.sp,
                            fontWeight = FontWeight.Bold
                        )
                        val activeCount = listOf(providerState.hasClaudeKey, providerState.hasOpenAiKey, providerState.hasOpenRouterKey).count { it }
                        Text(
                            text = if (activeCount > 0) "$activeCount extra provider(s) active in Model Switcher" else "Add encrypted API keys to unlock Claude, GPT & DeepSeek",
                            color = if (activeCount > 0) EmeraldSuccess else AuthMuted,
                            fontSize = 10.sp
                        )
                    }
                }
                Icon(
                    imageVector = if (multiProviderExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = "Toggle Multi-Provider Keys",
                    tint = AuthMuted
                )
            }

            AnimatedVisibility(visible = multiProviderExpanded) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                ) {
                    ProviderKeyRow(
                        provider = AntigravityAiProvider.CLAUDE,
                        isSaved = providerState.hasClaudeKey,
                        value = claudeKeyInput,
                        onValueChange = { claudeKeyInput = it },
                        placeholder = "sk-ant-...",
                        onSave = {
                            AntigravityProviderRouter.saveProviderApiKey(context, AntigravityAiProvider.CLAUDE, claudeKeyInput)
                            claudeKeyInput = ""
                            scope.launch { AntigravityHubService.refreshAvailableModels(context) }
                            toastMsg = "Claude key encrypted & added to Model Switcher"
                        },
                        onClear = {
                            AntigravityProviderRouter.saveProviderApiKey(context, AntigravityAiProvider.CLAUDE, "")
                            scope.launch { AntigravityHubService.refreshAvailableModels(context) }
                            toastMsg = "Claude key cleared"
                        },
                        onTest = {
                            providerTestMsg = "Testing Claude API..."
                            scope.launch {
                                providerTestMsg = AntigravityProviderRouter.testProviderLive(context, AntigravityAiProvider.CLAUDE)
                            }
                        }
                    )

                    ProviderKeyRow(
                        provider = AntigravityAiProvider.OPENAI,
                        isSaved = providerState.hasOpenAiKey,
                        value = openAiKeyInput,
                        onValueChange = { openAiKeyInput = it },
                        placeholder = "sk-proj-...",
                        onSave = {
                            AntigravityProviderRouter.saveProviderApiKey(context, AntigravityAiProvider.OPENAI, openAiKeyInput)
                            openAiKeyInput = ""
                            scope.launch { AntigravityHubService.refreshAvailableModels(context) }
                            toastMsg = "OpenAI key encrypted & added to Model Switcher"
                        },
                        onClear = {
                            AntigravityProviderRouter.saveProviderApiKey(context, AntigravityAiProvider.OPENAI, "")
                            scope.launch { AntigravityHubService.refreshAvailableModels(context) }
                            toastMsg = "OpenAI key cleared"
                        },
                        onTest = {
                            providerTestMsg = "Testing OpenAI API..."
                            scope.launch {
                                providerTestMsg = AntigravityProviderRouter.testProviderLive(context, AntigravityAiProvider.OPENAI)
                            }
                        }
                    )

                    ProviderKeyRow(
                        provider = AntigravityAiProvider.OPENROUTER,
                        isSaved = providerState.hasOpenRouterKey,
                        value = openRouterKeyInput,
                        onValueChange = { openRouterKeyInput = it },
                        placeholder = "sk-or-v1-...",
                        onSave = {
                            AntigravityProviderRouter.saveProviderApiKey(context, AntigravityAiProvider.OPENROUTER, openRouterKeyInput)
                            openRouterKeyInput = ""
                            scope.launch { AntigravityHubService.refreshAvailableModels(context) }
                            toastMsg = "OpenRouter key encrypted & added to Model Switcher"
                        },
                        onClear = {
                            AntigravityProviderRouter.saveProviderApiKey(context, AntigravityAiProvider.OPENROUTER, "")
                            scope.launch { AntigravityHubService.refreshAvailableModels(context) }
                            toastMsg = "OpenRouter key cleared"
                        },
                        onTest = {
                            providerTestMsg = "Testing OpenRouter API..."
                            scope.launch {
                                providerTestMsg = AntigravityProviderRouter.testProviderLive(context, AntigravityAiProvider.OPENROUTER)
                            }
                        }
                    )

                    if (providerTestMsg.isNotBlank()) {
                        Text(
                            text = providerTestMsg,
                            color = if (providerTestMsg.startsWith("✓")) EmeraldSuccess else AmberWarning,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(AuthConsoleBg)
                                .border(1.dp, AuthBorder, RoundedCornerShape(8.dp))
                                .padding(8.dp)
                        )
                    }
                }
            }
        }

        // LIVE MODEL QUOTA GAUGES (Gemini / Claude / OpenAI / OpenRouter)
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(ObsidianSurface)
                .border(1.dp, ElectricCyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                .padding(12.dp)
                .testTag("antigravity_live_quota_panel")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "LIVE MODEL QUOTA & TELEMETRY GAUGES",
                    color = ElectricCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "REAL METRICS",
                    color = NeuralViolet,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            AntigravityAiProvider.entries.forEach { provider ->
                val snap = quotaMap[provider] ?: ProviderQuotaSnapshot(provider = provider)
                QuotaGaugeCard(snapshot = snap)
            }
        }

        // Security & Privacy Footer
        Surface(
            color = AuthConsoleBg,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, AuthBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Credentials and provider API keys are encrypted with Android Keystore AES-256-GCM on this device. OAuth tokens are synced with owner-only permissions and wiped immediately on Sign Out or /logout.",
                color = AuthMuted,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(10.dp)
            )
        }

        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun ProviderKeyRow(
    provider: AntigravityAiProvider,
    isSaved: Boolean,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSave: () -> Unit,
    onClear: () -> Unit,
    onTest: () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(AuthConsoleBg)
            .border(1.dp, if (isSaved) EmeraldSuccess.copy(alpha = 0.45f) else AuthBorder, RoundedCornerShape(9.dp))
            .padding(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = provider.displayName,
                color = Color.White,
                fontSize = 11.2.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = if (isSaved) "● SAVED (AES-256)" else "Not set",
                color = if (isSaved) EmeraldSuccess else AuthMuted,
                fontSize = 9.8.sp,
                fontFamily = FontFamily.Monospace
            )
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, fontSize = 10.5.sp, color = AuthMuted.copy(alpha = 0.6f)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = ElectricCyan,
                unfocusedBorderColor = AuthBorder,
                focusedContainerColor = ObsidianCard,
                unfocusedContainerColor = ObsidianCard
            ),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth().testTag("provider_key_input_${provider.id}")
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onSave,
                enabled = value.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldSuccess, contentColor = Color.Black),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp).weight(1f).testTag("provider_key_save_${provider.id}")
            ) {
                Text("Save", fontSize = 11.sp, fontWeight = FontWeight.ExtraBold)
            }
            if (isSaved) {
                OutlinedButton(
                    onClick = onTest,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp).weight(1f).testTag("provider_key_test_${provider.id}")
                ) {
                    Text("Test", color = ElectricCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onClear,
                    border = BorderStroke(1.dp, PulseRose.copy(alpha = 0.65f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp).testTag("provider_key_clear_${provider.id}")
                ) {
                    Text("Clear", color = PulseRose, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SavedAccountRow(
    account: AntigravityAccount,
    isActive: Boolean,
    onSelect: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(if (isActive) EmeraldSuccess.copy(alpha = 0.12f) else AuthConsoleBg)
            .border(
                1.dp,
                if (isActive) EmeraldSuccess.copy(alpha = 0.55f) else AuthBorder,
                RoundedCornerShape(9.dp)
            )
            .clickable { onSelect() }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Icon(
            imageVector = if (isActive) Icons.Default.Check else Icons.Default.AccountCircle,
            contentDescription = null,
            tint = if (isActive) EmeraldSuccess else AuthMuted,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = account.displayName.ifBlank { account.email },
                color = Color.White,
                fontSize = 11.8.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${account.email} • ${account.authMethod}",
                color = if (isActive) EmeraldSuccess else AuthMuted,
                fontSize = 9.8.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(36.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = "Remove ${account.email}",
                tint = PulseRose.copy(alpha = 0.85f),
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun QuotaGaugeCard(snapshot: ProviderQuotaSnapshot) {
    val healthColor = when (snapshot.health) {
        QuotaHealthState.READY -> EmeraldSuccess
        QuotaHealthState.ACTIVE -> ElectricCyan
        QuotaHealthState.THROTTLED -> AmberWarning
        QuotaHealthState.ERROR -> PulseRose
        QuotaHealthState.NO_KEY -> AuthMuted
    }
    val healthLabel = when (snapshot.health) {
        QuotaHealthState.READY -> "READY"
        QuotaHealthState.ACTIVE -> "LIVE"
        QuotaHealthState.THROTTLED -> "429 (${snapshot.cooldownSecondsRemaining}s)"
        QuotaHealthState.ERROR -> "HTTP ${snapshot.lastStatusCode}"
        QuotaHealthState.NO_KEY -> "NO KEY"
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ObsidianCard)
            .border(1.dp, healthColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = snapshot.provider.displayName,
                color = Color(0xFFEAF0FF),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
            Surface(
                color = healthColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(6.dp),
                border = BorderStroke(1.dp, healthColor.copy(alpha = 0.55f))
            ) {
                Text(
                    text = healthLabel,
                    color = healthColor,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        // RPM Gauge Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "RPM ${snapshot.requestsLastMinute}/${snapshot.rpmLimitHint}",
                color = ElectricCyan,
                fontSize = 9.8.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(86.dp)
            )
            LinearProgressIndicator(
                progress = { snapshot.rpmRatio.coerceAtLeast(if (snapshot.requestsLastMinute > 0) 0.06f else 0f) },
                color = if (snapshot.rpmRatio > 0.8f) AmberWarning else ElectricCyan,
                trackColor = ObsidianBackground,
                modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(4.dp))
            )
        }

        // Daily Quota Bar
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "DAY ${snapshot.requestsToday}/${snapshot.dailyLimitHint}",
                color = NeuralViolet,
                fontSize = 9.8.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.width(86.dp)
            )
            LinearProgressIndicator(
                progress = { snapshot.dailyRatio.coerceAtLeast(if (snapshot.requestsToday > 0) 0.04f else 0f) },
                color = NeuralViolet,
                trackColor = ObsidianBackground,
                modifier = Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(4.dp))
            )
        }

        val totalTokens = snapshot.estimatedInputTokens + snapshot.estimatedOutputTokens
        val latLabel = if (snapshot.avgLatencyMs > 0L) "${snapshot.avgLatencyMs}ms" else "—"
        val modelLabel = snapshot.lastModelUsed.ifBlank { snapshot.provider.defaultModels.first() }.take(24)
        Text(
            text = "~${totalTokens} tok • avg $latLabel • $modelLabel",
            color = AuthMuted,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun copyAuthText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
