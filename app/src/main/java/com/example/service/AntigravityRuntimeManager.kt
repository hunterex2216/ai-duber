package com.example.service

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Setup lifecycle state exposed by [AntigravityRuntimeManager] for the HUD workspace sheet.
 */
sealed class AntigravitySetupState {
    data object Idle : AntigravitySetupState()
    data class PreparingWorkspace(val progress: Float) : AntigravitySetupState()
    data object ConfiguringMcp : AntigravitySetupState()
    data class Ready(
        val workspacePath: String,
        val settingsPath: String,
        val mcpHealthOk: Boolean,
        val syncedAtLabel: String
    ) : AntigravitySetupState()

    data class Error(val message: String) : AntigravitySetupState()
}

data class AntigravitySandboxInfo(
    val rootPath: String = "",
    val workspacePath: String = "",
    val settingsPath: String = "",
    val mcpConfigPath: String = "",
    val isWorkspaceProvisioned: Boolean = false,
    val isMcpLinked: Boolean = false,
    val lastSyncedAt: String = ""
)

data class WorkspaceFileEntry(
    val relativePath: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

/**
 * Manages Archer AI's private Antigravity workspace (`filesDir/linux_root`) and automatic
 * MCP client configuration (`settings.json` & `mcp_config.json`) wired to Step 1's local
 * [ArcherMultimodalMcpServer] (`http://127.0.0.1:1236/mcp` + `filesDir/mcp_token.txt`).
 *
 * Android 16 (`targetSdk = 36`) & Google Play Policy Compliance:
 * - Zero dynamic native/ELF binary downloads or runtime `curl | bash` execution.
 * - Uses standard Java/Kotlin APIs only (`HttpURLConnection`, `ProcessBuilder`, `org.json`, Coroutines).
 * - Generates owner-only private MCP configs plus a copyable companion setup command for external
 *   Termux or desktop `agy --hub` environments.
 */
object AntigravityRuntimeManager {

    private const val LINUX_ROOT_DIR = "linux_root"
    private const val MCP_ENDPOINT_URL = "http://127.0.0.1:1236/mcp"
    private const val MCP_HEALTH_URL = "http://127.0.0.1:1236/health"

    /** Allowlisted read-only system commands permitted for sandbox diagnostic processes. */
    private val SAFE_SANDBOX_BINARIES = setOf(
        "getprop", "uname", "date", "id", "df", "ls", "uptime", "whoami", "printenv"
    )

    private val _setupState = MutableStateFlow<AntigravitySetupState>(AntigravitySetupState.Idle)
    val setupState: StateFlow<AntigravitySetupState> = _setupState.asStateFlow()

    private val _sandboxInfo = MutableStateFlow(AntigravitySandboxInfo())
    val sandboxInfo: StateFlow<AntigravitySandboxInfo> = _sandboxInfo.asStateFlow()

    fun linuxRootDir(context: Context): File = File(context.applicationContext.filesDir, LINUX_ROOT_DIR)
    fun usrDir(context: Context): File = File(linuxRootDir(context), "usr")
    fun homeDir(context: Context): File = File(linuxRootDir(context), "home")
    fun tmpDir(context: Context): File = File(linuxRootDir(context), "tmp")
    fun workspaceDir(context: Context): File = File(linuxRootDir(context), "workspace")

    fun antigravityConfigDir(context: Context): File =
        File(homeDir(context), ".gemini/antigravity-cli")

    fun settingsJsonFile(context: Context): File =
        File(antigravityConfigDir(context), "settings.json")

    fun mcpConfigJsonFile(context: Context): File =
        File(antigravityConfigDir(context), "mcp_config.json")

    /**
     * Checks existing private workspace & MCP config status without modifying disk.
     */
    fun refreshStatus(context: Context) {
        val appCtx = context.applicationContext
        val root = linuxRootDir(appCtx)
        val workspace = workspaceDir(appCtx)
        val settings = settingsJsonFile(appCtx)
        val mcpCfg = mcpConfigJsonFile(appCtx)
        val provisioned = workspace.isDirectory && homeDir(appCtx).isDirectory && tmpDir(appCtx).isDirectory
        val linked = settings.isFile && mcpCfg.isFile && runCatching {
            settings.readText(StandardCharsets.UTF_8).contains("archer-multimodal")
        }.getOrDefault(false)

        _sandboxInfo.update {
            it.copy(
                rootPath = root.absolutePath,
                workspacePath = workspace.absolutePath,
                settingsPath = settings.absolutePath,
                mcpConfigPath = mcpCfg.absolutePath,
                isWorkspaceProvisioned = provisioned,
                isMcpLinked = linked
            )
        }

        if (provisioned && linked && _setupState.value is AntigravitySetupState.Idle) {
            _setupState.value = AntigravitySetupState.Ready(
                workspacePath = workspace.absolutePath,
                settingsPath = settings.absolutePath,
                mcpHealthOk = ArcherMultimodalMcpServer.state.value.isRunning,
                syncedAtLabel = _sandboxInfo.value.lastSyncedAt.ifBlank { "Configured" }
            )
        }
    }

    /**
     * One-tap private workspace provisioning + automatic Step 1 MCP wiring (`127.0.0.1:1236`).
     */
    suspend fun setupEmbeddedEnvironment(context: Context): Boolean = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        try {
            _setupState.value = AntigravitySetupState.PreparingWorkspace(0.15f)
            val dirs = listOf(
                linuxRootDir(appCtx),
                usrDir(appCtx),
                File(usrDir(appCtx), "bin"),
                File(usrDir(appCtx), "lib"),
                homeDir(appCtx),
                tmpDir(appCtx),
                workspaceDir(appCtx),
                antigravityConfigDir(appCtx)
            )
            dirs.forEachIndexed { idx, dir ->
                if (!dir.exists() && !dir.mkdirs()) {
                    throw IllegalStateException("Unable to create sandbox directory: ${dir.name}")
                }
                val progress = 0.15f + ((idx + 1).toFloat() / dirs.size.toFloat()) * 0.45f
                _setupState.value = AntigravitySetupState.PreparingWorkspace(progress.coerceAtMost(0.65f))
                delay(35L)
            }

            // Seed a helpful workspace README if empty
            val readmeFile = File(workspaceDir(appCtx), "README.md")
            if (!readmeFile.exists()) {
                readmeFile.writeText(
                    """
                    # Archer AI • Antigravity Sandbox Workspace
                    
                    This private workspace is automatically linked to Archer AI's local Multimodal MCP server:
                    - MCP Endpoint: $MCP_ENDPOINT_URL
                    - Hub Port: 127.0.0.1:1235
                    - Tools: multimodal_speak, multimodal_speak_and_listen, multimodal_see_screen, get_archer_status
                    """.trimIndent(),
                    StandardCharsets.UTF_8
                )
            }

            _setupState.value = AntigravitySetupState.ConfiguringMcp
            // Ensure Step 1 MCP server & private Bearer token are active before writing config.
            ArcherMultimodalMcpServer.start(appCtx)
            val synced = writeMcpConfigurationFiles(appCtx)
            if (!synced) {
                throw IllegalStateException("Failed to write MCP settings.json")
            }

            val healthOk = probeLocalMcpHealth()
            val nowLabel = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            _sandboxInfo.value = AntigravitySandboxInfo(
                rootPath = linuxRootDir(appCtx).absolutePath,
                workspacePath = workspaceDir(appCtx).absolutePath,
                settingsPath = settingsJsonFile(appCtx).absolutePath,
                mcpConfigPath = mcpConfigJsonFile(appCtx).absolutePath,
                isWorkspaceProvisioned = true,
                isMcpLinked = true,
                lastSyncedAt = nowLabel
            )
            _setupState.value = AntigravitySetupState.Ready(
                workspacePath = workspaceDir(appCtx).absolutePath,
                settingsPath = settingsJsonFile(appCtx).absolutePath,
                mcpHealthOk = healthOk,
                syncedAtLabel = nowLabel
            )
            true
        } catch (e: Exception) {
            _setupState.value = AntigravitySetupState.Error(
                e.message ?: "Sandbox setup failed"
            )
            false
        }
    }

    /**
     * Re-reads `filesDir/mcp_token.txt` (generating if absent) and updates `settings.json`
     * and `mcp_config.json` with owner-only file permissions.
     */
    suspend fun resyncMcpToken(context: Context): Boolean = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        try {
            _setupState.value = AntigravitySetupState.ConfiguringMcp
            if (!antigravityConfigDir(appCtx).exists()) {
                antigravityConfigDir(appCtx).mkdirs()
            }
            ArcherMultimodalMcpServer.start(appCtx)
            val ok = writeMcpConfigurationFiles(appCtx)
            val healthOk = probeLocalMcpHealth()
            val nowLabel = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            if (ok) {
                _sandboxInfo.update {
                    it.copy(
                        rootPath = linuxRootDir(appCtx).absolutePath,
                        workspacePath = workspaceDir(appCtx).absolutePath,
                        settingsPath = settingsJsonFile(appCtx).absolutePath,
                        mcpConfigPath = mcpConfigJsonFile(appCtx).absolutePath,
                        isWorkspaceProvisioned = workspaceDir(appCtx).isDirectory,
                        isMcpLinked = true,
                        lastSyncedAt = nowLabel
                    )
                }
                _setupState.value = AntigravitySetupState.Ready(
                    workspacePath = workspaceDir(appCtx).absolutePath,
                    settingsPath = settingsJsonFile(appCtx).absolutePath,
                    mcpHealthOk = healthOk,
                    syncedAtLabel = nowLabel
                )
            } else {
                _setupState.value = AntigravitySetupState.Error("Unable to sync MCP token")
            }
            ok
        } catch (e: Exception) {
            _setupState.value = AntigravitySetupState.Error(e.message ?: "Token sync failed")
            false
        }
    }

    private fun writeMcpConfigurationFiles(context: Context): Boolean {
        val token = ArcherMultimodalMcpServer.getOrCreateBearerToken(context)
        if (token.isBlank()) return false

        val archerServerEntry = JSONObject().apply {
            put("type", "http")
            put("url", MCP_ENDPOINT_URL)
            put(
                "headers",
                JSONObject()
                    .put("Authorization", "Bearer $token")
                    .put("Content-Type", "application/json")
            )
        }

        val mcpServersObj = JSONObject().put("archer-multimodal", archerServerEntry)

        val settingsJson = JSONObject().apply {
            put("mcpServers", mcpServersObj)
            put(
                "hub",
                JSONObject()
                    .put("host", "127.0.0.1")
                    .put("port", AntigravityHubService.HUB_PORT)
            )
            put("workspace", workspaceDir(context).absolutePath)
        }

        val mcpConfigJson = JSONObject().put("mcpServers", mcpServersObj)

        val settingsFile = settingsJsonFile(context)
        val mcpCfgFile = mcpConfigJsonFile(context)
        settingsFile.parentFile?.mkdirs()
        settingsFile.writeText(settingsJson.toString(2), StandardCharsets.UTF_8)
        restrictOwnerOnly(settingsFile)

        mcpCfgFile.writeText(mcpConfigJson.toString(2), StandardCharsets.UTF_8)
        restrictOwnerOnly(mcpCfgFile)
        return true
    }

    private fun restrictOwnerOnly(file: File) {
        runCatching {
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
        }
    }

    /**
     * Generates a ready-to-copy Termux or Desktop companion configuration snippet that pairs
     * an external `agy --hub` on `127.0.0.1:1235` with Archer AI's local MCP server on `127.0.0.1:1236`.
     */
    fun buildTermuxCompanionSetupCommand(context: Context): String {
        val token = ArcherMultimodalMcpServer.getOrCreateBearerToken(context)
        return buildString {
            appendLine("# 1) Configure external agy CLI MCP link to Archer AI (127.0.0.1:1236)")
            appendLine("mkdir -p ~/.gemini/antigravity-cli")
            appendLine("cat <<'EOF' > ~/.gemini/antigravity-cli/settings.json")
            appendLine("{")
            appendLine("  \"mcpServers\": {")
            appendLine("    \"archer-multimodal\": {")
            appendLine("      \"type\": \"http\",")
            appendLine("      \"url\": \"$MCP_ENDPOINT_URL\",")
            appendLine("      \"headers\": {")
            appendLine("        \"Authorization\": \"Bearer $token\"")
            appendLine("      }")
            appendLine("    }")
            appendLine("  }")
            appendLine("}")
            appendLine("EOF")
            appendLine("# 2) Start external Antigravity Hub on loopback port 1235:")
            appendLine("agy --hub --host 127.0.0.1 --port ${AntigravityHubService.HUB_PORT}")
            appendLine("# (If running on PC over USB ADB, also run: adb forward tcp:1236 tcp:1236 && adb reverse tcp:1235 tcp:1235)")
        }.trimEnd()
    }

    /**
     * Builds a sandboxed [ProcessBuilder] configured with `PREFIX`, `HOME`, `TMPDIR`, `PATH`,
     * and `LD_LIBRARY_PATH`, restricted strictly to safe allowlisted Android diagnostic commands.
     */
    fun buildSandboxProcess(context: Context, command: List<String>): ProcessBuilder {
        require(command.isNotEmpty()) { "Sandbox command cannot be empty" }
        val baseExe = File(command.first()).name.lowercase(Locale.ROOT)
        require(baseExe in SAFE_SANDBOX_BINARIES) {
            "Command '$baseExe' is not permitted in the Play-compliant sandbox. Use External Hub Mode for external CLI binaries."
        }
        val appCtx = context.applicationContext
        val usr = usrDir(appCtx)
        val home = homeDir(appCtx)
        val tmp = tmpDir(appCtx)
        val workspace = workspaceDir(appCtx).apply { if (!exists()) mkdirs() }

        return ProcessBuilder(command).apply {
            directory(workspace)
            redirectErrorStream(true)
            val env = environment()
            env["PREFIX"] = usr.absolutePath
            env["HOME"] = home.absolutePath
            env["TMPDIR"] = tmp.absolutePath
            env["PATH"] = "${File(usr, "bin").absolutePath}:/system/bin:/system/xbin"
            env["LD_LIBRARY_PATH"] = "${File(usr, "lib").absolutePath}:/system/lib64:/system/lib"
        }
    }

    const val MAX_WORKSPACE_FILE_BYTES = 256 * 1024

    /**
     * Resolves a relative path strictly inside `filesDir/linux_root/workspace` using canonical
     * path validation, blocking `../` traversal, null bytes, and symlink escapes.
     */
    fun resolveSafeWorkspaceFile(
        context: Context,
        relativePath: String,
        allowRootDir: Boolean = false
    ): File? {
        val workspace = workspaceDir(context).apply { if (!exists()) mkdirs() }
        val raw = relativePath.trim()
        if (raw.contains('\u0000')) return null
        val cleanRel = raw.trimStart('/', '\\').replace('\\', '/')
        if (cleanRel.isBlank()) {
            return if (allowRootDir) workspace else null
        }
        val baseCanonical = runCatching { workspace.canonicalPath }.getOrNull() ?: return null
        val target = File(workspace, cleanRel)
        val targetCanonical = runCatching { target.canonicalPath }.getOrNull() ?: return null
        val isRoot = targetCanonical == baseCanonical
        val isInside = targetCanonical.startsWith(baseCanonical + File.separator)
        if (!isInside && !(allowRootDir && isRoot)) return null
        return target
    }

    fun workspaceFileExists(context: Context, relativePath: String): Boolean {
        val target = resolveSafeWorkspaceFile(context, relativePath, allowRootDir = false) ?: return false
        return target.isFile
    }

    /**
     * Lists direct children of a directory strictly inside `filesDir/linux_root/workspace`.
     */
    fun listWorkspaceFiles(context: Context, relativePath: String = ""): List<WorkspaceFileEntry>? {
        val workspace = workspaceDir(context).apply { if (!exists()) mkdirs() }
        val baseCanonical = runCatching { workspace.canonicalPath }.getOrNull() ?: return null
        val dir = resolveSafeWorkspaceFile(context, relativePath, allowRootDir = true) ?: return null
        if (!dir.exists() || !dir.isDirectory) return emptyList()

        val children = dir.listFiles().orEmpty()
        return children
            .mapNotNull { file ->
                val canon = runCatching { file.canonicalPath }.getOrNull() ?: return@mapNotNull null
                if (!canon.startsWith(baseCanonical + File.separator)) return@mapNotNull null
                val rel = canon.removePrefix(baseCanonical + File.separator).replace(File.separatorChar, '/')
                WorkspaceFileEntry(
                    relativePath = rel,
                    name = file.name,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L,
                    lastModifiedMs = file.lastModified()
                )
            }
            .sortedWith(compareByDescending<WorkspaceFileEntry> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    /**
     * Recursively lists workspace files (bounded to 200 entries) for the Files & Code Explorer
     * and HTML Preview file picker.
     */
    fun listAllWorkspaceFilesRecursive(context: Context, maxEntries: Int = 200): List<WorkspaceFileEntry> {
        val workspace = workspaceDir(context).apply { if (!exists()) mkdirs() }
        val baseCanonical = runCatching { workspace.canonicalPath }.getOrNull() ?: return emptyList()
        val result = ArrayList<WorkspaceFileEntry>()
        val queue = ArrayDeque<File>()
        queue.add(workspace)

        while (queue.isNotEmpty() && result.size < maxEntries) {
            val dir = queue.removeFirst()
            val items = dir.listFiles().orEmpty().sortedWith(
                compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) }
            )
            for (child in items) {
                if (result.size >= maxEntries) break
                val canon = runCatching { child.canonicalPath }.getOrNull() ?: continue
                if (!canon.startsWith(baseCanonical + File.separator)) continue
                val rel = canon.removePrefix(baseCanonical + File.separator).replace(File.separatorChar, '/')
                result.add(
                    WorkspaceFileEntry(
                        relativePath = rel,
                        name = child.name,
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isFile) child.length() else 0L,
                        lastModifiedMs = child.lastModified()
                    )
                )
                if (child.isDirectory) {
                    queue.add(child)
                }
            }
        }
        return result
    }

    /**
     * Reads a UTF-8 text/code file strictly inside `filesDir/linux_root/workspace` with a 256 KB cap.
     */
    fun readWorkspaceFile(
        context: Context,
        relativePath: String,
        maxBytes: Int = MAX_WORKSPACE_FILE_BYTES
    ): Pair<Boolean, String> {
        val target = resolveSafeWorkspaceFile(context, relativePath, allowRootDir = false)
            ?: return false to "Invalid or blocked workspace path."
        if (!target.exists() || !target.isFile) {
            return false to "File not found: $relativePath"
        }
        if (target.length() > maxBytes.toLong()) {
            return false to "File exceeds safe read limit (${maxBytes / 1024} KB)."
        }
        return runCatching {
            true to target.readText(StandardCharsets.UTF_8)
        }.getOrElse { e ->
            false to "Read failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * Safely writes a file strictly inside `filesDir/linux_root/workspace` with canonical path
     * confinement and a 256 KB size cap.
     */
    fun writeWorkspaceFile(context: Context, relativePath: String, content: String): File? {
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_WORKSPACE_FILE_BYTES) return null
        val target = resolveSafeWorkspaceFile(context, relativePath, allowRootDir = false) ?: return null
        target.parentFile?.mkdirs()
        target.writeBytes(bytes)
        return target
    }

    /**
     * Safely creates a subdirectory strictly inside `filesDir/linux_root/workspace`.
     */
    fun createWorkspaceDirectory(context: Context, relativePath: String): Boolean {
        val target = resolveSafeWorkspaceFile(context, relativePath, allowRootDir = false) ?: return false
        return if (target.exists()) target.isDirectory else target.mkdirs()
    }

    /**
     * Safely deletes a file or directory strictly inside `filesDir/linux_root/workspace`.
     */
    fun deleteWorkspacePath(context: Context, relativePath: String): Boolean {
        val target = resolveSafeWorkspaceFile(context, relativePath, allowRootDir = false) ?: return false
        if (!target.exists()) return false
        return target.deleteRecursively()
    }

    /**
     * Safely renames or moves a file/directory strictly inside `filesDir/linux_root/workspace`.
     */
    fun renameWorkspacePath(context: Context, oldRelativePath: String, newRelativePath: String): Boolean {
        val src = resolveSafeWorkspaceFile(context, oldRelativePath, allowRootDir = false) ?: return false
        val dst = resolveSafeWorkspaceFile(context, newRelativePath, allowRootDir = false) ?: return false
        if (!src.exists() || dst.exists()) return false
        dst.parentFile?.mkdirs()
        return src.renameTo(dst)
    }

    /**
     * Probes Archer AI's Step 1 local MCP server (`http://127.0.0.1:1236/health`).
     */
    fun probeLocalMcpHealth(): Boolean = runCatching {
        val conn = (URL(MCP_HEALTH_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 1500
            readTimeout = 1500
        }
        try {
            conn.responseCode == 200
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)
}
