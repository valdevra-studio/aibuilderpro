package com.example.core.storage

import com.example.core.common.ResourceProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class IndexedSymbol(
    val name: String,
    val kind: String, // class, fun, interface, object, const, def, component
    val filePath: String,
    val line: Int
)

data class ProjectContextBundle(
    val treeSummary: String,
    val selectedFiles: List<Pair<String, String>>,
    val symbols: List<IndexedSymbol>,
    val totalFilesCount: Int,
    val estimatedChars: Int
)

class ProjectIndexer(private val storage: WorkspaceStorage) {

    private val symbolPatterns = listOf(
        Regex("""^\s*(?:public|private|internal|protected|open|data|sealed|abstract|final)?\s*(?:class|interface|object|enum\s+class|struct|protocol|record)\s+([A-Za-z_][A-Za-z0-9_]*)""") to "type",
        Regex("""^\s*(?:export\s+)?(?:type|typealias)\s+([A-Za-z_][A-Za-z0-9_]*)""") to "type",
        Regex("""^\s*(?:override\s+|suspend\s+|private\s+|public\s+|internal\s+)?fun\s+([A-Za-z_][A-Za-z0-9_]*)""") to "fun",
        Regex("""^\s*(?:async\s+)?def\s+([A-Za-z_][A-Za-z0-9_]*)""") to "def",
        Regex("""^\s*(?:pub\s+(?:async\s+)?)?fn\s+([A-Za-z_][A-Za-z0-9_]*)""") to "fn",
        Regex("""^\s*func\s+(?:\([^)]+\)\s*)?([A-Za-z_][A-Za-z0-9_]*)""") to "func",
        Regex("""^\s*(?:export\s+(?:default\s+)?)?(?:async\s+)?function\s+([A-Za-z_][A-Za-z0-9_]*)""") to "function",
        Regex("""^\s*(?:export\s+)?(?:const|let|val)\s+([A-Za-z_][A-Za-z0-9_]*)\s*[=:]""") to "const"
    )

    private val relativeDepRegex = Regex(
        """(?:from\s+["'](\.[^"'\n]+)["']|require\(\s*["'](\.[^"'\n]+)["']\s*\)|from\s+\.([A-Za-z0-9_.]+)\s+import)"""
    )

