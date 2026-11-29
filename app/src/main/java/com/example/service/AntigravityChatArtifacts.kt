package com.example.service

import kotlin.math.max

enum class DiffLineKind {
    CONTEXT,
    ADDED,
    REMOVED
}

data class DiffLine(
    val kind: DiffLineKind,
    val oldLineNo: Int?,
    val newLineNo: Int?,
    val text: String
)

enum class SubagentRole(val displayName: String) {
    PLANNER("Planner"),
    CODER("Coder"),
    SHELL_ADB("Shell/ADB"),
    BROWSER("Browser"),
    DRIVE_BRAIN("Drive Brain"),
    VOICE_BRIDGE("Voice")
}

enum class SubagentStatus {
    RUNNING,
    DONE,
    BLOCKED,
    FAILED
}

data class SubagentEvent(
    val id: String,
    val role: SubagentRole,
    val toolName: String,
    val status: SubagentStatus,
    val latencyMs: Long = 0L,
    val detail: String = ""
)

data class FileDiffArtifact(
    val filePath: String,
    val isNewFile: Boolean,
    val addedCount: Int,
    val removedCount: Int,
    val lines: List<DiffLine>,
    val previousContent: String? = null
)

data class AgentStepTrace(
    val stepIndex: Int,
    val thought: String,
    val toolName: String,
    val argsSummary: String,
    val observation: String
)

data class AgentChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val timestamp: String,
    val modelUsed: String = "",
    val steps: List<AgentStepTrace> = emptyList(),
    val diffs: List<FileDiffArtifact> = emptyList(),
    val mermaidBlocks: List<String> = emptyList(),
    val isStreaming: Boolean = false,
    val streamingThought: String = "",
    val subagents: List<SubagentEvent> = emptyList()
)

/**
 * Pure Kotlin unified git-style line diff engine & dynamic chat artifact extractor
 * (diffs, Mermaid diagrams, and fenced code blocks) for the AntiGem-grade Agent Workspace.
 */
object AntigravityChatArtifacts {

    private const val MAX_DIFF_LINES_FOR_LCS = 400
    private const val MAX_RENDERED_DIFF_ROWS = 180

    /**
     * Computes a real line-by-line unified diff between [oldText] and [newText].
     */
    fun computeUnifiedDiff(
        filePath: String,
        oldText: String?,
        newText: String
    ): FileDiffArtifact {
        val isNew = oldText == null
        val newLines = if (newText.isEmpty()) emptyList() else newText.replace("\r\n", "\n").split('\n')
        if (oldText == null) {
            val added = newLines.take(MAX_RENDERED_DIFF_ROWS).mapIndexed { idx, line ->
                DiffLine(DiffLineKind.ADDED, null, idx + 1, line)
            }
            return FileDiffArtifact(
                filePath = filePath,
                isNewFile = true,
                addedCount = newLines.size,
                removedCount = 0,
                lines = added,
                previousContent = null
            )
        }

        val oldLines = if (oldText.isEmpty()) emptyList() else oldText.replace("\r\n", "\n").split('\n')
        val rawDiff = if (oldLines.size <= MAX_DIFF_LINES_FOR_LCS && newLines.size <= MAX_DIFF_LINES_FOR_LCS) {
            computeLcsDiff(oldLines, newLines)
        } else {
            computePrefixSuffixDiff(oldLines, newLines)
        }

        val addedCount = rawDiff.count { it.kind == DiffLineKind.ADDED }
        val removedCount = rawDiff.count { it.kind == DiffLineKind.REMOVED }

        // Keep changed hunks with 2 lines of surrounding context so diffs stay crisp & readable
        val keepMask = BooleanArray(rawDiff.size)
        for (i in rawDiff.indices) {
            if (rawDiff[i].kind != DiffLineKind.CONTEXT) {
                val from = max(0, i - 2)
                val to = minOf(rawDiff.lastIndex, i + 2)
                for (j in from..to) keepMask[j] = true
            }
        }
        val filtered = ArrayList<DiffLine>()
        for (i in rawDiff.indices) {
            if (keepMask[i]) {
                filtered.add(rawDiff[i])
                if (filtered.size >= MAX_RENDERED_DIFF_ROWS) break
            }
        }

        return FileDiffArtifact(
            filePath = filePath,
            isNewFile = isNew,
            addedCount = addedCount,
            removedCount = removedCount,
            lines = filtered,
            previousContent = oldText
        )
    }

    private fun computeLcsDiff(oldLines: List<String>, newLines: List<String>): List<DiffLine> {
        val n = oldLines.size
        val m = newLines.size
        val dp = Array(n + 1) { IntArray(m + 1) }

        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (oldLines[i] == newLines[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    max(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }

        val out = ArrayList<DiffLine>(n + m)
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                oldLines[i] == newLines[j] -> {
                    out.add(DiffLine(DiffLineKind.CONTEXT, i + 1, j + 1, oldLines[i]))
                    i++
                    j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    out.add(DiffLine(DiffLineKind.REMOVED, i + 1, null, oldLines[i]))
                    i++
                }
                else -> {
                    out.add(DiffLine(DiffLineKind.ADDED, null, j + 1, newLines[j]))
                    j++
                }
            }
        }
        while (i < n) {
            out.add(DiffLine(DiffLineKind.REMOVED, i + 1, null, oldLines[i]))
            i++
        }
        while (j < m) {
            out.add(DiffLine(DiffLineKind.ADDED, null, j + 1, newLines[j]))
            j++
        }
        return out
    }

    private fun computePrefixSuffixDiff(oldLines: List<String>, newLines: List<String>): List<DiffLine> {
        var prefix = 0
        while (prefix < oldLines.size && prefix < newLines.size && oldLines[prefix] == newLines[prefix]) {
            prefix++
        }
        var oldEnd = oldLines.lastIndex
        var newEnd = newLines.lastIndex
        while (oldEnd >= prefix && newEnd >= prefix && oldLines[oldEnd] == newLines[newEnd]) {
            oldEnd--
            newEnd--
        }

        val out = ArrayList<DiffLine>()
        for (k in max(0, prefix - 2) until prefix) {
            out.add(DiffLine(DiffLineKind.CONTEXT, k + 1, k + 1, oldLines[k]))
        }
        for (k in prefix..oldEnd) {
            out.add(DiffLine(DiffLineKind.REMOVED, k + 1, null, oldLines[k]))
        }
        for (k in prefix..newEnd) {
            out.add(DiffLine(DiffLineKind.ADDED, null, k + 1, newLines[k]))
        }
        val suffixStartOld = oldEnd + 1
        val suffixStartNew = newEnd + 1
        val suffixCount = minOf(2, oldLines.size - suffixStartOld)
        for (offset in 0 until suffixCount) {
            out.add(
                DiffLine(
                    DiffLineKind.CONTEXT,
                    suffixStartOld + offset + 1,
                    suffixStartNew + offset + 1,
                    oldLines[suffixStartOld + offset]
                )
            )
        }
        return out
    }

    private val MERMAID_FENCE_REGEX = Regex("```mermaid\\s*\\n([\\s\\S]*?)```", RegexOption.IGNORE_CASE)

    /**
     * Extracts all fenced Mermaid diagrams from markdown/chat output.
     */
    fun extractMermaidBlocks(text: String): List<String> {
        if (!text.contains("```mermaid", ignoreCase = true)) return emptyList()
        return MERMAID_FENCE_REGEX.findAll(text)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotBlank() }
            .toList()
    }
}
