package com.valdevra.sdk.codegen

import com.valdevra.sdk.core.ValdevraSecurityPolicy
import com.valdevra.sdk.planner.ValdevraRequirementAnalyzer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/**
 * Execution tier used to tune prompt density, batch size, concurrency, sampling,
 * and KV-cache hygiene for free APIs, fast cloud models, and small on-device LiteRT-LM models.
 */
@Serializable
enum class GenerationTier(val label: String) {
    OFFLINE_SMALL("Offline / LiteRT-LM"),
    FREE_OR_FAST_CLOUD("Free / Fast Cloud"),
    PRO_CLOUD("Pro Cloud")
}

@Serializable
data class CodegenExecutionProfile(
    val tier: GenerationTier,
    val batchSize: Int,
    val maxParallelBatches: Int,
    val minPlanFiles: Int,
    val maxPlanFiles: Int,
    val contextBudgetChars: Int,
    val symbolBudgetChars: Int,
    val snippetCharsPerFile: Int,
    val maxOutputTokens: Int,
    val planMaxTokens: Int,
    val codeTemperature: Double,
    val planTemperature: Double,
    val transientRetries: Int,
    val retryBackoffMs: Long,
    val useFreshOfflineContext: Boolean,
    val minRequestSpacingMs: Long = 0L,
    val useCompactRepairWindow: Boolean = false
)

@Serializable
data class FastPlanContext(
    val tier: GenerationTier,
    val architectureTierLabel: String,
    val screens: List<String>,
    val models: List<String>,
    val compactSpecBlock: String
)

