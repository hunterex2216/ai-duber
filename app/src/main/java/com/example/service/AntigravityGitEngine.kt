package com.example.service

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class GitFileChangeType(val badge: String) {
    MODIFIED("M"),
    ADDED("A"),
    UNTRACKED("?"),
    DELETED("D")
}

data class GitFileStatus(
    val path: String,
    val changeType: GitFileChangeType,
    val isStaged: Boolean
)

data class GitCommitRecord(
    val hash: String,
    val shortHash: String,
    val branch: String,
    val message: String,
    val timestampMs: Long,
    val timestampLabel: String,
    val filesChanged: Int,
    val snapshotBlobs: Map<String, String> = emptyMap() // path -> sha256 blob hash
)

data class WorkspaceGitState(
    val currentBranch: String = "main",
    val branches: List<String> = listOf("main"),
    val stagedFiles: List<GitFileStatus> = emptyList(),
    val unstagedFiles: List<GitFileStatus> = emptyList(),
    val commits: List<GitCommitRecord> = emptyList(),
    val statusByPath: Map<String, GitFileChangeType> = emptyMap(),
    val isAdbGitAvailable: Boolean = false,
    val lastMessage: String = ""
)

/**
 * Pure-Kotlin, Play-Policy compliant Workspace Git Engine (`filesDir/antigravity_git_repo`).
 *
 * Stores content-addressed SHA-256 object blobs, branches, staging index, and commit logs
 * completely outside the workspace folder so AI file tools and local preview servers never
 * collide with Git metadata. Also supports optional Wireless ADB `git` passthrough when bridged.
 */
object AntigravityGitEngine {

    private const val REPO_DIR_NAME = "antigravity_git_repo"
    private const val OBJECTS_DIR_NAME = "objects"
    private const val STATE_FILE_NAME = "repo_state.json"
    private const val MAX_TRACKED_FILE_BYTES = 256 * 1024

    private val _state = MutableStateFlow(WorkspaceGitState())
    val state: StateFlow<WorkspaceGitState> = _state.asStateFlow()

    private val lock = Any()
    private val timeFmt = SimpleDateFormat("MMM dd, HH:mm", Locale.US)

    private data class RepoDiskState(
        var currentBranch: String = "main",
        val branches: MutableMap<String, String> = mutableMapOf("main" to ""), // branch -> headCommitHash
        val stagedPaths: MutableSet<String> = linkedSetOf(),
        val commits: MutableList<GitCommitRecord> = mutableListOf()
    )

