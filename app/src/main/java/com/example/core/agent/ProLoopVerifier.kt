package com.example.core.agent

import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkType
import org.json.JSONArray
import org.json.JSONObject

data class LoopAuditResult(
    val completionPercent: Int,
    val isProReady: Boolean,
    val missingFeatures: List<String>,
    val brokenIssues: List<String>,
    val filesToFixOrAdd: List<PlannedFileSpec>
)

object ProLoopVerifier {

    const val PRO_ARCHITECTURE_DIRECTIVE =
        "PRO EDITION MODE ACTIVE: Build a complete, commercial-grade Pro version of the application. " +
            "Implement 100% of every requested feature with zero stubs, zero TODO/FIXME placeholders, full input validation, " +
            "proper loading/empty/error UI states, polished modern design system, clean modular architecture, and automated unit/component tests."

    fun findMissingPlannedFiles(
        planned: List<PlannedFileSpec>,
        existingPaths: List<String>
    ): List<PlannedFileSpec> {
        val existingSet = existingPaths.map { it.trim().trimStart('/') }.toSet()
        return planned.filter { it.path.trim().trimStart('/') !in existingSet }
    }

    fun buildAuditPrompt(
        projectName: String,
        framework: FrameworkType,
        userPrompt: String,
        fileContents: Map<String, String>,
        diagnostics: List<BuildDiagnostic>,
        missingPlannedPaths: List<String>,
        symbolSummary: String = "",
        qualitySummaryBullets: List<String> = emptyList()
    ): String = buildString {
        append("You are auditing project '$projectName' (${framework.displayName}) in Autonomous Pro Loop Mode.\n")
        append("Original User Request:\n").append(userPrompt).append("\n\n")
        append(ProjectScaffolder.proGuidelinesFor(framework)).append("\n\n")

        if (missingPlannedPaths.isNotEmpty()) {
            append("Missing planned files not yet on disk:\n")
            missingPlannedPaths.forEach { append("- $it\n") }
            append("\n")
        }

        if (qualitySummaryBullets.isNotEmpty()) {
            append("Automated Pro Quality Check:\n")
            qualitySummaryBullets.forEach { append("- $it\n") }
            append("\n")
        }

        if (symbolSummary.isNotBlank()) {
            append("Indexed Workspace Symbols & Contracts:\n")
            append(symbolSummary).append("\n\n")
        }

        val errors = diagnostics.filter { it.severity == DiagnosticSeverity.ERROR }
        val warnings = diagnostics.filter { it.severity == DiagnosticSeverity.WARNING }
        append("Static Analysis & Cross-File Checks: ${errors.size} errors, ${warnings.size} warnings.\n")
        (errors + warnings).take(14).forEach { d ->
            append("- [${d.severity.name}] ${d.filePath}:${d.line} -> ${d.message}\n")
        }
        append("\n")

        append("Current Workspace Files (${fileContents.size} inspected):\n")
        fileContents.entries.forEach { (path, content) ->
            append("--- $path ---\n")
            append(content.take(2600)).append("\n\n")
        }

        append(
            """
            Verify rigorously:
            1. Is 100% of what the user asked for completely implemented and wired end-to-end?
            2. Are all imports, routes, models, UI interactions, persistence/APIs, and edge-case states working without errors or TODO stubs?
            3. Does the app meet Pro Edition quality (rich functionality, polished layout, validation, error handling, tests)?

            Return ONLY a valid JSON object (no markdown fences):
            {
              "completionPercent": 0 to 100,
              "isProReady": true or false,
              "missingFeatures": ["short list of missing user-requested features or Pro polish gaps"],
              "brokenIssues": ["short list of syntax, wiring, import, or runtime bugs"],
              "filesToCreateOrUpdate": [
                {"path": "relative/path.ext", "purpose": "exact work needed to complete or fix this file", "category": "config|core|api|ui|test"}
              ]
            }
            If everything is 100% complete, Pro-ready, and error-free, set completionPercent=100, isProReady=true, and filesToCreateOrUpdate=[].
            """.trimIndent()
        )
    }

    fun parseAuditResponse(raw: String): LoopAuditResult {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        val slice = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned

        return runCatching {
            val obj = JSONObject(slice)
            val pct = obj.optInt("completionPercent", 85).coerceIn(0, 100)
            val proReady = obj.optBoolean("isProReady", pct >= 100)
            val missing = parseStringArray(obj.optJSONArray("missingFeatures"))
            val broken = parseStringArray(obj.optJSONArray("brokenIssues"))
            val filesArr = obj.optJSONArray("filesToCreateOrUpdate") ?: JSONArray()
            val files = (0 until filesArr.length()).mapNotNull { i ->
                val item = filesArr.optJSONObject(i) ?: return@mapNotNull null
                val path = item.optString("path").trim().trimStart('/')
                if (path.isBlank()) null else PlannedFileSpec(
                    path = path,
                    purpose = item.optString("purpose", "Complete & fix implementation").ifBlank { "Complete & fix implementation" },
                    category = item.optString("category", "core").ifBlank { "core" }
                )
            }
            LoopAuditResult(
                completionPercent = pct,
                isProReady = proReady && missing.isEmpty() && broken.isEmpty() && files.isEmpty(),
                missingFeatures = missing,
                brokenIssues = broken,
                filesToFixOrAdd = files
            )
        }.getOrElse {
            LoopAuditResult(
                completionPercent = 90,
                isProReady = false,
                missingFeatures = emptyList(),
                brokenIssues = emptyList(),
                filesToFixOrAdd = emptyList()
            )
        }
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { idx ->
            arr.optString(idx).trim().takeIf { it.isNotEmpty() }
        }
    }
}
