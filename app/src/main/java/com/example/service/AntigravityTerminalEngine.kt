package com.example.service

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class SandboxShellLineKind {
    PROMPT,
    STDOUT,
    STDERR,
    SYSTEM
}

data class SandboxShellLine(
    val id: Long,
    val kind: SandboxShellLineKind,
    val text: String
)

/**
 * Real interactive Android Linux Shell Engine backed by `/system/bin/sh` (`ProcessBuilder`)
 * confined cleanly to Archer AI's private `filesDir/linux_root` sandbox.
 *
 * Provides:
 * - Persistent working directory (`cd` stays strictly inside `linux_root`)
 * - Live streaming stdout/stderr output
 * - Command history navigation (`↑` / `↓`)
 * - Real `CTRL-C` active process interruption
 * - `execForMcp(...)` bridge for Terminal MCP tool calls (`terminal_exec`)
 */
object AntigravityTerminalEngine {

    private const val MAX_TERMINAL_LINES = 500
    private const val MAX_MCP_OUTPUT_CHARS = 8000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lineSeq = java.util.concurrent.atomic.AtomicLong(1L)

    @Volatile
    private var activeProcess: Process? = null

    @Volatile
    private var activeJob: Job? = null

    private val _lines = MutableStateFlow<List<SandboxShellLine>>(
        listOf(
            SandboxShellLine(
                id = 0L,
                kind = SandboxShellLineKind.SYSTEM,
                text = "Archer Linux Sandbox Shell (/system/bin/sh) ready. Type 'help', 'ls -la', 'pwd', or any POSIX shell command."
            )
        )
    )
    val lines: StateFlow<List<SandboxShellLine>> = _lines.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _relativeCwd = MutableStateFlow("workspace")
    val relativeCwd: StateFlow<String> = _relativeCwd.asStateFlow()

    private val _commandHistory = MutableStateFlow<List<String>>(emptyList())
    val commandHistory: StateFlow<List<String>> = _commandHistory.asStateFlow()

    private val BLOCKED_DANGEROUS_PATTERNS = listOf(
        Regex("""(^|\s)su(\s|$)"""),
        Regex("""rm\s+-[a-zA-Z]*r[a-zA-Z]*f[a-zA-Z]*\s+/\s*$"""),
        Regex("""rm\s+-[a-zA-Z]*f[a-zA-Z]*r[a-zA-Z]*\s+/\s*$"""),
        Regex("""mkfs\."""),
        Regex("""dd\s+if=.*of=/dev/""")
    )

    private val MUTATING_COMMAND_PREFIXES = setOf(
        "rm", "mv", "cp", "chmod", "chown", "rmdir", "truncate", "dd", "kill", "pkill"
    )

    fun isCommandPotentiallyMutating(command: String): Boolean {
        val trimmed = command.trim().lowercase(Locale.ROOT)
        if (trimmed.contains(">") || trimmed.contains("| tee ")) return true
        val firstToken = trimmed.split(Regex("\\s+")).firstOrNull().orEmpty()
        return firstToken in MUTATING_COMMAND_PREFIXES
    }

    fun clear() {
        _lines.value = listOf(
            SandboxShellLine(
                id = lineSeq.getAndIncrement(),
                kind = SandboxShellLineKind.SYSTEM,
                text = "Terminal cleared. CWD: ~/${_relativeCwd.value}"
            )
        )
    }

    fun sendCtrlC() {
        val proc = activeProcess
        if (proc != null) {
            runCatching { proc.destroyForcibly() }
            activeProcess = null
            activeJob?.cancel()
            activeJob = null
            _isRunning.value = false
            appendLine(SandboxShellLineKind.STDERR, "^C (Process terminated)")
        } else {
            appendLine(SandboxShellLineKind.SYSTEM, "^C")
        }
    }