    private fun repoDir(context: Context): File =
        File(context.applicationContext.filesDir, REPO_DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun objectsDir(context: Context): File =
        File(repoDir(context), OBJECTS_DIR_NAME).apply { if (!exists()) mkdirs() }

    private fun stateFile(context: Context): File = File(repoDir(context), STATE_FILE_NAME)

    private fun sha256Hex(content: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(content.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun writeBlob(context: Context, content: String): String {
        val hash = sha256Hex(content)
        val blobFile = File(objectsDir(context), hash)
        if (!blobFile.exists()) {
            blobFile.writeText(content, StandardCharsets.UTF_8)
        }
        return hash
    }

    private fun readBlob(context: Context, hash: String?): String? {
        if (hash.isNullOrBlank()) return null
        if (!Regex("^[a-f0-9]{64}$").matches(hash)) return null
        val blobFile = File(objectsDir(context), hash)
        return if (blobFile.exists() && blobFile.isFile) {
            runCatching { blobFile.readText(StandardCharsets.UTF_8) }.getOrNull()
        } else null
    }

    private fun loadDiskState(context: Context): RepoDiskState {
        val file = stateFile(context)
        if (!file.exists()) return RepoDiskState()
        return runCatching {
            val json = JSONObject(file.readText(StandardCharsets.UTF_8))
            val disk = RepoDiskState(
                currentBranch = json.optString("currentBranch", "main").ifBlank { "main" }
            )
            disk.branches.clear()
            val branchesObj = json.optJSONObject("branches")
            if (branchesObj != null) {
                val keys = branchesObj.keys()
                while (keys.hasNext()) {
                    val b = keys.next()
                    disk.branches[b] = branchesObj.optString(b, "")
                }
            }
            if (disk.branches.isEmpty()) disk.branches["main"] = ""
            if (!disk.branches.containsKey(disk.currentBranch)) {
                disk.branches[disk.currentBranch] = ""
            }
            val stagedArr = json.optJSONArray("stagedPaths")
            if (stagedArr != null) {
                for (i in 0 until stagedArr.length()) {
                    val p = stagedArr.optString(i, "").trim()
                    if (p.isNotBlank()) disk.stagedPaths.add(p)
                }
            }
            val commitsArr = json.optJSONArray("commits")
            if (commitsArr != null) {
                for (i in 0 until commitsArr.length()) {
                    val obj = commitsArr.optJSONObject(i) ?: continue
                    val blobsObj = obj.optJSONObject("snapshotBlobs")
                    val blobs = linkedMapOf<String, String>()
                    if (blobsObj != null) {
                        val bKeys = blobsObj.keys()
                        while (bKeys.hasNext()) {
                            val p = bKeys.next()
                            blobs[p] = blobsObj.optString(p, "")
                        }
                    }
                    val ts = obj.optLong("timestampMs", 0L)
                    val hash = obj.optString("hash", "")
                    if (hash.isNotBlank()) {
                        disk.commits.add(
                            GitCommitRecord(
                                hash = hash,
                                shortHash = hash.take(7),
                                branch = obj.optString("branch", "main"),
                                message = obj.optString("message", ""),
                                timestampMs = ts,
                                timestampLabel = synchronized(timeFmt) { timeFmt.format(Date(ts)) },
                                filesChanged = obj.optInt("filesChanged", blobs.size),
                                snapshotBlobs = blobs
                            )
                        )
                    }
                }
            }
            disk
        }.getOrElse { RepoDiskState() }
    }

    private fun saveDiskState(context: Context, disk: RepoDiskState) {
        val json = JSONObject().apply {
            put("currentBranch", disk.currentBranch)
            put("branches", JSONObject().apply {
                disk.branches.forEach { (k, v) -> put(k, v) }
            })
            put("stagedPaths", JSONArray().apply {
                disk.stagedPaths.forEach { put(it) }
            })
            put("commits", JSONArray().apply {
                disk.commits.take(120).forEach { c ->
                    put(JSONObject().apply {
                        put("hash", c.hash)
                        put("branch", c.branch)
                        put("message", c.message)
                        put("timestampMs", c.timestampMs)
                        put("filesChanged", c.filesChanged)
                        put("snapshotBlobs", JSONObject().apply {
                            c.snapshotBlobs.forEach { (p, h) -> put(p, h) }
                        })
                    })
                }
            })
        }
        val target = stateFile(context)
        val tmp = File(target.parentFile, "$STATE_FILE_NAME.tmp")
        tmp.writeText(json.toString(), StandardCharsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(json.toString(), StandardCharsets.UTF_8)
            tmp.delete()
        }
    }

    private fun scanWorkspaceContents(context: Context): Map<String, String> {
        val entries = AntigravityRuntimeManager.listAllWorkspaceFilesRecursive(context, maxEntries = 200)
        val out = linkedMapOf<String, String>()
        for (entry in entries) {
            if (entry.isDirectory || entry.sizeBytes > MAX_TRACKED_FILE_BYTES) continue
            val (ok, text) = AntigravityRuntimeManager.readWorkspaceFile(context, entry.relativePath)
            if (ok) {
                out[entry.relativePath] = text
            }
        }
        return out
    }

    private fun headSnapshot(disk: RepoDiskState): Map<String, String> {
        val headHash = disk.branches[disk.currentBranch].orEmpty()
        if (headHash.isBlank()) return emptyMap()
        return disk.commits.firstOrNull { it.hash == headHash }?.snapshotBlobs ?: emptyMap()
    }

    fun refreshStatus(context: Context, messageOverride: String? = null): WorkspaceGitState {
        val appCtx = context.applicationContext
        return synchronized(lock) {
            val disk = loadDiskState(appCtx)
            val headBlobs = headSnapshot(disk)
            val liveFiles = scanWorkspaceContents(appCtx)

            val allPaths = (headBlobs.keys + liveFiles.keys).sorted()
            val stagedList = mutableListOf<GitFileStatus>()
            val unstagedList = mutableListOf<GitFileStatus>()
            val statusMap = linkedMapOf<String, GitFileChangeType>()

            val validChangedPaths = mutableSetOf<String>()

            for (path in allPaths) {
                val headHash = headBlobs[path]
                val liveContent = liveFiles[path]
                val liveHash = liveContent?.let { sha256Hex(it) }

                val change: GitFileChangeType? = when {
                    headHash == null && liveHash != null -> {
                        if (path in disk.stagedPaths) GitFileChangeType.ADDED else GitFileChangeType.UNTRACKED
                    }
                    headHash != null && liveHash == null -> GitFileChangeType.DELETED
                    headHash != null && liveHash != null && headHash != liveHash -> GitFileChangeType.MODIFIED
                    else -> null
                }

                if (change != null) {
                    validChangedPaths.add(path)
                    statusMap[path] = change
                    val isStaged = path in disk.stagedPaths
                    val item = GitFileStatus(path = path, changeType = change, isStaged = isStaged)
                    if (isStaged) stagedList.add(item) else unstagedList.add(item)
                }
            }

            // Prune stale staged paths that no longer differ from HEAD
            if (disk.stagedPaths.retainAll(validChangedPaths)) {
                saveDiskState(appCtx, disk)
            }

            val branchCommits = disk.commits
                .filter { it.branch == disk.currentBranch || disk.branches[disk.currentBranch] == it.hash }
                .sortedByDescending { it.timestampMs }

            val next = WorkspaceGitState(
                currentBranch = disk.currentBranch,
                branches = disk.branches.keys.sorted(),
                stagedFiles = stagedList,
                unstagedFiles = unstagedList,
                commits = branchCommits,
                statusByPath = statusMap,
                isAdbGitAvailable = AntigravityAdbBridge.isConnected(),
                lastMessage = messageOverride ?: _state.value.lastMessage
            )
            _state.value = next
            next
        }
    }

    fun stageFile(context: Context, path: String) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val disk = loadDiskState(appCtx)
            disk.stagedPaths.add(path)
            saveDiskState(appCtx, disk)
        }
        refreshStatus(appCtx, "Staged $path")
    }

    fun unstageFile(context: Context, path: String) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val disk = loadDiskState(appCtx)
            disk.stagedPaths.remove(path)
            saveDiskState(appCtx, disk)
        }
        refreshStatus(appCtx, "Unstaged $path")
    }

    fun stageAll(context: Context) {
        val appCtx = context.applicationContext
        val current = refreshStatus(appCtx)
        synchronized(lock) {
            val disk = loadDiskState(appCtx)
            current.unstagedFiles.forEach { disk.stagedPaths.add(it.path) }
            saveDiskState(appCtx, disk)
        }
        refreshStatus(appCtx, "Staged all changes")
    }

    fun unstageAll(context: Context) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val disk = loadDiskState(appCtx)
            disk.stagedPaths.clear()
            saveDiskState(appCtx, disk)
        }
        refreshStatus(appCtx, "Unstaged all files")
    }

    fun discardFileChanges(context: Context, path: String): String {
        val appCtx = context.applicationContext
        val msg = synchronized(lock) {
            val disk = loadDiskState(appCtx)
            val headBlobs = headSnapshot(disk)
            val headHash = headBlobs[path]
            disk.stagedPaths.remove(path)
            saveDiskState(appCtx, disk)
            if (headHash == null) {
                val deleted = AntigravityRuntimeManager.deleteWorkspacePath(appCtx, path)
                if (deleted) "Removed untracked file $path" else "Failed to remove $path"
            } else {
                val restored = readBlob(appCtx, headHash) ?: ""
                val written = AntigravityRuntimeManager.writeWorkspaceFile(appCtx, path, restored)
                if (written != null) "Restored $path to HEAD" else "Failed to restore $path"
            }
        }
        refreshStatus(appCtx, msg)
        return msg
    }

    fun computeFileDiff(context: Context, path: String): FileDiffArtifact {
        val appCtx = context.applicationContext
        return synchronized(lock) {
            val disk = loadDiskState(appCtx)
            val headHash = headSnapshot(disk)[path]
            val oldText = readBlob(appCtx, headHash)
            val (ok, liveText) = AntigravityRuntimeManager.readWorkspaceFile(appCtx, path)
            val newText = if (ok) liveText else ""
            AntigravityChatArtifacts.computeUnifiedDiff(
                filePath = path,
                oldText = oldText,
                newText = newText
            )
        }
    }

    fun commit(context: Context, rawMessage: String): Pair<Boolean, String> {
        val cleanMsg = rawMessage.trim()
        if (cleanMsg.isBlank()) return Pair(false, "Enter a commit message first.")
        val appCtx = context.applicationContext
        val result = synchronized(lock) {
            val disk = loadDiskState(appCtx)
            val headBlobs = headSnapshot(disk).toMutableMap()
            val liveFiles = scanWorkspaceContents(appCtx)

            // If user didn't manually stage files, auto-stage all changed files so mobile workflow is frictionless
            val targetPaths = if (disk.stagedPaths.isNotEmpty()) {
                disk.stagedPaths.toSet()
            } else {
                val auto = mutableSetOf<String>()
                for (p in (headBlobs.keys + liveFiles.keys)) {
                    val hHash = headBlobs[p]
                    val lHash = liveFiles[p]?.let { sha256Hex(it) }
                    if (hHash != lHash) auto.add(p)
                }
                auto
            }

            if (targetPaths.isEmpty()) {
                return@synchronized Pair(false, "Nothing to commit — working tree clean.")
            }

            var changedCount = 0
            for (path in targetPaths) {
                val liveText = liveFiles[path]
                if (liveText == null) {
                    if (headBlobs.remove(path) != null) changedCount++
                } else {
                    val blobHash = writeBlob(appCtx, liveText)
                    if (headBlobs[path] != blobHash) {
                        headBlobs[path] = blobHash
                        changedCount++
                    }
                }
            }

            if (changedCount == 0) {
                disk.stagedPaths.clear()
                saveDiskState(appCtx, disk)
                return@synchronized Pair(false, "No staged changes differed from HEAD.")
            }

            val now = System.currentTimeMillis()
            val commitSeed = "${disk.currentBranch}|$now|$cleanMsg|${headBlobs.entries.sortedBy { it.key }.joinToString(";") { "${it.key}:${it.value}" }}"
            val commitHash = sha256Hex(commitSeed)

            val record = GitCommitRecord(
                hash = commitHash,
                shortHash = commitHash.take(7),
                branch = disk.currentBranch,
                message = cleanMsg,
                timestampMs = now,
                timestampLabel = synchronized(timeFmt) { timeFmt.format(Date(now)) },
                filesChanged = changedCount,
                snapshotBlobs = headBlobs.toMap()
            )
            disk.commits.add(0, record)
            disk.branches[disk.currentBranch] = commitHash
            disk.stagedPaths.clear()
            saveDiskState(appCtx, disk)
            Pair(true, "Committed [${record.shortHash}] $cleanMsg ($changedCount file${if (changedCount == 1) "" else "s"})")
        }
        refreshStatus(appCtx, result.second)
        return result
    }

    fun createOrSwitchBranch(context: Context, rawBranchName: String): Pair<Boolean, String> {
        val branch = rawBranchName.trim().replace(Regex("[^a-zA-Z0-9._/-]"), "-")
        if (branch.isBlank()) return Pair(false, "Enter a valid branch name.")
        val appCtx = context.applicationContext
        val result = synchronized(lock) {
            val disk = loadDiskState(appCtx)
            if (branch == disk.currentBranch) {
                return@synchronized Pair(true, "Already on branch '$branch'")
            }
            val isNew = !disk.branches.containsKey(branch)
            if (isNew) {
                val currentHead = disk.branches[disk.currentBranch].orEmpty()
                disk.branches[branch] = currentHead
                disk.currentBranch = branch
                saveDiskState(appCtx, disk)
                Pair(true, "Created & switched to branch '$branch'")
            } else {
                disk.currentBranch = branch
                disk.stagedPaths.clear()
                // Restore target branch HEAD snapshot if it has commits
                val targetBlobs = headSnapshot(disk)
                if (targetBlobs.isNotEmpty()) {
                    targetBlobs.forEach { (path, blobHash) ->
                        val text = readBlob(appCtx, blobHash)
                        if (text != null) {
                            AntigravityRuntimeManager.writeWorkspaceFile(appCtx, path, text)
                        }
                    }
                }
                saveDiskState(appCtx, disk)
                Pair(true, "Switched to branch '$branch'")
            }
        }
        refreshStatus(appCtx, result.second)
        return result
    }

    fun buildDriveSnapshotMarkdown(context: Context): String {
        val st = refreshStatus(context)
        return buildString {
            appendLine("# Antigravity Workspace Git Snapshot")
            appendLine("- Branch: `${st.currentBranch}`")
            appendLine("- Commits: ${st.commits.size}")
            appendLine("- Pending changes: ${st.stagedFiles.size + st.unstagedFiles.size}")
            appendLine()
            appendLine("## Recent Commits")
            st.commits.take(15).forEach { c ->
                appendLine("- `${c.shortHash}` (${c.timestampLabel}) — ${c.message} [${c.filesChanged} files]")
            }
            if (st.stagedFiles.isNotEmpty() || st.unstagedFiles.isNotEmpty()) {
                appendLine()
                appendLine("## Working Tree Changes")
                (st.stagedFiles + st.unstagedFiles).forEach { f ->
                    appendLine("- [${f.changeType.badge}] `${f.path}`${if (f.isStaged) " (staged)" else ""}")
                }
            }
        }
    }

    /**
     * Optional passthrough to native `git status -sb` over Wireless ADB when connected.
     */
    suspend fun queryAdbGitStatus(): String = withContext(Dispatchers.IO) {
        if (!AntigravityAdbBridge.isConnected()) return@withContext ""
        val (ok, out) = AntigravityAdbBridge.execShell("git status -sb 2>&1 || true")
        if (ok) out.trim().take(600) else ""
    }
}
