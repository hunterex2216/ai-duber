package com.example.service

import android.content.Context
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WorkspaceCheckpoint(
    val id: String,
    val fileName: String,
    val timestampLabel: String,
    val backupFile: File
)

/**
 * Hash-Locked File Tool & Checkpoint Engine (ported from AntiGem FileToolExecutor + ProjectCheckpoints).
 *
 * Ensures the AI Agent never corrupts multi-file projects:
 * - readFile() returns numbered lines + MD5 hash
 * - writeFile() creates an automatic checkpoint & verifies expectedHash if provided
 * - editFile() performs exact search-and-replace + automatic checkpoint
 * - restoreCheckpoint() rolls back any file to a previous snapshot
 */
object AntigravityFileAgent {

    fun getWorkspaceRoot(context: Context): File =
        File(context.filesDir, "antigravity_workspace").apply {
            if (!exists()) mkdirs()
        }

    private fun getCheckpointsDir(context: Context): File =
        File(context.filesDir, "antigravity_checkpoints").apply {
            if (!exists()) mkdirs()
        }

    private fun resolveSafePath(context: Context, relativePath: String): File {
        val root = getWorkspaceRoot(context).canonicalFile
        val clean = relativePath.trim().trimStart('/').ifBlank { "index.html" }
        val target = File(root, clean).canonicalFile
        require(target.path == root.path || target.path.startsWith(root.path + File.separator)) {
            "Security block: path escapes workspace root ($relativePath)"
        }
        return target
    }

    private fun md5Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun createCheckpointLocked(context: Context, file: File): String {
        if (!file.exists() || !file.isFile) return ""
        val root = getWorkspaceRoot(context).canonicalFile
        val rel = file.canonicalFile.relativeTo(root).path
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val safeRel = rel.replace('/', '_').replace('\\', '_')
        val cpName = "${stamp}__${safeRel}"
        val cpFile = File(getCheckpointsDir(context), cpName)
        file.copyTo(cpFile, overwrite = true)
        return cpName
    }

    fun listFiles(context: Context): String {
        val root = getWorkspaceRoot(context)
        val all = root.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(root).path to it.length() }
            .sortedBy { it.first }
            .toList()
        if (all.isEmpty()) return "Workspace is empty (${root.absolutePath})"
        return buildString {
            appendLine("Workspace files (${all.size}):")
            all.forEach { (p, size) -> appendLine("- $p ($size bytes)") }
        }.trim()
    }

    fun readFile(context: Context, path: String, startLine: Int = 1, endLine: Int = 250): String = runCatching {
        val file = resolveSafePath(context, path)
        if (!file.exists()) return "File not found: $path"
        val raw = file.readText()
        val hash = md5Hex(raw.toByteArray())
        val lines = raw.lines()
        val s = startLine.coerceIn(1, lines.size.coerceAtLeast(1))
        val e = endLine.coerceIn(s, lines.size.coerceAtLeast(s))
        buildString {
            appendLine("FILE: $path | HASH: $hash | LINES: $s..$e of ${lines.size}")
            for (i in s..e) {
                appendLine("$i: ${lines[i - 1]}")
            }
        }.trim()
    }.getOrElse { "Read error: ${it.message}" }

    fun writeFile(context: Context, path: String, content: String, expectedHash: String = ""): String = runCatching {
        val file = resolveSafePath(context, path)
        if (file.exists() && expectedHash.isNotBlank()) {
            val currentHash = md5Hex(file.readText().toByteArray())
            if (!currentHash.equals(expectedHash.trim(), ignoreCase = true)) {
                return "REJECTED: Hash mismatch for $path (expected=$expectedHash, actual=$currentHash). Call workspace_read first."
            }
        }
        val cpId = if (file.exists()) createCheckpointLocked(context, file) else ""
        file.parentFile?.mkdirs()
        file.writeText(content)
        val newHash = md5Hex(content.toByteArray())
        buildString {
            append("✅ Written $path (${content.length} chars, new_hash=$newHash)")
            if (cpId.isNotBlank()) append(" [checkpoint=$cpId]")
        }
    }.getOrElse { "Write error: ${it.message}" }

    fun editFile(context: Context, path: String, target: String, replacement: String): String = runCatching {
        val file = resolveSafePath(context, path)
        if (!file.exists()) return "File not found: $path"
        if (target.isEmpty()) return "Edit error: target string cannot be empty"
        val raw = file.readText()
        val firstIdx = raw.indexOf(target)
        if (firstIdx < 0) return "REJECTED: Target text not found in $path. Call workspace_read first."
        val secondIdx = raw.indexOf(target, firstIdx + target.length)
        if (secondIdx >= 0) return "REJECTED: Target text matches multiple locations in $path. Provide more surrounding context."
        val cpId = createCheckpointLocked(context, file)
        val updated = raw.replaceFirst(target, replacement)
        file.writeText(updated)
        val newHash = md5Hex(updated.toByteArray())
        "✅ Edited $path (new_hash=$newHash) [checkpoint=$cpId]"
    }.getOrElse { "Edit error: ${it.message}" }

    fun grepFiles(context: Context, query: String): String {
        val q = query.trim()
        if (q.isBlank()) return "Query cannot be empty"
        val root = getWorkspaceRoot(context)
        val matches = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.length() < 512 * 1024 }.forEach { f ->
            val rel = f.relativeTo(root).path
            f.readLines().forEachIndexed { idx, line ->
                if (line.contains(q, ignoreCase = true) && matches.size < 60) {
                    matches.add("$rel:${idx + 1}: ${line.trim().take(120)}")
                }
            }
        }
        return if (matches.isEmpty()) "No matches for '$q'" else matches.joinToString("\n")
    }

    fun listCheckpoints(context: Context): List<WorkspaceCheckpoint> {
        val dir = getCheckpointsDir(context)
        return dir.listFiles()
            ?.filter { it.isFile }
            ?.sortedByDescending { it.lastModified() }
            ?.take(30)
            ?.map { f ->
                val parts = f.name.split("__", limit = 2)
                WorkspaceCheckpoint(
                    id = f.name,
                    timestampLabel = parts.getOrNull(0).orEmpty(),
                    fileName = parts.getOrNull(1)?.replace('_', '/').orEmpty(),
                    backupFile = f
                )
            }
            .orEmpty()
    }

    fun restoreCheckpoint(context: Context, checkpointId: String): String = runCatching {
        val cpFile = File(getCheckpointsDir(context), checkpointId.trim())
        if (!cpFile.exists()) return "Checkpoint not found: $checkpointId"
        val parts = cpFile.name.split("__", limit = 2)
        val targetName = parts.getOrNull(1)?.ifBlank { "index.html" } ?: "index.html"
        val dest = resolveSafePath(context, targetName)
        cpFile.copyTo(dest, overwrite = true)
        "✅ Restored $targetName from checkpoint $checkpointId"
    }.getOrElse { "Restore error: ${it.message}" }
}
