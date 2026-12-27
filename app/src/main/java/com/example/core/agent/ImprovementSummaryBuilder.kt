package com.example.core.agent

import com.valdevra.sdk.codegen.ZeroTokenRunReport

enum class ImprovementChangeKind(val label: String) {
    ADDED("Added"),
    MODIFIED("Modified"),
    DELETED("Deleted")
}

data class FileChangeStat(
    val path: String,
    val kind: ImprovementChangeKind,
    val linesAdded: Int,
    val linesRemoved: Int
)

/**
 * Pure, deterministic helper that distinguishes follow-up improvement requests from pure Q&A,
 * computes real before/after workspace file deltas, and formats structured improvement reports
 * so users always see exact proof of what was improved after every follow-up message.
 */
object ImprovementSummaryBuilder {

    private val pureQuestionPrefixes = listOf(
        "what ", "what's ", "why ", "how ", "when ", "where ", "who ", "which ",
        "explain ", "describe ", "tell me ", "can you explain", "summarize ", "list "
    )

    private val improvementKeywords = listOf(
        "improve", "better", "upgrade", "enhance", "polish", "refine", "optimize",
        "refactor", "redesign", "fix", "repair", "debug", "resolve", "clean up",
        "cleanup", "add ", "create ", "implement", "build ", "update ", "change ",
        "modify", "replace", "remove ", "delete ", "rename", "style", "theme",
        "dark mode", "light mode", "animation", "search", "filter", "validation",
        "accessibility", "responsive", "performance", "security", "test", "make it",
        "make the", "make this", "more smart", "production ready", "harden"
    )

    /**
     * Returns true when a follow-up message in an active project intends code changes/improvements
     * rather than read-only Q&A.
     */
    fun isLikelyImprovementIntent(prompt: String): Boolean {
        val lower = prompt.trim().lowercase()
        if (lower.isEmpty()) return false
        val hasActionKeyword = improvementKeywords.any { it in lower }
        val startsLikeQuestion = pureQuestionPrefixes.any { lower.startsWith(it) } || lower.endsWith("?")
        return when {
            startsLikeQuestion && !hasActionKeyword -> false
            startsLikeQuestion && listOf("improve", "fix", "add ", "update ", "upgrade", "refactor", "change ").none { it in lower } -> false
            else -> hasActionKeyword
        }
    }

    /**
     * Computes real per-file additions, modifications, and deletions with approximate line deltas
     * from before/after content snapshots.
     */
    fun computeFileChanges(
        beforeFiles: Map<String, String>,
        afterFiles: Map<String, String>,
        touchedPaths: Collection<String> = emptyList(),
        deletedPaths: Collection<String> = emptyList()
    ): List<FileChangeStat> {
        val results = mutableListOf<FileChangeStat>()
        val deletedSet = deletedPaths.toSet()
        val candidatePaths = (beforeFiles.keys + afterFiles.keys + touchedPaths + deletedSet).toSortedSet()

        candidatePaths.forEach { path ->
            val before = beforeFiles[path]
            val after = afterFiles[path]
            when {
                path in deletedSet || (before != null && after == null) -> {
                    val removed = before?.lines()?.size ?: 0
                    results.add(FileChangeStat(path, ImprovementChangeKind.DELETED, 0, removed))
                }
                before == null && after != null -> {
                    val added = if (after.isEmpty()) 0 else after.lines().size
                    results.add(FileChangeStat(path, ImprovementChangeKind.ADDED, added, 0))
                }
                before != null && after != null && before != after -> {
                    val (added, removed) = countLineDelta(before, after)
                    results.add(FileChangeStat(path, ImprovementChangeKind.MODIFIED, added, removed))
                }
            }
        }
        return results
    }

    private fun countLineDelta(before: String, after: String): Pair<Int, Int> {
        val beforeLines = before.lines().groupingBy { it }.eachCount().toMutableMap()
        var added = 0
        after.lines().forEach { line ->
            val remaining = beforeLines[line] ?: 0
            if (remaining > 0) {
                beforeLines[line] = remaining - 1
            } else {
                added++
            }
        }
        val removed = beforeLines.values.sum()
        return added to removed
    }

