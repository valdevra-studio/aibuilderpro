package com.example.core.agent

import com.example.core.common.FrameworkCategory
import com.example.core.common.FrameworkType

data class FilePatchSpec(
    val path: String,
    val search: String,
    val replace: String
)

object ProjectScaffolder {

    fun inferProjectName(prompt: String, framework: FrameworkType): String {
        val clean = prompt
            .replace(Regex("[^A-Za-z0-9\\s]"), " ")
            .replace(Regex("(?i)\\b(build|create|make|generate|develop|a|an|the|complete|native|android|web|app|application|with|for)\\b"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.length > 2 }
            .take(3)
            .joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
        return if (clean.length >= 3) clean.take(28) else when (framework.category) {
            FrameworkCategory.ANDROID -> "Android Studio App"
            FrameworkCategory.WEB_FRONTEND -> "Web Studio App"
            FrameworkCategory.BACKEND -> "Backend API Service"
            FrameworkCategory.SYSTEMS_OTHER -> "Starter Project"
        }
    }

    fun defaultDirectories(framework: FrameworkType): List<String> = when (framework) {
        FrameworkType.KOTLIN_COMPOSE, FrameworkType.ANDROID_JAVA -> listOf(
            "app/src/main/java/com/app/ui/theme",
            "app/src/main/java/com/app/ui/screens",
            "app/src/main/java/com/app/data",
            "app/src/main/java/com/app/viewmodel",
            "app/src/main/res/values",
            ".github/workflows"
        )
        FrameworkType.VANILLA_WEB -> listOf("src", "styles", "scripts")
        FrameworkType.REACT, FrameworkType.NEXTJS, FrameworkType.VUE,
        FrameworkType.SVELTE, FrameworkType.ANGULAR, FrameworkType.SOLIDJS,
        FrameworkType.ASTRO, FrameworkType.NUXT -> listOf(
            "src/components",
            "src/pages",
            "src/styles",
            "src/services",
            ".github/workflows"
        )
        FrameworkType.PYTHON_FASTAPI, FrameworkType.DJANGO, FrameworkType.FLASK -> listOf(
            "app/routers",
            "app/models",
            "app/services",
            "tests"
        )
        FrameworkType.NODE_EXPRESS, FrameworkType.NESTJS, FrameworkType.FASTIFY -> listOf(
            "src/routes",
            "src/controllers",
            "src/services",
            "src/models"
        )
        else -> listOf("src", "tests", "docs")
    }

    fun ciWorkflowFile(framework: FrameworkType, projectName: String): Pair<String, String> {
        val yaml = when (framework.category) {
            FrameworkCategory.ANDROID -> """
                name: Android CI - $projectName
                on: [push, pull_request]
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                      - uses: actions/setup-java@v4
                        with:
                          distribution: 'temurin'
                          java-version: '17'
                      - name: Build Debug APK
                        run: ./gradlew assembleDebug
            """.trimIndent()
            FrameworkCategory.WEB_FRONTEND, FrameworkCategory.BACKEND -> """
                name: CI - $projectName
                on: [push, pull_request]
                jobs:
                  verify:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                      - name: Run Project Checks
                        run: echo "Configure ${framework.packageManager.command} build & test steps"
            """.trimIndent()
            FrameworkCategory.SYSTEMS_OTHER -> """
                name: Build - $projectName
                on: [push]
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                      - name: Verify
                        run: echo "Ready for ${framework.displayName}"
            """.trimIndent()
        }
        return ".github/workflows/ci.yml" to yaml
    }

    fun defaultGitIgnore(framework: FrameworkType): String = when (framework.category) {
        FrameworkCategory.ANDROID -> """
            .gradle/
            build/
            local.properties
            *.apk
            *.aab
            .idea/
            *.iml
            .DS_Store
        """.trimIndent()
        FrameworkCategory.WEB_FRONTEND -> """
            node_modules/
            dist/
            build/
            .next/
            .nuxt/
            .svelte-kit/
            .env
            .env.local
            .DS_Store
        """.trimIndent()
        FrameworkCategory.BACKEND -> """
            __pycache__/
            *.py[cod]
            .venv/
            venv/
            node_modules/
            dist/
            target/
            .env
            .DS_Store
        """.trimIndent()
        FrameworkCategory.SYSTEMS_OTHER -> """
            build/
            target/
            .dart_tool/
            .env
            .DS_Store
        """.trimIndent()
    }

    internal fun normalizeParsedPath(rawPath: String): String {
        val cleaned = rawPath.trim()
            .removePrefix("file://")
            .removePrefix("./")
            .replace('\\', '/')
            .trimStart('/')
        if (cleaned.isBlank()) return ""
        val segments = cleaned.split('/')
        if (segments.any { it == ".." || it.isBlank() }) return ""
        return segments.joinToString("/")
    }

    private fun stripFenceWrapper(rawBody: String): String {
        var body = rawBody.removePrefix("\r\n").removePrefix("\n")
        if (body.endsWith("\r\n")) body = body.removeSuffix("\r\n")
        else if (body.endsWith("\n")) body = body.removeSuffix("\n")
        val trimmed = body.trim()
        if (trimmed.startsWith("```") && trimmed.endsWith("```") && trimmed.indexOf('\n') > 0) {
            return trimmed.substringAfter('\n').substringBeforeLast("```").trimEnd()
        }
        return body
    }

    /**
     * Parses <file path="...">content</file> blocks emitted by AI models,
     * recovering unclosed trailing <file> blocks on truncation and falling back
     * to markdown path + fenced code blocks if <file> tags are absent.
     */
    fun parseFileBlocks(rawResponse: String): List<Pair<String, String>> {
        val openRegex = Regex("""<file\b[^>]*\b(?:path|name)=["']([^"']+)["'][^>]*>""")
        val closeRegex = Regex("""</file>""")
        val results = linkedMapOf<String, String>()

        val opens = openRegex.findAll(rawResponse).toList()
        if (opens.isNotEmpty()) {
            for (idx in opens.indices) {
                val openMatch = opens[idx]
                val path = normalizeParsedPath(openMatch.groupValues[1])
                if (path.isBlank()) continue

                val bodyStart = openMatch.range.last + 1
                val nextOpenStart = opens.getOrNull(idx + 1)?.range?.first ?: rawResponse.length
                val closeMatch = closeRegex.find(rawResponse, startIndex = bodyStart)
                val bodyEnd = if (closeMatch != null && closeMatch.range.first < nextOpenStart) {
                    closeMatch.range.first
                } else if (idx == opens.lastIndex) {
                    // Recover truncated trailing <file> block if model hit max tokens
                    rawResponse.length
                } else {
                    continue
                }

                val body = ProCodeQualityValidator.sanitizeGeneratedFile(
                    path = path,
                    rawContent = stripFenceWrapper(rawResponse.substring(bodyStart, bodyEnd))
                )
                if (body.isNotBlank()) {
                    results[path] = body
                }
            }
            if (results.isNotEmpty()) {
                return results.entries.map { it.key to it.value }
            }
        }

        // Fallback: markdown heading/bold/inline path immediately followed by a fenced code block
        val mdFenceRegex = Regex(
            """(?:^|\n)(?:#{1,4}\s+|<!--\s*file:\s*|//\s*file:\s*|\*\*|`)([A-Za-z0-9_.\-/]+\.[A-Za-z0-9_]+)(?:\*\*|`|\s*-->)?\s*\r?\n```[^\n]*\r?\n([\s\S]*?)```"""
        )
        for (m in mdFenceRegex.findAll(rawResponse)) {
            val path = normalizeParsedPath(m.groupValues[1])
            val body = ProCodeQualityValidator.sanitizeGeneratedFile(path, m.groupValues[2])
            if (path.isNotBlank() && body.isNotBlank()) {
                results[path] = body
            }
        }
        return results.entries.map { it.key to it.value }
    }

    /**
     * Parses <delete path="..." /> or <delete path="...">...</delete> blocks emitted during refactors.
     */
    fun parseDeletePaths(rawResponse: String): List<String> {
        val deleteRegex = Regex("""<delete\b[^>]*\b(?:path|name)=["']([^"']+)["'][^>]*(?:/>|>\s*</delete>)""")
        return deleteRegex.findAll(rawResponse)
            .map { normalizeParsedPath(it.groupValues[1]) }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
    }

    /**
     * Parses surgical <patch path="..."><search>...</search><replace>...</replace></patch> blocks
     * for in-place edits on large existing files.
     */
    fun parsePatchBlocks(rawResponse: String): List<FilePatchSpec> {
        val patchRegex = Regex(
            """<patch\b[^>]*\b(?:path|name)=["']([^"']+)["'][^>]*>[\s\S]*?<search>([\s\S]*?)</search>[\s\S]*?<replace>([\s\S]*?)</replace>[\s\S]*?</patch>"""
        )
        return patchRegex.findAll(rawResponse).mapNotNull { m ->
            val path = normalizeParsedPath(m.groupValues[1])
            val search = stripFenceWrapper(m.groupValues[2])
            val replace = stripFenceWrapper(m.groupValues[3])
            if (path.isBlank() || search.isBlank()) null else FilePatchSpec(path, search, replace)
        }.toList()
    }

    /**
     * Applies one or more search/replace patch hunks to a file's content, returning updated text and applied count.
     */
    fun applyPatchHunks(original: String, hunks: List<FilePatchSpec>): Pair<String, Int> {
        var current = original.replace("\r\n", "\n")
        var applied = 0
        for (hunk in hunks) {
            val target = hunk.search.replace("\r\n", "\n")
            val replacement = hunk.replace.replace("\r\n", "\n")
            if (target in current) {
                current = current.replaceFirst(target, replacement)
                applied++
                continue
            }
            // Whitespace-tolerant line-slice fallback when indentation shifts slightly
            val targetLines = target.trim().lines().map { it.trim() }
            if (targetLines.isNotEmpty()) {
                val origLines = current.lines().toMutableList()
                val matchStart = (0..(origLines.size - targetLines.size)).firstOrNull { start ->
                    targetLines.indices.all { offset ->
                        origLines[start + offset].trim() == targetLines[offset]
                    }
                }
                if (matchStart != null) {
                    val before = origLines.subList(0, matchStart)
                    val after = origLines.subList(matchStart + targetLines.size, origLines.size)
                    val merged = before + replacement.lines() + after
                    current = merged.joinToString("\n")
                    applied++
                }
            }
        }
        return current to applied
    }

    /**
     * Strips <file>, <patch>, and <delete> directives to leave human-readable assistant prose.
     */
    fun stripDirectives(rawResponse: String): String = rawResponse
        .replace(Regex("""<file\b[^>]*\b(?:path|name)=["'][^"']+["'][^>]*>[\s\S]*?(?:</file>|$)"""), "")
        .replace(Regex("""<patch\b[^>]*\b(?:path|name)=["'][^"']+["'][^>]*>[\s\S]*?</patch>"""), "")
        .replace(Regex("""<delete\b[^>]*\b(?:path|name)=["'][^"']+["'][^>]*(?:/>|>\s*</delete>)"""), "")
        .trim()

    fun proGuidelinesFor(framework: FrameworkType): String = when (framework) {
        FrameworkType.KOTLIN_COMPOSE, FrameworkType.ANDROID_JAVA ->
            "Android Architecture Standards: Use MVVM (ViewModel + StateFlow), Material 3 theme tokens, " +
                "enableEdgeToEdge() with WindowInsets, 48.dp touch targets, accessible contentDescriptions, " +
                "clean loading/empty/error states, matching package declarations, and unit tests."
        FrameworkType.FLUTTER ->
            "Flutter Standards: Use Material 3 ThemeData, immutable state models, ChangeNotifier/Riverpod state, " +
                "clean async error/empty views, responsive LayoutBuilder, and widget tests."
        FrameworkType.REACT_NATIVE ->
            "React Native Standards: Use TypeScript strict interfaces, SafeAreaView, FlatList/SectionList, " +
                "accessible labels, clear service separation, and Jest tests."
        FrameworkType.VANILLA_WEB, FrameworkType.REACT, FrameworkType.NEXTJS, FrameworkType.VUE,
        FrameworkType.NUXT, FrameworkType.ANGULAR, FrameworkType.SVELTE, FrameworkType.SOLIDJS,
        FrameworkType.ASTRO ->
            "Web Frontend Standards: Define CSS custom properties/design tokens, responsive mobile-first layouts, " +
                "semantic HTML + ARIA labels, explicit loading/empty/error UI states, valid relative imports matching " +
                "exact filenames, and zero inline hardcoded secrets."
        FrameworkType.PYTHON_FASTAPI, FrameworkType.DJANGO, FrameworkType.FLASK,
        FrameworkType.NODE_EXPRESS, FrameworkType.NESTJS, FrameworkType.FASTIFY,
        FrameworkType.PHP_LARAVEL, FrameworkType.GO, FrameworkType.RUST ->
            "Backend API Standards: Include strict request validation (Pydantic/Zod/structs), structured JSON error responses, " +
                "a /health endpoint, .env.example for config secrets, modular router/service layers, and automated API tests."
        FrameworkType.CSHARP_DOTNET, FrameworkType.CPP, FrameworkType.SWIFT,
        FrameworkType.UNITY, FrameworkType.GODOT ->
            "Systems & App Standards: Clean modular separation, strict type safety, null/bounds validation, " +
                "non-blocking I/O or clean frame loops, and unit test coverage."
    }
}