    fun runInteractiveCommand(context: Context, rawCommand: String) {
        val cmd = rawCommand.trim()
        if (cmd.isBlank()) return

        _commandHistory.update { hist -> (hist.filterNot { it == cmd } + cmd).takeLast(80) }
        appendLine(SandboxShellLineKind.PROMPT, "archer@sandbox:~/${_relativeCwd.value}$ $cmd")

        // Built-in fast commands
        when {
            cmd == "clear" -> {
                clear()
                return
            }

            cmd == "help" -> {
                appendLine(
                    SandboxShellLineKind.SYSTEM,
                    "Available commands: ls, pwd, cd <dir>, cat, grep, find, mkdir, touch, rm, cp, mv, head, tail, wc, stat, uname -a, df -h, du -sh *, clear, Ctrl-C to stop."
                )
                return
            }

            cmd == "pwd" -> {
                val cwdDir = resolveCurrentDir(context)
                appendLine(SandboxShellLineKind.STDOUT, cwdDir.absolutePath)
                return
            }

            cmd == "cd" || cmd.startsWith("cd ") -> {
                handleCdCommand(context, cmd.removePrefix("cd").trim())
                return
            }
        }

        if (isBlockedDangerousCommand(cmd)) {
            appendLine(SandboxShellLineKind.STDERR, "Blocked unsafe command by sandbox policy.")
            return
        }

        activeJob?.cancel()
        activeJob = scope.launch {
            _isRunning.value = true
            try {
                val cwdDir = resolveCurrentDir(context)
                val pb = createShellProcessBuilder(context, cwdDir, cmd)
                val proc = pb.start()
                activeProcess = proc

                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    var line = reader.readLine()
                    while (line != null) {
                        appendLine(SandboxShellLineKind.STDOUT, line)
                        line = reader.readLine()
                    }
                }
                val exitCode = proc.waitFor()
                if (exitCode != 0) {
                    appendLine(SandboxShellLineKind.STDERR, "[exit $exitCode]")
                }
            } catch (e: Exception) {
                appendLine(SandboxShellLineKind.STDERR, "Shell error: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                activeProcess = null
                _isRunning.value = false
            }
        }
    }

    /**
     * Executes a single bounded shell command inside `filesDir/linux_root/workspace` for
     * Terminal MCP (`terminal_exec`) and mirrors it into the live Terminal UI.
     */
    suspend fun execForMcp(
        context: Context,
        rawCommand: String,
        timeoutMs: Long = 12_000L
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        val cmd = rawCommand.trim()
        if (cmd.isBlank()) return@withContext -1 to "Command cannot be empty."
        if (isBlockedDangerousCommand(cmd)) {
            return@withContext -1 to "Blocked unsafe command by sandbox policy."
        }

        appendLine(SandboxShellLineKind.PROMPT, "[MCP] archer@sandbox:~/${_relativeCwd.value}$ $cmd")

        if (cmd == "cd" || cmd.startsWith("cd ")) {
            val msg = handleCdCommand(context, cmd.removePrefix("cd").trim())
            return@withContext 0 to msg
        }

        val cwdDir = resolveCurrentDir(context)
        val clampedTimeout = timeoutMs.coerceIn(1500L, 20_000L)
        val output = StringBuilder()

        val result = withTimeoutOrNull(clampedTimeout) {
            runCatching {
                val pb = createShellProcessBuilder(context, cwdDir, cmd)
                val proc = pb.start()
                try {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        var line = reader.readLine()
                        while (line != null) {
                            appendLine(SandboxShellLineKind.STDOUT, line)
                            if (output.length < MAX_MCP_OUTPUT_CHARS) {
                                output.append(line).append('\n')
                            }
                            line = reader.readLine()
                        }
                    }
                    val finished = proc.waitFor(clampedTimeout, TimeUnit.MILLISECONDS)
                    if (!finished) {
                        proc.destroyForcibly()
                        -1 to (output.toString().trim() + "\n[Timed out]")
                    } else {
                        val code = proc.exitValue()
                        if (code != 0) appendLine(SandboxShellLineKind.STDERR, "[exit $code]")
                        code to output.toString().trim().ifBlank { "(no output, exit $code)" }
                    }
                } finally {
                    runCatching { if (proc.isAlive) proc.destroyForcibly() }
                }
            }.getOrElse { err ->
                -1 to "Execution error: ${err.message ?: err.javaClass.simpleName}"
            }
        }