    /**
     * Appends a factual, verified improvement report underneath the AI's plain-language reply.
     */
    fun buildAiImprovementReport(
        fileChanges: List<FileChangeStat>,
        beforeQuality: Int,
        afterQuality: Int,
        beforeErrors: Int,
        afterErrors: Int,
        beforeWarnings: Int,
        afterWarnings: Int,
        autoRepairs: Int,
        syncedEnvCount: Int,
        syncedEndpoints: Int,
        loopPasses: Int,
        usedAutoRetry: Boolean
    ): String = buildString {
        append("### Verified Improvement Report\n")
        val scoreDelta = afterQuality - beforeQuality
        val scoreDeltaText = when {
            scoreDelta > 0 -> " (+$scoreDelta)"
            scoreDelta < 0 -> " ($scoreDelta)"
            else -> ""
        }
        append("- **Quality score:** $beforeQuality → **$afterQuality/100**$scoreDeltaText\n")
        append("- **Static errors:** $beforeErrors → **$afterErrors**")
        append(" · **Warnings:** $beforeWarnings → **$afterWarnings**\n")
        if (autoRepairs > 0) {
            append("- **Automatic repairs applied:** $autoRepairs\n")
        }
        if (loopPasses > 1) {
            append("- **Verification passes:** $loopPasses\n")
        }
        if (syncedEnvCount > 0 || syncedEndpoints > 0) {
            append("- **Metadata synced:** $syncedEnvCount env key(s), $syncedEndpoints endpoint(s)\n")
        }
        if (usedAutoRetry) {
            append("- **Smart follow-up:** Automatically applied concrete file edits after refining the initial response.\n")
        }

        val added = fileChanges.filter { it.kind == ImprovementChangeKind.ADDED }
        val modified = fileChanges.filter { it.kind == ImprovementChangeKind.MODIFIED }
        val deleted = fileChanges.filter { it.kind == ImprovementChangeKind.DELETED }
        val totalLinesAdded = fileChanges.sumOf { it.linesAdded }
        val totalLinesRemoved = fileChanges.sumOf { it.linesRemoved }

        if (fileChanges.isNotEmpty()) {
            append("- **Files changed:** ${fileChanges.size} ")
            append("(${added.size} added, ${modified.size} modified, ${deleted.size} deleted · **+$totalLinesAdded / -$totalLinesRemoved lines**)\n\n")
            fileChanges.take(14).forEach { stat ->
                val shortPath = stat.path.substringAfterLast('/')
                val delta = when (stat.kind) {
                    ImprovementChangeKind.ADDED -> "+${stat.linesAdded} lines"
                    ImprovementChangeKind.DELETED -> "-${stat.linesRemoved} lines"
                    ImprovementChangeKind.MODIFIED -> "+${stat.linesAdded} / -${stat.linesRemoved}"
                }
                append("- **${stat.kind.label}:** `$shortPath` ($delta) — `${stat.path}`\n")
            }
            if (fileChanges.size > 14) {
                append("- _…and ${fileChanges.size - 14} more file(s) (open Files or Preview to inspect all)._\n")
            }
        }
        append("\n_Restore points were saved automatically so you can roll back anytime, or tap **Preview** above to inspect your updated app live._")
    }.trim()

    /**
     * Formats a detailed, honest report for local deterministic zero-token repair & improve runs.
     */
    fun buildLocalZeroTokenImprovementReport(
        projectName: String,
        userPrompt: String,
        repairReport: ZeroTokenRunReport?,
        improveReport: ZeroTokenRunReport
    ): String = buildString {
        val allAdded = (repairReport?.addedPaths.orEmpty() + improveReport.addedPaths).distinct()
        val allUpdated = (repairReport?.updatedPaths.orEmpty() + improveReport.updatedPaths).distinct()
        val allRepairs = buildMap<String, List<String>> {
            repairReport?.repairedFiles?.forEach { (k, v) -> put(k, v) }
            improveReport.repairedFiles.forEach { (k, v) ->
                put(k, ((get(k).orEmpty()) + v).distinct())
            }
        }
        val allImprovements = (repairReport?.improvementsApplied.orEmpty() + improveReport.improvementsApplied).distinct()
        val allHardening = (repairReport?.productionHardening.orEmpty() + improveReport.productionHardening).distinct()
        val beforeGate = repairReport?.qualityGateBefore ?: improveReport.qualityGateBefore
        val afterGate = improveReport.qualityGateAfter
        val totalChanges = (allAdded + allUpdated).distinct().size

        if (totalChanges > 0) {
            append("Automatically repaired and improved **$projectName** locally (0 AI tokens — deterministic engine, not AI-generated).\n\n")
        } else {
            append("Checked **$projectName** locally (0 AI tokens — deterministic engine, not AI-generated): all built-in automated checks are already polished with no extra deterministic fixes remaining.\n\n")
        }

        append("### Verified Local Improvement Report\n")
        if (beforeGate != null) {
            append("- **Quality Gate:** ${beforeGate.passedCount}/${beforeGate.totalCount} → **${afterGate.passedCount}/${afterGate.totalCount}** checks\n")
        } else {
            append("- **Quality Gate:** **${afterGate.passedCount}/${afterGate.totalCount}** checks\n")
        }
        append("- **Security audit:** **${if (improveReport.securityPassed) "Passed" else "${improveReport.securityFindingsCount} note(s)"}**\n")
        append("- **Files changed:** $totalChanges (${allAdded.size} added, ${allUpdated.size} updated)\n")

        if (allImprovements.isNotEmpty()) {
            append("\n**What was improved**\n")
            allImprovements.forEach { item -> append("- $item\n") }
        }
        if (allHardening.isNotEmpty()) {
            append("\n**Policy & build hardening**\n")
            allHardening.forEach { item -> append("- $item\n") }
        }
        if (allRepairs.isNotEmpty()) {
            append("\n**Code repairs applied**\n")
            allRepairs.entries.take(10).forEach { (path, fixes) ->
                append("- `${path.substringAfterLast('/')}`: ${fixes.joinToString(", ")}\n")
            }
        }
        if (allAdded.isNotEmpty() || allUpdated.isNotEmpty()) {
            append("\n**Files touched**\n")
            allAdded.take(8).forEach { append("- **Added:** `$it`\n") }
            allUpdated.take(8).forEach { append("- **Updated:** `$it`\n") }
        }
        if (improveReport.inferredDependencies.isNotEmpty()) {
            append("\n**Dependencies verified:** ${improveReport.inferredDependencies.take(6).joinToString(", ")}\n")
        }
        if (userPrompt.isNotBlank() && totalChanges == 0) {
            append("\nFor custom prompt-specific features like _\"${userPrompt.take(80)}\"_, tap **Setup** in the chat bar to add an API key or download an offline AI model right inside chat.")
        } else {
            append("\n_Tap **Preview** above to inspect your app live, or add an API key / offline model in **Setup** anytime for custom AI-written features._")
        }
    }.trim()
}