    suspend fun extractSymbols(projectId: String, maxFiles: Int = 80): List<IndexedSymbol> =
        withContext(Dispatchers.IO) {
            val root = storage.getProjectDir(projectId)
            val symbols = mutableListOf<IndexedSymbol>()
            root.walkTopDown()
                .filter {
                    it.isFile &&
                        !it.path.contains(".aibuilder_") &&
                        it.extension.lowercase() in setOf(
                            "kt", "java", "ts", "tsx", "js", "jsx", "py", "go", "rs",
                            "swift", "dart", "cs", "php", "cpp", "hpp", "vue", "svelte"
                        ) &&
                        it.length() < 300_000L
                }
                .take(maxFiles)
                .forEach { file ->
                    val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
                    runCatching {
                        file.bufferedReader().useLines { lines ->
                            lines.forEachIndexed { idx, line ->
                                for ((regex, kind) in symbolPatterns) {
                                    val match = regex.find(line)
                                    if (match != null) {
                                        symbols.add(
                                            IndexedSymbol(
                                                name = match.groupValues[1],
                                                kind = kind,
                                                filePath = rel,
                                                line = idx + 1
                                            )
                                        )
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            symbols
        }

    suspend fun findSymbolDefinitions(projectId: String, query: String = ""): List<IndexedSymbol> {
        val all = extractSymbols(projectId, maxFiles = 120)
        val q = query.trim()
        return if (q.isBlank()) all else all.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.kind.equals(q, ignoreCase = true) ||
                it.filePath.contains(q, ignoreCase = true)
        }
    }

    fun buildSymbolMapSummary(symbols: List<IndexedSymbol>, maxChars: Int = 3_500): String {
        if (symbols.isEmpty()) return ""
        val grouped = symbols.groupBy { it.filePath }
        val sb = StringBuilder()
        for ((path, syms) in grouped) {
            val line = "$path -> ${syms.take(12).joinToString(", ") { "${it.kind} ${it.name}" }}\n"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
        }
        return sb.toString().trimEnd()
    }

    /**
     * Selects only the highest-relevance files within the device ResourceProfile token/char budget,
     * including 1-hop dependency neighbors so callers and imported definitions travel together.
     */
    suspend fun buildContextForQuery(
        projectId: String,
        query: String,
        profile: ResourceProfile
    ): ProjectContextBundle = withContext(Dispatchers.IO) {
        val allPaths = storage.listSourcePaths(projectId)
        val treeSummary = allPaths.take(150).joinToString("\n") { "- $it" }
        val queryTokens = query.lowercase()
            .split(Regex("[^a-z0-9_]+"))
            .filter { it.length >= 3 }
            .toSet()

        val symbols = extractSymbols(projectId, maxFiles = (profile.maxContextFiles * 2).coerceAtLeast(16))
        val symbolsByFile = symbols.groupBy { it.filePath }
        val scoreByPath = mutableMapOf<String, Int>()

        for (path in allPaths) {
            var score = 0
            val lower = path.lowercase()
            if (lower.endsWith("build.gradle.kts") || lower.endsWith("package.json") ||
                lower.endsWith("requirements.txt") || lower.endsWith("cargo.toml") ||
                lower.endsWith("pubspec.yaml") || lower.endsWith("go.mod") ||
                lower.endsWith("composer.json") || lower.endsWith("readme.md") ||
                lower.endsWith(".env.example")
            ) score += 20
            if ("main" in lower || "app" in lower || "index" in lower) score += 10
            for (token in queryTokens) {
                if (token in lower) score += 25
            }
            val fileSymbols = symbolsByFile[path].orEmpty()
            for (sym in fileSymbols) {
                val symLower = sym.name.lowercase()
                if (queryTokens.any { it in symLower }) {
                    score += 18
                }
            }
            scoreByPath[path] = score
        }

        // 1-hop dependency-graph boost: inspect top 3 matched files for imported modules & referenced type names
        val topSeeds = allPaths.sortedByDescending { scoreByPath[it] ?: 0 }.take(3)
        val depTokens = mutableSetOf<String>()
        for (seedPath in topSeeds) {
            val seedBody = storage.readFile(projectId, seedPath, maxChars = 4_000)
            if (seedBody.isBlank()) continue
            relativeDepRegex.findAll(seedBody).forEach { m ->
                val raw = m.groupValues[1].ifBlank { m.groupValues[2] }.ifBlank { m.groupValues[3] }
                val baseName = raw.substringAfterLast('/').substringAfterLast('.').lowercase()
                if (baseName.length >= 2) depTokens.add(baseName)
            }
            for ((candidatePath, syms) in symbolsByFile) {
                if (candidatePath == seedPath) continue
                if (syms.any { it.kind == "type" && it.name.length >= 4 && it.name in seedBody }) {
                    scoreByPath[candidatePath] = (scoreByPath[candidatePath] ?: 0) + 16
                }
            }
        }
        if (depTokens.isNotEmpty()) {
            for (path in allPaths) {
                val stem = path.substringAfterLast('/').substringBeforeLast('.').lowercase()
                if (stem in depTokens) {
                    scoreByPath[path] = (scoreByPath[path] ?: 0) + 16
                }
            }
        }

        val prioritized = allPaths.sortedByDescending { scoreByPath[it] ?: 0 }
        val selected = mutableListOf<Pair<String, String>>()
        var usedChars = 0
        for (path in prioritized.take(profile.maxContextFiles)) {
            if (usedChars >= profile.maxContextChars) break
            val content = storage.readFile(projectId, path, maxChars = 6_000)
            if (content.isNotBlank() && usedChars + content.length <= profile.maxContextChars) {
                selected.add(path to content)
                usedChars += content.length
            }
        }

        ProjectContextBundle(
            treeSummary = treeSummary,
            selectedFiles = selected,
            symbols = symbols,
            totalFilesCount = allPaths.size,
            estimatedChars = usedChars
        )
    }
}