        result ?: (-1 to "Command timed out after ${clampedTimeout}ms.")
    }

    private fun handleCdCommand(context: Context, arg: String): String {
        val linuxRoot = AntigravityRuntimeManager.linuxRootDir(context).apply { if (!exists()) mkdirs() }
        val workspace = AntigravityRuntimeManager.workspaceDir(context).apply { if (!exists()) mkdirs() }
        val rootCanonical = runCatching { linuxRoot.canonicalPath }.getOrNull() ?: return "Sandbox root error."

        val candidate = when {
            arg.isBlank() || arg == "~" -> workspace
            arg.startsWith("~/") -> File(linuxRoot, arg.removePrefix("~/"))
            arg.startsWith("/") -> File(linuxRoot, arg.trimStart('/'))
            else -> File(resolveCurrentDir(context), arg)
        }

        val targetCanonical = runCatching { candidate.canonicalPath }.getOrNull()
        if (targetCanonical == null || (targetCanonical != rootCanonical && !targetCanonical.startsWith(rootCanonical + File.separator))) {
            val msg = "cd blocked: cannot leave private linux_root sandbox."
            appendLine(SandboxShellLineKind.STDERR, msg)
            return msg
        }
        if (!candidate.exists() || !candidate.isDirectory) {
            val msg = "cd: no such directory: $arg"
            appendLine(SandboxShellLineKind.STDERR, msg)
            return msg
        }
        val rel = if (targetCanonical == rootCanonical) {
            ""
        } else {
            targetCanonical.removePrefix(rootCanonical + File.separator).replace(File.separatorChar, '/')
        }
        _relativeCwd.value = rel
        return "Changed directory to ~/$rel"
    }

    private fun resolveCurrentDir(context: Context): File {
        val linuxRoot = AntigravityRuntimeManager.linuxRootDir(context).apply { if (!exists()) mkdirs() }
        val workspace = AntigravityRuntimeManager.workspaceDir(context).apply { if (!exists()) mkdirs() }
        val rel = _relativeCwd.value
        val candidate = if (rel.isBlank()) linuxRoot else File(linuxRoot, rel)
        return if (candidate.exists() && candidate.isDirectory) candidate else workspace
    }

    private fun createShellProcessBuilder(context: Context, cwd: File, command: String): ProcessBuilder {
        val appCtx = context.applicationContext
        val usr = AntigravityRuntimeManager.usrDir(appCtx).apply { if (!exists()) mkdirs() }
        val home = AntigravityRuntimeManager.homeDir(appCtx).apply { if (!exists()) mkdirs() }
        val tmp = AntigravityRuntimeManager.tmpDir(appCtx).apply { if (!exists()) mkdirs() }
        val shellExe = if (File("/system/bin/sh").exists()) "/system/bin/sh" else "sh"

        return ProcessBuilder(shellExe, "-c", command).apply {
            directory(cwd)
            redirectErrorStream(true)
            val env = environment()
            env["PREFIX"] = usr.absolutePath
            env["HOME"] = home.absolutePath
            env["TMPDIR"] = tmp.absolutePath
            env["PWD"] = cwd.absolutePath
            env["TERM"] = "xterm-256color"
            env["PATH"] = "${File(usr, "bin").absolutePath}:/system/bin:/system/xbin"
        }
    }

    private fun isBlockedDangerousCommand(cmd: String): Boolean {
        return BLOCKED_DANGEROUS_PATTERNS.any { it.containsMatchIn(cmd) }
    }

    private fun appendLine(kind: SandboxShellLineKind, text: String) {
        val entry = SandboxShellLine(id = lineSeq.getAndIncrement(), kind = kind, text = text)
        _lines.update { current -> (current + entry).takeLast(MAX_TERMINAL_LINES) }
    }
}