@Serializable
data class CodegenBuildTelemetry(
    val projectName: String,
    val tier: GenerationTier,
    val filesGenerated: Int,
    val durationMs: Long,
    val parallelBatches: Int,
    val qualityScore: Int,
    val gatePassed: Boolean,
    val autoRepairsApplied: Int = 0,
    val skeletonFilesAdded: Int = 0,
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
data class CodegenTelemetrySummary(
    val totalBuilds: Int = 0,
    val totalFilesGenerated: Int = 0,
    val totalAutoRepairs: Int = 0,
    val totalSkeletonFiles: Int = 0,
    val averageBuildMs: Long = 0L,
    val lastTier: String = "Idle",
    val lastQualityScore: Int? = null,
    val lastGatePassed: Boolean? = null
)

/**
 * High-speed code generation engine inside the Valdevra Android Studio SDK.
 * Optimizes deterministic requirement pre-analysis, batching, parallelism,
 * temperature/token tuning, JSON repair, and fallback output recovery so even
 * free rate-limited cloud APIs and compact on-device LiteRT-LM models produce
 * complete, clean, compilable apps quickly.
 */
class ValdevraCodegenEngine(
    private val securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy(),
    private val maxTelemetryRecords: Int = 50
) {
    private val _recentBuilds = MutableStateFlow<List<CodegenBuildTelemetry>>(emptyList())
    val recentBuilds: StateFlow<List<CodegenBuildTelemetry>> = _recentBuilds.asStateFlow()

    fun classifyTier(
        providerId: String,
        modelId: String,
        isOffline: Boolean = false,
        isLowEndDevice: Boolean = false
    ): GenerationTier {
        val prov = providerId.trim().lowercase()
        val model = modelId.trim().lowercase()
        if (isOffline || prov == "litert_offline" || model.endsWith(".litertlm")) {
            return GenerationTier.OFFLINE_SMALL
        }
        val isSmallOrFreeModel = listOf(
            ":free", "free", "flash-lite", "flash", "mini", "nano",
            "0.6b", "1b", "2b", "3b", "4b", "e2b", "e4b", "instant", "small", "7b", "8b",
            "gemma", "qwen", "llama-3.2", "phi-", "r1-distill", "codestral", "nemotron",
            "mistral-small", "gemini-2.0-flash"
        ).any { it in model }
        val isFastOrFreeProvider = prov in setOf("groq", "gemini_api", "deepseek", "openrouter")
        if (isLowEndDevice || isSmallOrFreeModel || isFastOrFreeProvider) {
            return GenerationTier.FREE_OR_FAST_CLOUD
        }
        return GenerationTier.PRO_CLOUD
    }

    fun profileFor(
        providerId: String,
        modelId: String,
        isOffline: Boolean = false,
        isLowEndDevice: Boolean = false,
        isProLoop: Boolean = false
    ): CodegenExecutionProfile {
        val tier = classifyTier(providerId, modelId, isOffline, isLowEndDevice)
        val prov = providerId.trim().lowercase()
        val freeRateSpacingMs = when (prov) {
            "groq" -> 250L
            "openrouter", "gemini_api" -> 350L
            else -> 120L
        }
        return when (tier) {
            GenerationTier.OFFLINE_SMALL -> CodegenExecutionProfile(
                tier = tier,
                batchSize = 1,
                maxParallelBatches = 1,
                minPlanFiles = 3,
                maxPlanFiles = if (isProLoop) 7 else 5,
                contextBudgetChars = 2_800,
                symbolBudgetChars = 700,
                snippetCharsPerFile = 900,
                maxOutputTokens = 2_048,
                planMaxTokens = 1_024,
                codeTemperature = 0.2,
                planTemperature = 0.1,
                transientRetries = 1,
                retryBackoffMs = 300L,
                useFreshOfflineContext = true,
                minRequestSpacingMs = 0L,
                useCompactRepairWindow = true
            )
            GenerationTier.FREE_OR_FAST_CLOUD -> CodegenExecutionProfile(
                tier = tier,
                batchSize = 2,
                maxParallelBatches = if (isLowEndDevice) 1 else 2,
                minPlanFiles = 5,
                maxPlanFiles = if (isProLoop) 12 else 8,
                contextBudgetChars = 6_400,
                symbolBudgetChars = 1_800,
                snippetCharsPerFile = 1_400,
                maxOutputTokens = 4_096,
                planMaxTokens = 2_048,
                codeTemperature = 0.25,
                planTemperature = 0.15,
                transientRetries = 2,
                retryBackoffMs = 850L,
                useFreshOfflineContext = true,
                minRequestSpacingMs = freeRateSpacingMs,
                useCompactRepairWindow = true
            )
            GenerationTier.PRO_CLOUD -> CodegenExecutionProfile(
                tier = tier,
                batchSize = 3,
                maxParallelBatches = if (isLowEndDevice) 1 else 3,
                minPlanFiles = 6,
                maxPlanFiles = if (isProLoop) 14 else 10,
                contextBudgetChars = 12_000,
                symbolBudgetChars = 3_200,
                snippetCharsPerFile = 2_000,
                maxOutputTokens = 6_144,
                planMaxTokens = 3_072,
                codeTemperature = 0.3,
                planTemperature = 0.15,
                transientRetries = 1,
                retryBackoffMs = 500L,
                useFreshOfflineContext = false,
                minRequestSpacingMs = 0L,
                useCompactRepairWindow = false
            )
        }
    }

    /**
     * Runs deterministic local requirement analysis (<1ms, zero LLM tokens) so even
     * compact/free models receive a razor-sharp blueprint and skip wasting tokens on prose.
     */
    fun prepareFastPlanContext(
        prompt: String,
        frameworkDisplayName: String,
        tier: GenerationTier,
        existingFilesCount: Int = 0
    ): FastPlanContext {
        val analysis = ValdevraRequirementAnalyzer.analyze(prompt)
        val compact = buildString {
            append("Valdevra Fast Pre-Spec ($frameworkDisplayName | ${tier.label}):\n")
            append("- Tier: ${analysis.architectureTier.label}")
            if (analysis.offlineCapable) append(" (offline-capable)")
            append("\n")
            if (tier == GenerationTier.OFFLINE_SMALL) {
                append("- Core screens: ${analysis.screens.take(4).joinToString(", ")}\n")
                append("- Key models: ${analysis.dataModels.take(3).joinToString(", ")}\n")
                append("- Keep files minimal, self-contained, and 100% compilable. No stubs or filler text.")
            } else {
                append("- Suggested screens: ${analysis.screens.joinToString(", ")}\n")
                append("- Suggested models: ${analysis.dataModels.joinToString(", ")}\n")
                append("- Integrations: ${analysis.integrations.joinToString(", ")}\n")
                if (existingFilesCount > 0) {
                    append("- Existing files: $existingFilesCount (preserve working contracts & symbols).\n")
                }
                append("- Security: ${analysis.securityRequirements.take(3).joinToString("; ")}.")
            }
        }
        return FastPlanContext(
            tier = tier,
            architectureTierLabel = analysis.architectureTier.label,
            screens = analysis.screens,
            models = analysis.dataModels,
            compactSpecBlock = securityPolicy.redactSecrets(compact)
        )
    }

    fun buildCompactFileDirective(
        targetPaths: List<String>,
        language: String,
        tier: GenerationTier
    ): String = when (tier) {
        GenerationTier.OFFLINE_SMALL -> buildString {
            append("STRICT OUTPUT ($language, compact model mode): ")
            append("Return ONLY code wrapped in <file path=\"${targetPaths.firstOrNull().orEmpty()}\">...</file>. ")
            append("No explanations, no markdown fences, no TODOs, complete working code.")
        }
        GenerationTier.FREE_OR_FAST_CLOUD -> buildString {
            append("STRICT OUTPUT ($language, fast mode): Emit complete code with zero prose or TODOs ONLY inside ")
            append("<file path=\"exact/path\">...</file> blocks for: ${targetPaths.joinToString(", ")}.")
        }
        GenerationTier.PRO_CLOUD -> buildString {
            append("Format EVERY file strictly as:\n")
            append("<file path=\"exact/relative/path.ext\">\n")
            append("...complete valid $language file contents without markdown fences...\n")
            append("</file>")
        }
    }

    /**
     * Repairs common JSON defects produced by free APIs and small local models:
     * strips prose/fences, removes trailing commas, and closes missing braces/brackets.
     */
    fun extractJsonObject(raw: String): String {
        val noThink = ValdevraAutoRepair.stripReasoningTags(raw)
        val stripped = noThink.trim()
            .replace(Regex("""^```(?:json)?\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*```$"""), "")
            .trim()
        val start = stripped.indexOf('{')
        if (start < 0) return stripped
        val slice = stripped.substring(start)

        // Track nesting stack outside strings so we slice the balanced root object or repair truncation in LIFO order
        var inString = false
        var escaped = false
        val stack = ArrayDeque<Char>()
        var endIdx = -1
        for (i in slice.indices) {
            val ch = slice[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                when (ch) {
                    '{' -> stack.addLast('}')
                    '[' -> stack.addLast(']')
                    '}', ']' -> {
                        if (stack.isNotEmpty() && stack.last() == ch) {
                            stack.removeLast()
                            if (ch == '}' && stack.isEmpty()) {
                                endIdx = i
                                break
                            }
                        }
                    }
                }
            }
        }

        var candidate = if (endIdx > 0) slice.substring(0, endIdx + 1) else slice
        // Close truncated string and containers in exact LIFO order if model stopped early
        if (endIdx < 0) {
            val sb = StringBuilder(candidate.trimEnd(',', ' ', '\n', '\r', '\t'))
            if (inString) sb.append('"')
            while (stack.isNotEmpty()) {
                sb.append(stack.removeLast())
            }
            candidate = sb.toString()
        }
        // Remove trailing commas before } or ]
        return candidate.replace(Regex(""",\s*([}\]])"""), "$1").trim()
    }

    /**
     * Strips conversational preamble ("Sure! Here is...") and wrapping code fences
     * when compact/free models omit <file> tags.
     */
    fun recoverSingleFileContent(raw: String): String {
        var text = ValdevraAutoRepair.stripReasoningTags(raw).trim()
        val fenceRegex = Regex("""```[a-zA-Z0-9_+-]*\r?\n([\s\S]*?)```""")
        val fenced = fenceRegex.find(text)
        if (fenced != null) {
            return fenced.groupValues[1].trimEnd()
        }
        // Strip single-line conversational lead-ins
        val leadIn = Regex("""^(?:sure|here(?:'s| is)|certainly|of course|below is)[^\n]*\n+""", RegexOption.IGNORE_CASE)
        text = text.replace(leadIn, "").trim()
        // Strip dangling opening fence on truncation
        text = text.replace(Regex("""^```[a-zA-Z0-9_+-]*\r?\n"""), "")
        text = text.replace(Regex("""\r?\n```$"""), "")
        return text.trimEnd()
    }

    /**
     * Multi-strategy output recovery tuned for free/small LLMs that may emit <think> tags,
     * inline `// path/to/File.kt` comments inside fenced blocks, or omit <file> tags completely.
     */
    fun recoverMultipleFiles(
        raw: String,
        fallbackTargetPath: String? = null
    ): List<Pair<String, String>> {
        val cleaned = ValdevraAutoRepair.stripReasoningTags(raw)
        val found = linkedMapOf<String, String>()

        // 1. Standard <file path="...">...</file> (including truncated trailing block)
        val openRegex = Regex("""<file\b[^>]*\b(?:path|name)=["']([^"']+)["'][^>]*>""")
        val closeRegex = Regex("""</file>""")
        val opens = openRegex.findAll(cleaned).toList()
        for (idx in opens.indices) {
            val openMatch = opens[idx]
            val path = openMatch.groupValues[1].replace('\\', '/').trim().trimStart('/')
            if (path.isBlank() || path.split('/').any { it == ".." }) continue
            val start = openMatch.range.last + 1
            val nextStart = opens.getOrNull(idx + 1)?.range?.first ?: cleaned.length
            val close = closeRegex.find(cleaned, startIndex = start)
            val end = if (close != null && close.range.first < nextStart) close.range.first
            else if (idx == opens.lastIndex) cleaned.length else continue
            val body = recoverSingleFileContent(cleaned.substring(start, end))
            if (body.isNotBlank()) found[path] = body
        }
        if (found.isNotEmpty()) return found.entries.map { it.key to it.value }

        // 2. Fenced block starting with comment path: ```kotlin\n// app/src/.../File.kt\n...```
        val commentPathFence = Regex("""```[A-Za-z0-9_+-]*\r?\n(?://|#|--)\s*(?:file:\s*)?([A-Za-z0-9_.\-/]+\.[A-Za-z0-9_]+)\s*\r?\n([\s\S]*?)```""")
        for (m in commentPathFence.findAll(cleaned)) {
            val path = m.groupValues[1].replace('\\', '/').trim().trimStart('/')
            val body = m.groupValues[2].trimEnd()
            if (path.isNotBlank() && !path.split('/').any { it == ".." } && body.isNotBlank()) {
                found[path] = body
            }
        }
        if (found.isNotEmpty()) return found.entries.map { it.key to it.value }

        // 3. Single-file fallback when caller requested exactly one file
        if (!fallbackTargetPath.isNullOrBlank()) {
            val body = recoverSingleFileContent(cleaned)
            if (body.isNotBlank()) return listOf(fallbackTargetPath.trim().trimStart('/') to body)
        }
        return emptyList()
    }

    /**
     * Generates a razor-focused single-file retry directive after a parse miss or truncation.
     */
    fun buildRetryDirective(
        targetPath: String,
        language: String,
        failureReason: String
    ): String = buildString {
        append("RETRY — Previous response missed or truncated `$targetPath` ($failureReason). ")
        append("Emit ONLY complete, valid $language code wrapped inside ")
        append("<file path=\"$targetPath\">...</file>. ")
        append("No prose, no <think> tags, no markdown fences, no TODOs.")
    }

    fun repairFile(path: String, content: String): FileRepairOutcome =
        ValdevraAutoRepair.repairGeneratedFile(path, content)

    fun rankContextFiles(
        query: String,
        targetPaths: List<String>,
        files: Map<String, String>,
        limit: Int
    ): List<Pair<String, String>> =
        ValdevraAutoRepair.rankContextFiles(query, targetPaths, files, limit)

    fun buildCompactRepairPrompt(
        projectName: String,
        frameworkDisplayName: String,
        issues: List<CompactRepairIssue>,
        files: Map<String, String>,
        symbolSummary: String = "",
        usePatchOutput: Boolean = true
    ): String = ValdevraAutoRepair.buildCompactRepairPrompt(
        projectName = projectName,
        frameworkDisplayName = frameworkDisplayName,
        issues = issues,
        files = files,
        symbolSummary = symbolSummary,
        usePatchOutput = usePatchOutput
    )

    fun completeAndroidSkeleton(
        projectName: String,
        existingFiles: Map<String, String>,
        minSdk: Int = 24
    ): SkeletonCompletionResult =
        ValdevraAndroidProjectSynthesizer.completeProjectSkeleton(projectName, existingFiles, minSdk = minSdk)

    /**
     * Returns true for transient provider/rate-limit errors worth retrying briefly with backoff.
     */
    fun shouldRetryTransientError(errorMessage: String?): Boolean {
        val msg = errorMessage?.lowercase().orEmpty()
        if (msg.isBlank()) return false
        return listOf(
            "429", "rate limit", "rate-limit", "too many requests",
            "503", "502", "504", "overloaded", "temporarily unavailable",
            "timeout", "timed out", "connection reset", "try again"
        ).any { it in msg }
    }

    fun recordBuildCompleted(
        projectName: String,
        tier: GenerationTier,
        filesGenerated: Int,
        durationMs: Long,
        parallelBatches: Int,
        qualityScore: Int,
        gatePassed: Boolean,
        autoRepairsApplied: Int = 0,
        skeletonFilesAdded: Int = 0
    ): CodegenBuildTelemetry {
        val record = CodegenBuildTelemetry(
            projectName = securityPolicy.redactSecrets(projectName.take(80)),
            tier = tier,
            filesGenerated = filesGenerated.coerceAtLeast(0),
            durationMs = durationMs.coerceAtLeast(0L),
            parallelBatches = parallelBatches.coerceAtLeast(1),
            qualityScore = qualityScore.coerceIn(0, 100),
            gatePassed = gatePassed,
            autoRepairsApplied = autoRepairsApplied.coerceAtLeast(0),
            skeletonFilesAdded = skeletonFilesAdded.coerceAtLeast(0)
        )
        _recentBuilds.update { (listOf(record) + it).take(maxTelemetryRecords) }
        return record
    }

    fun summarizeTelemetry(): CodegenTelemetrySummary {
        val list = _recentBuilds.value
        if (list.isEmpty()) return CodegenTelemetrySummary()
        val last = list.first()
        return CodegenTelemetrySummary(
            totalBuilds = list.size,
            totalFilesGenerated = list.sumOf { it.filesGenerated },
            totalAutoRepairs = list.sumOf { it.autoRepairsApplied },
            totalSkeletonFiles = list.sumOf { it.skeletonFilesAdded },
            averageBuildMs = list.map { it.durationMs }.average().toLong(),
            lastTier = last.tier.label,
            lastQualityScore = last.qualityScore,
            lastGatePassed = last.gatePassed
        )
    }

    fun summaryMarkdown(): String {
        val summary = summarizeTelemetry()
        return buildString {
            appendLine("## Valdevra Fast Codegen Engine")
            appendLine("- **Builds tracked:** ${summary.totalBuilds} · **Files generated:** ${summary.totalFilesGenerated}")
            if (summary.totalBuilds > 0) {
                appendLine("- **Avg build time:** ${summary.averageBuildMs}ms · **Last tier:** ${summary.lastTier}")
                appendLine("- **Zero-token acceleration:** ${summary.totalAutoRepairs} auto-repair(s) · ${summary.totalSkeletonFiles} Android skeleton file(s)")
                appendLine("- **Last quality score:** ${summary.lastQualityScore ?: "N/A"}/100 · **Gate passed:** ${summary.lastGatePassed ?: "N/A"}")
            } else {
                appendLine("- _No autonomous builds recorded in this session yet._")
            }
        }.trim()
    }
}
