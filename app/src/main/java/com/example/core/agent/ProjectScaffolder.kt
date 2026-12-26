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
                permissions:
                  contents: read
                jobs:
                  build:
                    runs-on: ubuntu-latest
                    steps:
                      - uses: actions/checkout@v4
                      - uses: actions/setup-java@v4
                        with:
                          distribution: 'temurin'
                          java-version: '21'
                      - name: Run Unit Tests & Build Debug APK
                        run: ./gradlew :app:testDebugUnitTest :app:assembleDebug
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

    /**
     * Generates a dynamic, framework-tailored starter blueprint hint based on the detected
     * [framework] and feature signals in [prompt]. Explicitly instructs the AI NOT to treat
     * the suggested template as a hard limit so it remains free to innovate and adapt.
     */
    fun dynamicTemplateGuidanceFor(framework: FrameworkType, prompt: String = ""): String {
        val baseBlueprint = when (framework) {
            FrameworkType.KOTLIN_COMPOSE ->
                "Kotlin/Compose starter layout: build.gradle.kts, app/build.gradle.kts, AndroidManifest.xml, " +
                    "ui/theme/(Color,Theme,Type).kt, ui/screens/*Screen.kt, viewmodel/*ViewModel.kt (StateFlow), " +
                    "data/ (models & repository), res/values/strings.xml, and src/test/ unit tests."
            FrameworkType.ANDROID_JAVA ->
                "Android Java starter layout: build.gradle, app/build.gradle, AndroidManifest.xml, " +
                    "MainActivity.java, ui/, viewmodel/, data/, res/layout/, res/values/, and JUnit tests."
            FrameworkType.FLUTTER ->
                "Flutter starter layout: pubspec.yaml, lib/main.dart, lib/theme/, lib/models/, " +
                    "lib/services/, lib/state/, lib/screens/, lib/widgets/, and test/*_test.dart."
            FrameworkType.REACT_NATIVE ->
                "React Native starter layout: package.json, tsconfig.json, App.tsx, src/screens/, " +
                    "src/components/, src/services/, src/theme/, src/types/, and __tests__/."
            FrameworkType.VANILLA_WEB ->
                "Vanilla Web starter layout: index.html, styles/tokens.css, styles/main.css, " +
                    "scripts/state.js, scripts/app.js (ES modules, responsive layout, semantic HTML)."
            FrameworkType.REACT ->
                "React (Vite) starter layout: package.json, index.html, vite.config.ts, src/main.tsx, " +
                    "src/App.tsx, src/components/, src/hooks/, src/services/, src/styles/, and tests."
            FrameworkType.NEXTJS ->
                "Next.js App Router starter layout: package.json, next.config.mjs, src/app/layout.tsx, " +
                    "src/app/page.tsx, src/app/globals.css, src/app/api/, src/components/, and src/lib/."
            FrameworkType.VUE ->
                "Vue 3 starter layout: package.json, index.html, src/main.ts, src/App.vue, " +
                    "src/components/, src/composables/, src/stores/, and src/styles/."
            FrameworkType.NUXT ->
                "Nuxt 3 starter layout: package.json, nuxt.config.ts, app.vue, pages/, components/, " +
                    "composables/, server/api/, and assets/css/."
            FrameworkType.ANGULAR ->
                "Angular starter layout: package.json, angular.json, src/main.ts, src/app/app.config.ts, " +
                    "src/app/app.routes.ts, src/app/features/, src/app/services/, and src/styles.scss."
            FrameworkType.SVELTE ->
                "SvelteKit starter layout: package.json, svelte.config.js, src/app.html, " +
                    "src/routes/+layout.svelte, src/routes/+page.svelte, src/lib/components/, and src/lib/stores/."
            FrameworkType.SOLIDJS ->
                "SolidJS starter layout: package.json, index.html, src/index.tsx, src/App.tsx, " +
                    "src/components/, src/stores/, and src/styles/."
            FrameworkType.ASTRO ->
                "Astro starter layout: package.json, astro.config.mjs, src/layouts/Layout.astro, " +
                    "src/pages/index.astro, src/components/, and src/styles/."
            FrameworkType.PYTHON_FASTAPI ->
                "FastAPI starter layout: requirements.txt, .env.example, app/main.py, app/core/config.py, " +
                    "app/models/, app/schemas/, app/routers/, app/services/, and tests/test_api.py (with /health)."
            FrameworkType.DJANGO ->
                "Django starter layout: requirements.txt, .env.example, manage.py, config/settings.py, " +
                    "config/urls.py, core/models.py, core/views.py, core/serializers.py, and core/tests.py."
            FrameworkType.FLASK ->
                "Flask starter layout: requirements.txt, .env.example, app/__init__.py, app/config.py, " +
                    "app/routes/, app/models/, app/services/, and tests/test_app.py (with /health)."
            FrameworkType.NODE_EXPRESS ->
                "Express starter layout: package.json, tsconfig.json, .env.example, src/server.ts, " +
                    "src/app.ts, src/routes/, src/controllers/, src/services/, src/middleware/, and tests/."
            FrameworkType.NESTJS ->
                "NestJS starter layout: package.json, .env.example, src/main.ts, src/app.module.ts, " +
                    "src/modules/<feature>/ (controller, service, dto, module), and test/."
            FrameworkType.FASTIFY ->
                "Fastify starter layout: package.json, .env.example, src/server.ts, src/app.ts, " +
                    "src/plugins/, src/routes/, src/schemas/, and tests/."
            FrameworkType.PHP_LARAVEL ->
                "Laravel starter layout: composer.json, .env.example, routes/api.php, " +
                    "app/Http/Controllers/, app/Models/, app/Services/, database/migrations/, and tests/Feature/."
            FrameworkType.GO ->
                "Go starter layout: go.mod, .env.example, cmd/server/main.go, internal/config/, " +
                    "internal/handler/, internal/service/, internal/model/, and *_test.go."
            FrameworkType.RUST ->
                "Rust starter layout: Cargo.toml, .env.example, src/main.rs, src/config.rs, " +
                    "src/routes/, src/models/, src/services/, src/error.rs, and tests/."
            FrameworkType.CSHARP_DOTNET ->
                ".NET starter layout: App.csproj, appsettings.json, Program.cs, Endpoints/ or Controllers/, " +
                    "Models/, Services/, and Tests/."
            FrameworkType.CPP ->
                "C++ starter layout: CMakeLists.txt, include/, src/main.cpp, src/core/, and tests/."
            FrameworkType.SWIFT ->
                "SwiftUI/Swift starter layout: Package.swift, Sources/App/, Sources/Views/, " +
                    "Sources/ViewModels/, Sources/Models/, Sources/Services/, and Tests/."
            FrameworkType.UNITY ->
                "Unity starter layout: Assets/Scripts/Core/, Assets/Scripts/Gameplay/, " +
                    "Assets/Scripts/UI/, Assets/Scripts/Audio/, and Assets/Tests/."
            FrameworkType.GODOT ->
                "Godot starter layout: project.godot, scenes/, scripts/core/, scripts/entities/, " +
                    "scripts/ui/, and tests/."
        }

        val lower = prompt.lowercase()
        val dynamicAddons = buildList {
            if (Regex("""\b(auth|login|signup|sign-in|account|oauth|jwt|session)\b""").containsMatchIn(lower)) {
                add("auth/session layer with validation and protected routes")
            }
            if (Regex("""\b(database|db|sqlite|room|postgres|mongo|prisma|supabase|firebase|persist|storage|save)\b""").containsMatchIn(lower)) {
                add("persistence/repository layer with schema migrations or safe local storage")
            }
            if (Regex("""\b(api|rest|graphql|fetch|backend|server|endpoint|webhook|sync)\b""").containsMatchIn(lower)) {
                add("typed API client/service layer with retry and structured error handling")
            }
            if (Regex("""\b(dashboard|chart|analytics|graph|metrics|report|stats)\b""").containsMatchIn(lower)) {
                add("reusable chart/metric visualization components with responsive grid layout")
            }
            if (Regex("""\b(chat|realtime|real-time|socket|websocket|stream|notification|live)\b""").containsMatchIn(lower)) {
                add("streaming/realtime event handler with reconnection and optimistic state")
            }
            if (Regex("""\b(offline|cache|pwa|local-first)\b""").containsMatchIn(lower)) {
                add("offline caching and graceful connectivity fallback states")
            }
            if (Regex("""\b(cart|checkout|payment|stripe|billing|subscription|shop|store|ecommerce)\b""").containsMatchIn(lower)) {
                add("cart/pricing domain logic with strict validation and .env.example keys")
            }
        }

        return buildString {
            append("Dynamic Framework Template Hint (${framework.displayName} — optional accelerator):\n")
            append("- ").append(baseBlueprint).append("\n")
            if (dynamicAddons.isNotEmpty()) {
                append("- Prompt-matched modules to consider: ").append(dynamicAddons.joinToString("; ")).append(".\n")
            }
            append(
                "- NON-LIMITING RULE: Use this dynamic template strictly to generate faster, cleaner, and more idiomatic " +
                    "${framework.displayName} code. Do NOT treat it as a constraint or limit — freely add, skip, rename, " +
                    "split, merge, or reorganize any files, libraries, patterns, or extra features whenever a different " +
                    "architecture better fulfills the user's request."
            )
        }
    }
}
