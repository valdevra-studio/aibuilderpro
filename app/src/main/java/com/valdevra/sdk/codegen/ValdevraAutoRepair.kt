package com.valdevra.sdk.codegen

import com.valdevra.sdk.diagnostics.ValdevraErrorAnalyzer
import kotlinx.serialization.Serializable

@Serializable
data class FileRepairOutcome(
    val path: String,
    val content: String,
    val appliedFixes: List<String>
) {
    val wasRepaired: Boolean get() = appliedFixes.isNotEmpty()
}

@Serializable
data class CompactRepairIssue(
    val filePath: String,
    val line: Int,
    val rule: String,
    val message: String
)

/**
 * Deterministic zero-token cleanup, import recovery, brace repair, relevance ranking,
 * and compact error-window prompt builder tuned for free APIs and lightweight on-device
 * models (LiteRT-LM, Gemma, Qwen, Llama 3.2, DeepSeek R1).
 */
object ValdevraAutoRepair {

    private val thinkBlockRegex = Regex("""<think>[\s\S]*?</think>""", RegexOption.IGNORE_CASE)
    private val danglingThinkRegex = Regex("""<think>[\s\S]*$""", RegexOption.IGNORE_CASE)
    private val kotlinPackageRegex = Regex("""^\s*package\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
    private val javaPackageRegex = Regex("""^\s*package\s+([A-Za-z0-9_.]+)\s*;""", RegexOption.MULTILINE)
    private val leadInProseRegex = Regex(
        """^(?:sure|here(?:'s| is)|certainly|of course|below is|i(?:'ve| have) (?:created|updated|written))[^\n]*\n+""",
        RegexOption.IGNORE_CASE
    )
    private val identifierSplitRegex = Regex("""[^A-Za-z0-9_]+""")

    private val commonKotlinImports = listOf(
        Regex("""@Composable\b""") to "import androidx.compose.runtime.Composable",
        Regex("""\bremember\s*\{""") to "import androidx.compose.runtime.remember",
        Regex("""\brememberCoroutineScope\s*\(""") to "import androidx.compose.runtime.rememberCoroutineScope",
        Regex("""\bderivedStateOf\s*\{""") to "import androidx.compose.runtime.derivedStateOf",
        Regex("""\bmutableStateOf\s*\(""") to "import androidx.compose.runtime.mutableStateOf",
        Regex("""\bmutableStateListOf\s*\(""") to "import androidx.compose.runtime.mutableStateListOf",
        Regex("""\bmutableIntStateOf\s*\(""") to "import androidx.compose.runtime.mutableIntStateOf",
        Regex("""\bmutableFloatStateOf\s*\(""") to "import androidx.compose.runtime.mutableFloatStateOf",
        Regex("""\bmutableLongStateOf\s*\(""") to "import androidx.compose.runtime.mutableLongStateOf",
        Regex("""\bmutableDoubleStateOf\s*\(""") to "import androidx.compose.runtime.mutableDoubleStateOf",
        Regex("""\bLaunchedEffect\s*\(""") to "import androidx.compose.runtime.LaunchedEffect",
        Regex("""\bDisposableEffect\s*\(""") to "import androidx.compose.runtime.DisposableEffect",
        Regex("""\bcollectAsState\s*\(""") to "import androidx.compose.runtime.collectAsState",
        Regex("""\bcollectAsStateWithLifecycle\s*\(""") to "import androidx.lifecycle.compose.collectAsStateWithLifecycle",
        Regex("""\bviewModelScope\b""") to "import kotlinx.coroutines.launch",
        Regex("""\bDispatchers\.""") to "import kotlinx.coroutines.Dispatchers",
        Regex("""\bwithContext\s*\(""") to "import kotlinx.coroutines.withContext",
        Regex("""\bdelay\s*\(""") to "import kotlinx.coroutines.delay",
        Regex("""\bMutableStateFlow\b""") to "import kotlinx.coroutines.flow.MutableStateFlow",
        Regex("""\bStateFlow\b""") to "import kotlinx.coroutines.flow.StateFlow",
        Regex("""\basStateFlow\s*\(""") to "import kotlinx.coroutines.flow.asStateFlow",
        Regex("""\bFlow\s*<""") to "import kotlinx.coroutines.flow.Flow",
        Regex("""\bModifier\b""") to "import androidx.compose.ui.Modifier",
        Regex("""\b\d+(?:\.\d+)?\.dp\b""") to "import androidx.compose.ui.unit.dp",
        Regex("""\b\d+(?:\.\d+)?\.sp\b""") to "import androidx.compose.ui.unit.sp",
        Regex("""\bLocalContext\b""") to "import androidx.compose.ui.platform.LocalContext",
        Regex("""\bAlignment\b""") to "import androidx.compose.ui.Alignment",
        Regex("""\bFontWeight\b""") to "import androidx.compose.ui.text.font.FontWeight",
        Regex("""\bTextAlign\b""") to "import androidx.compose.ui.text.style.TextAlign",
        Regex("""\bTextOverflow\b""") to "import androidx.compose.ui.text.style.TextOverflow",
        Regex("""\bContentScale\b""") to "import androidx.compose.ui.layout.ContentScale",
        Regex("""\bRoundedCornerShape\s*\(""") to "import androidx.compose.foundation.shape.RoundedCornerShape",
        Regex("""\bCircleShape\b""") to "import androidx.compose.foundation.shape.CircleShape",
        Regex("""\bMaterialTheme\b""") to "import androidx.compose.material3.MaterialTheme",
        Regex("""\bScaffold\s*\(""") to "import androidx.compose.material3.Scaffold",
        Regex("""\bSurface\s*[({]""") to "import androidx.compose.material3.Surface",
        Regex("""\bCard\s*[({]""") to "import androidx.compose.material3.Card",
        Regex("""\bCardDefaults\b""") to "import androidx.compose.material3.CardDefaults",
        Regex("""\bElevatedCard\s*[({]""") to "import androidx.compose.material3.ElevatedCard",
        Regex("""\bOutlinedCard\s*[({]""") to "import androidx.compose.material3.OutlinedCard",
        Regex("""\bText\s*\(""") to "import androidx.compose.material3.Text",
        Regex("""\bButton\s*\(""") to "import androidx.compose.material3.Button",
        Regex("""\bOutlinedButton\s*\(""") to "import androidx.compose.material3.OutlinedButton",
        Regex("""\bTextButton\s*\(""") to "import androidx.compose.material3.TextButton",
        Regex("""\bIcon\s*\(""") to "import androidx.compose.material3.Icon",
        Regex("""\bIconButton\s*\(""") to "import androidx.compose.material3.IconButton",
        Regex("""\bFloatingActionButton\s*[({]""") to "import androidx.compose.material3.FloatingActionButton",
        Regex("""\bTopAppBar\s*\(""") to "import androidx.compose.material3.TopAppBar",
        Regex("""\bCenterAlignedTopAppBar\s*\(""") to "import androidx.compose.material3.CenterAlignedTopAppBar",
        Regex("""\bNavigationBar\s*[({]""") to "import androidx.compose.material3.NavigationBar",
        Regex("""\bNavigationBarItem\s*\(""") to "import androidx.compose.material3.NavigationBarItem",
        Regex("""\bOutlinedTextField\s*\(""") to "import androidx.compose.material3.OutlinedTextField",
        Regex("""\bTextField\s*\(""") to "import androidx.compose.material3.TextField",
        Regex("""\bCircularProgressIndicator\s*[({]""") to "import androidx.compose.material3.CircularProgressIndicator",
        Regex("""\bLinearProgressIndicator\s*[({]""") to "import androidx.compose.material3.LinearProgressIndicator",
        Regex("""\bHorizontalDivider\s*\(""") to "import androidx.compose.material3.HorizontalDivider",
        Regex("""\bVerticalDivider\s*\(""") to "import androidx.compose.material3.VerticalDivider",
        Regex("""\bSwitch\s*\(""") to "import androidx.compose.material3.Switch",
        Regex("""\bCheckbox\s*\(""") to "import androidx.compose.material3.Checkbox",
        Regex("""\bSlider\s*\(""") to "import androidx.compose.material3.Slider",
        Regex("""\bAlertDialog\s*\(""") to "import androidx.compose.material3.AlertDialog",
        Regex("""\bSnackbarHost\s*\(""") to "import androidx.compose.material3.SnackbarHost",
        Regex("""\bSnackbarHostState\b""") to "import androidx.compose.material3.SnackbarHostState",
        Regex("""\bFilterChip\s*\(""") to "import androidx.compose.material3.FilterChip",
        Regex("""\bAssistChip\s*\(""") to "import androidx.compose.material3.AssistChip",
        Regex("""@OptIn\([^)]*ExperimentalMaterial3Api""") to "import androidx.compose.material3.ExperimentalMaterial3Api",
        Regex("""\bColumn\s*[({]""") to "import androidx.compose.foundation.layout.Column",
        Regex("""\bRow\s*[({]""") to "import androidx.compose.foundation.layout.Row",
        Regex("""\bBox\s*[({]""") to "import androidx.compose.foundation.layout.Box",
        Regex("""\bSpacer\s*\(""") to "import androidx.compose.foundation.layout.Spacer",
        Regex("""\bArrangement\b""") to "import androidx.compose.foundation.layout.Arrangement",
        Regex("""\bpadding\s*\(""") to "import androidx.compose.foundation.layout.padding",
        Regex("""\bfillMaxSize\s*\(""") to "import androidx.compose.foundation.layout.fillMaxSize",
        Regex("""\bfillMaxWidth\s*\(""") to "import androidx.compose.foundation.layout.fillMaxWidth",
        Regex("""\bfillMaxHeight\s*\(""") to "import androidx.compose.foundation.layout.fillMaxHeight",
        Regex("""\b\.weight\s*\(""") to "import androidx.compose.foundation.layout.weight",
        Regex("""\b\.size\s*\(""") to "import androidx.compose.foundation.layout.size",
        Regex("""\b\.height\s*\(""") to "import androidx.compose.foundation.layout.height",
        Regex("""\b\.width\s*\(""") to "import androidx.compose.foundation.layout.width",
        Regex("""\b\.background\s*\(""") to "import androidx.compose.foundation.background",
        Regex("""\b\.clickable\s*[({]""") to "import androidx.compose.foundation.clickable",
        Regex("""\b\.clip\s*\(""") to "import androidx.compose.ui.draw.clip",
        Regex("""\bLazyColumn\s*[({]""") to "import androidx.compose.foundation.lazy.LazyColumn",
        Regex("""\bLazyRow\s*[({]""") to "import androidx.compose.foundation.lazy.LazyRow",
        Regex("""\bBackHandler\s*[({]""") to "import androidx.activity.compose.BackHandler",
        Regex("""\bNavHost\s*\(""") to "import androidx.navigation.compose.NavHost",
        Regex("""\brememberNavController\s*\(""") to "import androidx.navigation.compose.rememberNavController",
        Regex("""\bIcons\.(?:Rounded|Outlined|Filled|Default|AutoMirrored)\b""") to "import androidx.compose.material.icons.Icons",
        Regex("""@Serializable\b""") to "import kotlinx.serialization.Serializable",
        Regex("""@Test\b""") to "import org.junit.Test"
    )
    private val lazyItemsRegex = Regex("""\bitems\s*\(""")

    fun stripReasoningTags(raw: String): String {
        if (!raw.contains("<think>", ignoreCase = true)) return raw
        return raw
            .replace(thinkBlockRegex, "")
            .replace(danglingThinkRegex, "")
            .trim()
    }

    /**
     * Repairs common output quirks produced by free/small LLMs without calling the model again:
     * - Strips <think> reasoning tags, prose lead-ins, and wrapping fences
     * - Inserts missing JVM package declarations matching the directory path
     * - Adds missing common Kotlin/Compose/Coroutines imports
     * - Closes tiny brace truncation deficits (1–2 missing '}') on brace-delimited files
     */
    fun repairGeneratedFile(path: String, rawContent: String): FileRepairOutcome {
        val fixes = mutableListOf<String>()
        val cleanPath = path.replace('\\', '/').trim().trimStart('/')
        val ext = cleanPath.substringAfterLast('.', "").lowercase()

        var text = rawContent.replace("\r\n", "\n").trim('\uFEFF')

        val noThink = stripReasoningTags(text)
        if (noThink != text) {
            text = noThink
            fixes.add("stripped_think_tags")
        }

        // Remove conversational lead-in for source files BEFORE fence stripping so
        // responses like "Here is your file:\n```kotlin\n...\n```" get unwrapped cleanly.
        if (ext in setOf("kt", "java", "kts", "js", "ts", "tsx", "jsx", "py", "xml", "json")) {
            val strippedLead = text.trimStart().replace(leadInProseRegex, "")
            if (strippedLead != text.trimStart()) {
                text = strippedLead.trimStart()
                fixes.add("stripped_prose_preamble")
            }
        }

        val trimmed = text.trim()
        if (trimmed.startsWith("```") && trimmed.indexOf('\n') > 0) {
            val firstLine = trimmed.substringBefore('\n')
            if (firstLine.length <= 28) {
                val afterOpening = trimmed.substringAfter('\n')
                val closingFenceMatch = Regex("""(?m)^```\s*$""").find(afterOpening)
                if (closingFenceMatch != null) {
                    text = afterOpening.substring(0, closingFenceMatch.range.first).trimEnd()
                    fixes.add("stripped_code_fence")
                } else if (trimmed.endsWith("```")) {
                    text = afterOpening.substringBeforeLast("```").trimEnd()
                    fixes.add("stripped_code_fence")
                } else {
                    text = afterOpening.trimEnd()
                    fixes.add("stripped_unclosed_fence")
                }
            }
        }

        // Missing JVM package header recovery
        if (ext == "kt" || ext == "java") {
            val expectedPkg = expectedJvmPackageForPath(cleanPath)
            if (expectedPkg != null && text.isNotBlank()) {
                val hasPkg = if (ext == "kt") {
                    kotlinPackageRegex.containsMatchIn(text)
                } else {
                    javaPackageRegex.containsMatchIn(text)
                }
                if (!hasPkg) {
                    val pkgLine = if (ext == "kt") "package $expectedPkg" else "package $expectedPkg;"
                    text = "$pkgLine\n\n$text"
                    fixes.add("inserted_package_header")
                }
            }
        }

        // Missing obvious Kotlin/Compose imports recovery (skips wildcard imports already present)
        if (ext == "kt" && text.isNotBlank()) {
            val updated = addMissingCommonKotlinImports(text)
            if (updated != text) {
                text = updated
                fixes.add("added_missing_imports")
            }
        }

        // Safe small brace-balance recovery when small models stop 1-2 braces early
        if (ext in setOf("kt", "java", "kts", "js", "ts", "tsx", "jsx", "css") && text.isNotBlank()) {
            val braceDelta = countUnclosedBraces(text, ext)
            if (braceDelta in 1..2) {
                text = text.trimEnd() + "\n" + "}\n".repeat(braceDelta)
                fixes.add("closed_${braceDelta}_brace")
            }
        }

        return FileRepairOutcome(
            path = cleanPath,
            content = text.trimEnd() + if (text.isNotBlank()) "\n" else "",
            appliedFixes = fixes
        )
    }

    /**
     * Ranks candidate workspace files by relevance (filename match, import/symbol overlap,
     * and keyword overlap) so compact token budgets always receive the highest-signal context.
     */
    fun rankContextFiles(
        query: String,
        targetPaths: List<String>,
        files: Map<String, String>,
        limit: Int
    ): List<Pair<String, String>> {
        if (files.isEmpty() || limit <= 0) return emptyList()
        val targetSet = targetPaths.map { it.replace('\\', '/').trimStart('/').lowercase() }.toSet()
        val targetStems = targetPaths.map {
            it.substringAfterLast('/').substringBeforeLast('.').lowercase()
        }.filter { it.length >= 3 }.toSet()
        val queryTokens = identifierSplitRegex.split(query.lowercase())
            .filter { it.length >= 3 }
            .toSet()

        return files.entries
            .filter { (path, _) -> path.replace('\\', '/').trimStart('/').lowercase() !in targetSet }
            .map { (path, content) ->
                val normPath = path.replace('\\', '/').lowercase()
                val fileName = normPath.substringAfterLast('/')
                val stem = fileName.substringBeforeLast('.')
                var score = 0
                if (stem in targetStems) score += 10
                if (queryTokens.any { it in fileName }) score += 6
                // Prefer architecture/contracts/models over tests/readme for context injection
                when {
                    fileName.contains("model") || fileName.contains("entity") || fileName.contains("dto") -> score += 5
                    fileName.contains("repository") || fileName.contains("viewmodel") || fileName.contains("service") -> score += 4
                    fileName.contains("theme") || fileName.contains("route") || fileName.contains("navigation") -> score += 3
                    fileName.endsWith("androidmanifest.xml") || fileName.endsWith("build.gradle.kts") -> score += 2
                    fileName.contains("test") || fileName == "readme.md" -> score -= 3
                }
                val contentSample = content.take(2_500).lowercase()
                score += queryTokens.count { tok -> tok in contentSample }.coerceAtMost(8)
                score += targetStems.count { s -> s in contentSample } * 3
                Triple(path, content, score)
            }
            .sortedByDescending { it.third }
            .take(limit)
            .map { it.first to it.second }
    }

    /**
     * Builds a token-minimal error repair prompt containing ONLY line-numbered windows around
     * each failing line plus ValdevraErrorAnalyzer hints — saving ~60-75% tokens for free APIs
     * and on-device LiteRT-LM models.
     */
    fun buildCompactRepairPrompt(
        projectName: String,
        frameworkDisplayName: String,
        issues: List<CompactRepairIssue>,
        files: Map<String, String>,
        symbolSummary: String = "",
        windowRadius: Int = 12,
        maxIssues: Int = 8,
        usePatchOutput: Boolean = true
    ): String = buildString {
        val selected = issues.take(maxIssues)
        appendLine("Fix these errors in '$projectName' ($frameworkDisplayName):")
        val rawLogHint = selected.joinToString("\n") { "e: ${it.filePath}:${it.line}:1 ${it.message}" }
        val parsedHints = ValdevraErrorAnalyzer.analyze(rawLogHint)
        selected.forEach { issue ->
            appendLine("- ${issue.filePath}:${issue.line} [${issue.rule}] ${issue.message}")
        }
        if (parsedHints.isNotEmpty()) {
            appendLine("Repair hints:")
            parsedHints.take(4).forEach { h ->
                appendLine("- ${h.category.label}: ${h.suggestedFix}")
            }
        }
        if (symbolSummary.isNotBlank()) {
            appendLine()
            appendLine("Project symbols (match exact names):")
            appendLine(symbolSummary.take(1_200))
        }
        appendLine()
        val grouped = selected.groupBy { it.filePath }
        for ((path, fileIssues) in grouped) {
            val content = files[path] ?: continue
            val lines = content.lines()
            if (lines.size <= windowRadius * 2 + 8 || !usePatchOutput) {
                appendLine("--- $path (full file, ${lines.size} lines) ---")
                appendLine(content.take(3_200))
            } else {
                appendLine("--- $path (error window) ---")
                val ranges = mergeLineRanges(
                    fileIssues.map { issue ->
                        val center = (issue.line.coerceAtLeast(1) - 1).coerceAtMost(lines.lastIndex.coerceAtLeast(0))
                        (center - windowRadius).coerceAtLeast(0)..(center + windowRadius).coerceAtMost(lines.lastIndex.coerceAtLeast(0))
                    }
                )
                ranges.forEach { r ->
                    for (idx in r) {
                        appendLine("${idx + 1}: ${lines[idx]}")
                    }
                    if (r != ranges.last()) appendLine("...")
                }
            }
            appendLine()
        }
        if (usePatchOutput) {
            append("Output ONLY minimal <patch path=\"exact/path\"><search>exact old lines</search><replace>fixed lines</replace></patch> blocks or complete <file path=\"exact/path\">...</file>.")
        } else {
            append("Output ONLY corrected <file path=\"exact/path\">...</file> blocks.")
        }
    }

    private fun mergeLineRanges(ranges: List<IntRange>): List<IntRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedBy { it.first }
        val merged = mutableListOf(sorted.first())
        for (curr in sorted.drop(1)) {
            val prev = merged.last()
            if (curr.first <= prev.last + 2) {
                merged[merged.lastIndex] = prev.first..maxOf(prev.last, curr.last)
            } else {
                merged.add(curr)
            }
        }
        return merged
    }

    private fun addMissingCommonKotlinImports(content: String): String {
        val codeOnly = stripCommentsAndStrings(content, "kt")
        val existingImports = content.lines()
            .filter { it.trimStart().startsWith("import ") }
            .map { it.trim() }
            .toSet()
        val missing = mutableListOf<String>()
        for ((pattern, importLine) in commonKotlinImports) {
            if (!pattern.containsMatchIn(codeOnly)) continue
            val symbol = importLine.substringAfterLast('.')
            val pkgWildcard = importLine.substringBeforeLast('.') + ".*"
            val alreadyImported = importLine in existingImports ||
                pkgWildcard in existingImports ||
                existingImports.any { it.endsWith(".$symbol") } ||
                codeOnly.contains("fun $symbol(") ||
                codeOnly.contains("class $symbol") ||
                codeOnly.contains("object $symbol") ||
                Regex("""\b(?:val|var)\s+$symbol\b""").containsMatchIn(codeOnly)
            if (!alreadyImported && importLine !in missing) {
                missing.add(importLine)
            }
        }
        // Only add foundation.lazy.items when LazyColumn or LazyRow is actually present in the file
        if ((codeOnly.contains("LazyColumn") || codeOnly.contains("LazyRow")) &&
            lazyItemsRegex.containsMatchIn(codeOnly) &&
            "import androidx.compose.foundation.lazy.items" !in existingImports &&
            "import androidx.compose.foundation.lazy.*" !in existingImports &&
            existingImports.none { it.endsWith(".items") } &&
            !codeOnly.contains("fun items(")
        ) {
            missing.add("import androidx.compose.foundation.lazy.items")
        }
        if (missing.isEmpty()) return content

        val lines = content.lines().toMutableList()
        val lastImportIdx = lines.indexOfLast { it.trimStart().startsWith("import ") }
        val pkgIdx = lines.indexOfFirst { it.trimStart().startsWith("package ") }
        when {
            lastImportIdx >= 0 -> lines.addAll(lastImportIdx + 1, missing)
            pkgIdx >= 0 -> {
                lines.add(pkgIdx + 1, "")
                lines.addAll(pkgIdx + 2, missing)
            }
            else -> {
                lines.addAll(0, missing + "")
            }
        }
        return lines.joinToString("\n")
    }

    private fun expectedJvmPackageForPath(path: String): String? {
        val markerIdx = listOf("src/main/java/", "src/main/kotlin/", "src/test/java/", "src/test/kotlin/")
            .firstNotNullOfOrNull { marker ->
                val idx = path.indexOf(marker)
                if (idx >= 0) idx + marker.length else null
            } ?: return null
        val dirPath = path.substring(markerIdx).substringBeforeLast('/', "")
        return dirPath.replace('/', '.').takeIf { it.isNotBlank() }
    }

    /**
     * Strips line/block comments and string/raw-string/char literals so import matching
     * never triggers on text inside comments or quoted strings.
     */
    private fun stripCommentsAndStrings(code: String, ext: String): String {
        val out = StringBuilder(code.length)
        var i = 0
        val supportsTriple = ext in setOf("kt", "kts", "py", "dart")
        val supportsTemplate = ext in setOf("js", "ts", "tsx", "jsx", "mjs", "cjs")
        while (i < code.length) {
            val ch = code[i]
            val next = code.getOrNull(i + 1)
            when {
                ch == '/' && next == '/' -> {
                    while (i < code.length && code[i] != '\n') i++
                }
                ch == '/' && next == '*' -> {
                    i += 2
                    while (i + 1 < code.length && !(code[i] == '*' && code[i + 1] == '/')) {
                        if (code[i] == '\n') out.append('\n')
                        i++
                    }
                    i += 2
                }
                supportsTriple && code.startsWith("\"\"\"", i) -> {
                    i += 3
                    while (i < code.length && !code.startsWith("\"\"\"", i)) {
                        if (code[i] == '\n') out.append('\n')
                        i++
                    }
                    i += 3
                }
                ch == '"' -> {
                    i++
                    while (i < code.length && code[i] != '"' && code[i] != '\n') {
                        if (code[i] == '\\') i++
                        i++
                    }
                    i++
                }
                ch == '\'' -> {
                    i++
                    while (i < code.length && code[i] != '\'' && code[i] != '\n') {
                        if (code[i] == '\\') i++
                        i++
                    }
                    i++
                }
                supportsTemplate && ch == '`' -> {
                    i++
                    while (i < code.length && code[i] != '`') {
                        if (code[i] == '\\') i++ else if (code[i] == '\n') out.append('\n')
                        i++
                    }
                    i++
                }
                else -> {
                    out.append(ch)
                    i++
                }
            }
        }
        return out.toString()
    }

    /**
     * Counts unclosed '{' characters outside strings, triple-quoted raw strings,
     * JS/TS template literals (preserving `${...}` expressions), char literals, and comments.
     */
    private fun countUnclosedBraces(code: String, ext: String = "kt"): Int {
        var balance = 0
        var i = 0
        var inDouble = false
        var inSingle = false
        var inTripleDouble = false
        var inLineComment = false
        var inBlockComment = false
        var inTemplate = false
        val templateReturnBraces = ArrayDeque<Int>()
        val supportsTriple = ext in setOf("kt", "kts", "py", "dart")
        val supportsTemplate = ext in setOf("js", "ts", "tsx", "jsx", "mjs", "cjs")
        val supportsHashComment = ext == "py"
        while (i < code.length) {
            val ch = code[i]
            val next = code.getOrNull(i + 1)
            when {
                inLineComment -> if (ch == '\n') inLineComment = false
                inBlockComment -> if (ch == '*' && next == '/') {
                    inBlockComment = false
                    i++
                }
                inTripleDouble -> if (code.startsWith("\"\"\"", i)) {
                    inTripleDouble = false
                    i += 2
                }
                inTemplate -> when {
                    ch == '\\' -> i++
                    ch == '$' && next == '{' -> {
                        templateReturnBraces.addLast(balance)
                        balance++
                        inTemplate = false
                        i++
                    }
                    ch == '`' -> inTemplate = false
                }
                inDouble -> {
                    if (ch == '\\') i++ else if (ch == '"') inDouble = false
                }
                inSingle -> {
                    if (ch == '\\') i++ else if (ch == '\'') inSingle = false
                }
                ch == '/' && next == '/' -> {
                    inLineComment = true
                    i++
                }
                ch == '/' && next == '*' -> {
                    inBlockComment = true
                    i++
                }
                supportsHashComment && ch == '#' -> inLineComment = true
                supportsTriple && code.startsWith("\"\"\"", i) -> {
                    inTripleDouble = true
                    i += 2
                }
                supportsTemplate && ch == '`' -> inTemplate = true
                ch == '"' -> inDouble = true
                ch == '\'' -> inSingle = true
                ch == '{' -> balance++
                ch == '}' -> {
                    balance--
                    if (templateReturnBraces.isNotEmpty() && balance == templateReturnBraces.last()) {
                        templateReturnBraces.removeLast()
                        inTemplate = true
                    }
                }
            }
            i++
        }
        return balance
    }
}
