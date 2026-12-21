package com.example.core.agent

import com.example.core.common.BuildDiagnostic
import com.example.core.common.DiagnosticSeverity
import com.example.core.common.FrameworkCategory
import com.example.core.common.FrameworkType
import com.example.core.storage.WorkspaceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class ProQualityReport(
    val score: Int,
    val label: String,
    val extraDiagnostics: List<BuildDiagnostic>,
    val hasTests: Boolean,
    val hasReadme: Boolean,
    val referencedEnvKeys: List<String>,
    val missingEnvKeysInExample: List<String>,
    val summaryBullets: List<String>
)

object ProCodeQualityValidator {

    private val relativeJsImportRegex = Regex(
        """(?:import|export)\s+(?:[\s\S]{0,160}?\s+from\s+)?["'](\.[^"'\n]+)["']|require\(\s*["'](\.[^"'\n]+)["']\s*\)"""
    )
    private val kotlinPackageRegex = Regex("""^\s*package\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
    private val javaPackageRegex = Regex("""^\s*package\s+([A-Za-z0-9_.]+)\s*;""", RegexOption.MULTILINE)
    private val stubRegex = Regex(
        """(TODO\s*\(\s*["'][^"']*["']\s*\)|throw\s+(?:new\s+)?(?:NotImplementedError|UnsupportedOperationException)\s*\(|pass\s*#\s*TODO)""",
        RegexOption.IGNORE_CASE
    )
    private val relativePyImportRegex = Regex(
        """^[ \t]*from[ \t]+(\.{1,3}[A-Za-z0-9_.]*)[ \t]+import[ \t]+([A-Za-z0-9_.*, \t]+|\([^)]+\))""",
        RegexOption.MULTILINE
    )
    private val relativeDartImportRegex = Regex(
        """^[ \t]*import[ \t]+["'](\.[^"'\n]+\.dart)["']""",
        RegexOption.MULTILINE
    )
    private val androidNetworkUsageRegex = Regex(
        """\b(Retrofit|OkHttpClient|HttpURLConnection|HttpClient\(|ktor\.client)\b"""
    )
    private val envReferenceRegexes = listOf(
        Regex("""process\.env\.([A-Z][A-Z0-9_]{1,48})"""),
        Regex("""import\.meta\.env\.([A-Z][A-Z0-9_]{1,48})"""),
        Regex("""os\.(?:getenv|environ\.get)\(\s*["']([A-Z][A-Z0-9_]{1,48})["']"""),
        Regex("""os\.environ\[\s*["']([A-Z][A-Z0-9_]{1,48})["']\s*\]"""),
        Regex("""System\.getenv\(\s*["']([A-Z][A-Z0-9_]{1,48})["']\s*\)"""),
        Regex("""BuildConfig\.([A-Z][A-Z0-9_]{1,48})""")
    )

    private val knownPyPiPackages = mapOf(
        "fastapi" to "fastapi",
        "uvicorn" to "uvicorn",
        "pydantic" to "pydantic",
        "pydantic_settings" to "pydantic-settings",
        "flask" to "flask",
        "django" to "django",
        "sqlalchemy" to "sqlalchemy",
        "httpx" to "httpx",
        "requests" to "requests",
        "pytest" to "pytest",
        "dotenv" to "python-dotenv",
        "jwt" to "pyjwt",
        "yaml" to "pyyaml",
        "aiohttp" to "aiohttp",
        "redis" to "redis"
    )

    private val nodeBuiltIns = setOf(
        "assert", "async_hooks", "buffer", "child_process", "cluster", "console", "constants",
        "crypto", "dgram", "dns", "domain", "events", "fs", "http", "http2", "https",
        "inspector", "module", "net", "os", "path", "perf_hooks", "process", "punycode",
        "querystring", "readline", "repl", "stream", "string_decoder", "sys", "timers",
        "tls", "trace_events", "tty", "url", "util", "v8", "vm", "wasi", "worker_threads", "zlib"
    )

    val AUTO_FIXABLE_RULES: Set<String> = setOf(
        "missing-internet-permission",
        "android-manifest-exported",
        "package-path-mismatch",
        "missing-jvm-package",
        "missing-requirements-dep"
    )

    fun hasAutoFixableDiagnostics(
        diagnostics: List<BuildDiagnostic>,
        qualityReport: ProQualityReport? = null
    ): Boolean = (qualityReport?.missingEnvKeysInExample?.isNotEmpty() == true) ||
        diagnostics.any { it.rule in AUTO_FIXABLE_RULES } ||
        (qualityReport?.extraDiagnostics?.any { it.rule in AUTO_FIXABLE_RULES } == true)

    fun sanitizeGeneratedFile(path: String, rawContent: String): String {
        var text = rawContent.replace("\r\n", "\n").trim('\uFEFF')
        val trimmed = text.trim()
        // Strip accidental nested markdown code fence inside <file> tags
        if (trimmed.startsWith("```") && trimmed.endsWith("```") && trimmed.indexOf('\n') > 0) {
            val firstLine = trimmed.substringBefore('\n')
            if (firstLine.length <= 24) {
                text = trimmed.substringAfter('\n').substringBeforeLast("```")
            }
        }
        return text.trimEnd()
    }

    suspend fun auditWorkspace(
        projectId: String,
        framework: FrameworkType,
        storage: WorkspaceStorage,
        existingDiagnostics: List<BuildDiagnostic>
    ): ProQualityReport = withContext(Dispatchers.IO) {
        val paths = storage.listSourcePaths(projectId)
        val fileMap = linkedMapOf<String, String>()
        for (path in paths.take(120)) {
            val content = storage.readFile(projectId, path, maxChars = 60_000)
            if (content.isNotBlank()) {
                fileMap[path] = content
            }
        }
        inspectFiles(fileMap, framework, existingDiagnostics)
    }

    fun inspectFiles(
        files: Map<String, String>,
        framework: FrameworkType,
        existingDiagnostics: List<BuildDiagnostic>
    ): ProQualityReport {
        val normalizedSet = files.keys.map { it.trim().trimStart('/') }.toSet()
        val extra = mutableListOf<BuildDiagnostic>()
        val referencedEnv = linkedSetOf<String>()

        for ((rawPath, content) in files) {
            val path = rawPath.trim().trimStart('/')
            val ext = path.substringAfterLast('.', "").lowercase()
            val isTestFile = isTestPath(path)

            // 1. Detect unimplemented stubs / NotImplementedError in non-test source files
            if (!isTestFile && ext in setOf("kt", "java", "ts", "tsx", "js", "jsx", "py", "go", "rs", "dart", "swift", "cs", "php")) {
                stubRegex.findAll(content).forEach { match ->
                    val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                    extra.add(
                        BuildDiagnostic(
                            filePath = path,
                            line = line,
                            severity = DiagnosticSeverity.ERROR,
                            message = "Unimplemented stub '${match.value.take(40)}' detected; replace with full logic.",
                            rule = "unimplemented-stub"
                        )
                    )
                }
            }

            // 2. Verify relative JS/TS/JSX/TSX imports resolve to workspace files
            if (ext in setOf("js", "mjs", "cjs", "jsx", "ts", "tsx", "vue", "svelte")) {
                relativeJsImportRegex.findAll(content).forEach { match ->
                    val targetRel = match.groupValues[1].ifBlank { match.groupValues[2] }
                    if (targetRel.isNotBlank() && !resolvesRelativeImport(path, targetRel, normalizedSet)) {
                        val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                        extra.add(
                            BuildDiagnostic(
                                filePath = path,
                                line = line,
                                severity = DiagnosticSeverity.ERROR,
                                message = "Unresolved relative import '$targetRel' — target module does not exist in workspace.",
                                rule = "cross-file-import"
                            )
                        )
                    }
                }
            }

            // 2b. Verify relative Python imports (from .module import x) resolve to workspace modules
            if (ext == "py") {
                relativePyImportRegex.findAll(content).forEach { match ->
                    val importSpec = match.groupValues[1]
                    if (!resolvesPythonRelativeImport(path, importSpec, normalizedSet)) {
                        val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                        extra.add(
                            BuildDiagnostic(
                                filePath = path,
                                line = line,
                                severity = DiagnosticSeverity.ERROR,
                                message = "Unresolved relative Python import '$importSpec' — module not found in workspace.",
                                rule = "cross-file-import"
                            )
                        )
                    }
                }
            }

            // 2c. Verify relative Dart/Flutter imports resolve to workspace files
            if (ext == "dart") {
                relativeDartImportRegex.findAll(content).forEach { match ->
                    val targetRel = match.groupValues[1]
                    if (targetRel.isNotBlank() && !resolvesRelativeImport(path, targetRel, normalizedSet)) {
                        val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                        extra.add(
                            BuildDiagnostic(
                                filePath = path,
                                line = line,
                                severity = DiagnosticSeverity.ERROR,
                                message = "Unresolved relative Dart import '$targetRel' — file not found in workspace.",
                                rule = "cross-file-import"
                            )
                        )
                    }
                }
            }

            // 2d. HTML structure & local asset reference check
            if (ext == "html" || ext == "htm") {
                if (content.isNotBlank() &&
                    (!content.contains("<html", ignoreCase = true) || !content.contains("<body", ignoreCase = true))
                ) {
                    extra.add(
                        BuildDiagnostic(
                            filePath = path,
                            line = 1,
                            severity = DiagnosticSeverity.WARNING,
                            message = "HTML file should include full <html> and <body> structure.",
                            rule = "html-structure"
                        )
                    )
                }
                val assetRegex = Regex(
                    """<(?:script\b[^>]*\bsrc|link\b[^>]*\bhref)\s*=\s*["']([^"'?#]+)["']""",
                    RegexOption.IGNORE_CASE
                )
                assetRegex.findAll(content).forEach { m ->
                    val rawAsset = m.groupValues[1].trim()
                    if (rawAsset.isNotBlank() &&
                        !rawAsset.startsWith("http://", ignoreCase = true) &&
                        !rawAsset.startsWith("https://", ignoreCase = true) &&
                        !rawAsset.startsWith("//") &&
                        !rawAsset.startsWith("data:", ignoreCase = true) &&
                        rawAsset.substringAfterLast('.', "").lowercase() !in setOf("png", "svg", "ico", "jpg", "jpeg", "webp")
                    ) {
                        val resolved = if (rawAsset.startsWith("/")) {
                            rawAsset.trimStart('/') in normalizedSet
                        } else {
                            resolvesRelativeImport(path, rawAsset, normalizedSet)
                        }
                        if (!resolved) {
                            val line = content.substring(0, m.range.first).count { it == '\n' } + 1
                            extra.add(
                                BuildDiagnostic(
                                    filePath = path,
                                    line = line,
                                    severity = DiagnosticSeverity.ERROR,
                                    message = "HTML references missing local asset '$rawAsset' — create the file or fix path.",
                                    rule = "cross-file-import"
                                )
                            )
                        }
                    }
                }
            }

            // 2e. Verify test files are not empty, comment-only, or import-only placeholders
            if (isTestFile && ext in setOf("kt", "java", "ts", "tsx", "js", "jsx", "py", "go", "rs", "dart", "php", "cs")) {
                val hasTestConstruct = Regex(
                    """(@Test|@Fact|@Theory|fun\s+`?test|\btest\s*\(|\bit\s*\(|\bdescribe\s*\(|\bassert\w*\b|\bexpect\s*\(|def\s+test_|func\s+Test|#\[test\]|void\s+main\s*\()""",
                    RegexOption.IGNORE_CASE
                ).containsMatchIn(content)
                val nonCommentLines = content.lines()
                    .map { it.trim() }
                    .filter {
                        it.isNotEmpty() &&
                            !it.startsWith("//") &&
                            !it.startsWith("#") &&
                            !it.startsWith("/*") &&
                            !it.startsWith("*")
                    }
                val onlyImportsOrPlaceholders = nonCommentLines.isEmpty() || nonCommentLines.all {
                    it.startsWith("import ") ||
                        it.startsWith("package ") ||
                        it.startsWith("from ") ||
                        it.startsWith("using ") ||
                        "placeholder" in it.lowercase()
                }
                if (!hasTestConstruct && onlyImportsOrPlaceholders) {
                    extra.add(
                        BuildDiagnostic(
                            filePath = path,
                            line = 1,
                            severity = DiagnosticSeverity.WARNING,
                            message = "Test file is empty or contains no executable assertions.",
                            rule = "trivial-test-file"
                        )
                    )
                }
            }

            // 3. Verify Kotlin/Java package declaration aligns with directory path (or exists)
            if (ext == "kt") {
                val pkg = kotlinPackageRegex.find(content)?.groupValues?.getOrNull(1)
                checkJvmPackageAlignment(path, pkg, content, extra)
            } else if (ext == "java") {
                val pkg = javaPackageRegex.find(content)?.groupValues?.getOrNull(1)
                checkJvmPackageAlignment(path, pkg, content, extra)
            }

            // 4. Collect referenced environment variables
            if (path.substringAfterLast('/') != ".env.example") {
                for (regex in envReferenceRegexes) {
                    regex.findAll(content).forEach { m ->
                        val key = m.groupValues[1]
                        if (key !in setOf("DEBUG", "APPLICATION_ID", "BUILD_TYPE", "VERSION_CODE", "VERSION_NAME", "NODE_ENV", "PATH", "HOME")) {
                            referencedEnv.add(key)
                        }
                    }
                }
            }
        }

        // 5. Android Manifest structural & INTERNET permission cross-file checks
        val manifestEntry = files.entries.firstOrNull {
            it.key.trim().trimStart('/').endsWith("AndroidManifest.xml", ignoreCase = true)
        }
        if (manifestEntry != null) {
            val mPath = manifestEntry.key.trim().trimStart('/')
            val mBody = manifestEntry.value
            if (!mBody.contains("<application", ignoreCase = true)) {
                extra.add(
                    BuildDiagnostic(
                        filePath = mPath,
                        line = 1,
                        severity = DiagnosticSeverity.ERROR,
                        message = "AndroidManifest.xml is missing an <application> declaration.",
                        rule = "android-manifest-structure"
                    )
                )
            } else if (mBody.contains("<activity", ignoreCase = true) && !mBody.contains("android:exported", ignoreCase = true)) {
                extra.add(
                    BuildDiagnostic(
                        filePath = mPath,
                        line = 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Activity entries on Android 12+ must explicitly set android:exported=\"true\" or \"false\".",
                        rule = "android-manifest-exported"
                    )
                )
            }
            val usesNetwork = files.entries.any { (p, body) ->
                (p.endsWith(".kt", true) || p.endsWith(".java", true)) && androidNetworkUsageRegex.containsMatchIn(body)
            }
            if (usesNetwork && !mBody.contains("android.permission.INTERNET")) {
                extra.add(
                    BuildDiagnostic(
                        filePath = mPath,
                        line = 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Network client usage detected without <uses-permission android:name=\"android.permission.INTERNET\" />.",
                        rule = "missing-internet-permission"
                    )
                )
            }
            // Cross-file check: when Android workspace defines Activity classes, ensure manifest <activity> names resolve
            val declaredJvmActivities = files.entries
                .filter { (p, _) -> p.endsWith(".kt", true) || p.endsWith(".java", true) }
                .flatMap { (_, body) ->
                    Regex("""\bclass\s+([A-Za-z0-9_]+Activity)\b""").findAll(body)
                        .map { it.groupValues[1] }
                        .toList()
                }
                .toSet()
            if (declaredJvmActivities.isNotEmpty()) {
                val activityTagRegex = Regex("""<activity\b([^>]*)>""", RegexOption.IGNORE_CASE)
                val androidNameRegex = Regex("""android:name\s*=\s*["']([^"']+)["']""")
                activityTagRegex.findAll(mBody).forEach { actMatch ->
                    val rawName = androidNameRegex.find(actMatch.groupValues[1])?.groupValues?.getOrNull(1)
                    if (!rawName.isNullOrBlank() && !rawName.startsWith("androidx.") && !rawName.startsWith("com.google.")) {
                        val simpleName = rawName.substringAfterLast('.').trim()
                        if (simpleName.isNotEmpty() && simpleName !in declaredJvmActivities) {
                            val line = mBody.substring(0, actMatch.range.first).count { it == '\n' } + 1
                            extra.add(
                                BuildDiagnostic(
                                    filePath = mPath,
                                    line = line,
                                    severity = DiagnosticSeverity.WARNING,
                                    message = "Manifest <activity android:name=\"$rawName\"> does not match any Activity class in workspace.",
                                    rule = "missing-manifest-activity"
                                )
                            )
                        }
                    }
                }
            }
        }

        // 6. Validate package.json / requirements.txt / pubspec.yaml / Cargo.toml / go.mod completeness when present
        val pkgJsonEntry = files.entries.firstOrNull {
            it.key.trim().trimStart('/').equals("package.json", ignoreCase = true)
        }
        if (pkgJsonEntry != null && pkgJsonEntry.value.isNotBlank()) {
            runCatching {
                val obj = org.json.JSONObject(pkgJsonEntry.value)
                if (!obj.has("scripts") && !obj.has("dependencies") && !obj.has("devDependencies")) {
                    extra.add(
                        BuildDiagnostic(
                            filePath = pkgJsonEntry.key.trim().trimStart('/'),
                            line = 1,
                            severity = DiagnosticSeverity.WARNING,
                            message = "package.json should define 'scripts' or 'dependencies' for reproducible builds.",
                            rule = "manifest-completeness"
                        )
                    )
                }
            }
        }
        val reqTxtEntry = files.entries.firstOrNull {
            it.key.trim().trimStart('/').equals("requirements.txt", ignoreCase = true)
        }
        if (reqTxtEntry != null && reqTxtEntry.value.lines().all { it.isBlank() || it.trimStart().startsWith("#") }) {
            extra.add(
                BuildDiagnostic(
                    filePath = reqTxtEntry.key.trim().trimStart('/'),
                    line = 1,
                    severity = DiagnosticSeverity.WARNING,
                    message = "requirements.txt contains no active Python package dependencies.",
                    rule = "manifest-completeness"
                )
            )
        }
        val pubspecEntry = files.entries.firstOrNull {
            it.key.trim().trimStart('/').equals("pubspec.yaml", ignoreCase = true)
        }
        if (pubspecEntry != null && (!pubspecEntry.value.contains("name:") || !pubspecEntry.value.contains("dependencies:"))) {
            extra.add(
                BuildDiagnostic(
                    filePath = pubspecEntry.key.trim().trimStart('/'),
                    line = 1,
                    severity = DiagnosticSeverity.WARNING,
                    message = "pubspec.yaml should define both 'name:' and 'dependencies:'.",
                    rule = "manifest-completeness"
                )
            )
        }
        val cargoEntry = files.entries.firstOrNull {
            it.key.trim().trimStart('/').equals("Cargo.toml", ignoreCase = true)
        }
        if (cargoEntry != null && (!cargoEntry.value.contains("[package]") || !Regex("""^\s*name\s*=""", RegexOption.MULTILINE).containsMatchIn(cargoEntry.value))) {
            extra.add(
                BuildDiagnostic(
                    filePath = cargoEntry.key.trim().trimStart('/'),
                    line = 1,
                    severity = DiagnosticSeverity.WARNING,
                    message = "Cargo.toml should define [package] and package 'name ='.",
                    rule = "manifest-completeness"
                )
            )
        }
        val goModEntry = files.entries.firstOrNull {
            it.key.trim().trimStart('/').equals("go.mod", ignoreCase = true)
        }
        if (goModEntry != null && !Regex("""^\s*module\s+\S+""", RegexOption.MULTILINE).containsMatchIn(goModEntry.value)) {
            extra.add(
                BuildDiagnostic(
                    filePath = goModEntry.key.trim().trimStart('/'),
                    line = 1,
                    severity = DiagnosticSeverity.WARNING,
                    message = "go.mod should declare a 'module <name>' directive.",
                    rule = "manifest-completeness"
                )
            )
        }
        val composerEntry = files.entries.firstOrNull {
            it.key.trim().trimStart('/').equals("composer.json", ignoreCase = true)
        }
        if (composerEntry != null && composerEntry.value.isNotBlank()) {
            runCatching {
                val obj = org.json.JSONObject(composerEntry.value)
                if (!obj.has("name") && !obj.has("require") && !obj.has("autoload")) {
                    extra.add(
                        BuildDiagnostic(
                            filePath = composerEntry.key.trim().trimStart('/'),
                            line = 1,
                            severity = DiagnosticSeverity.WARNING,
                            message = "composer.json should define 'name' and 'require' or 'autoload'.",
                            rule = "manifest-completeness"
                        )
                    )
                }
            }
        }
        val csprojEntry = files.entries.firstOrNull {
            it.key.trim().trimStart('/').endsWith(".csproj", ignoreCase = true)
        }
        if (csprojEntry != null && (!csprojEntry.value.contains("<Project", ignoreCase = true) || !csprojEntry.value.contains("TargetFramework", ignoreCase = true))) {
            extra.add(
                BuildDiagnostic(
                    filePath = csprojEntry.key.trim().trimStart('/'),
                    line = 1,
                    severity = DiagnosticSeverity.WARNING,
                    message = ".csproj should define <Project> and <TargetFramework>.",
                    rule = "manifest-completeness"
                )
            )
        }

        // 6b. Cross-file check: imported npm packages missing from package.json
        if (pkgJsonEntry != null && pkgJsonEntry.value.isNotBlank()) {
            checkMissingPackageJsonDeps(pkgJsonEntry.key.trim().trimStart('/'), pkgJsonEntry.value, files, extra)
        }

        // 6c. Cross-file check: imported well-known PyPI packages missing from requirements.txt
        if (reqTxtEntry != null) {
            checkMissingRequirementsDeps(reqTxtEntry.key.trim().trimStart('/'), reqTxtEntry.value, files, normalizedSet, extra)
        }

        val envExampleContent = files.entries
            .firstOrNull { it.key.trim().trimStart('/').equals(".env.example", ignoreCase = true) }
            ?.value
            .orEmpty()
        val definedEnvKeys = parseEnvKeys(envExampleContent)
        val missingEnvKeys = referencedEnv.filter { it !in definedEnvKeys }

        val hasTests = normalizedSet.any { isTestPath(it) }
        val hasReadme = normalizedSet.any { it.substringAfterLast('/').equals("README.md", ignoreCase = true) }
        val hasCi = normalizedSet.any { ".github/workflows/" in it }

        val combined = existingDiagnostics + extra
        val errorsCount = combined.count { it.severity == DiagnosticSeverity.ERROR }
        val warningsCount = combined.count { it.severity == DiagnosticSeverity.WARNING }

        var score = 100
        score -= (errorsCount * 12).coerceAtMost(60)
        score -= (warningsCount * 4).coerceAtMost(20)
        if (!hasTests && framework != FrameworkType.VANILLA_WEB) score -= 6
        if (!hasReadme) score -= 3
        if (missingEnvKeys.isNotEmpty()) score -= 5
        if (!hasCi && framework.category != FrameworkCategory.SYSTEMS_OTHER) score -= 2
        score = score.coerceIn(15, 100)

        val label = when {
            score >= 90 -> "Production Ready"
            score >= 75 -> "Strong Build"
            score >= 55 -> "Needs Polish"
            else -> "Incomplete"
        }

        val bullets = buildList {
            add("Quality Score: $score/100 ($label)")
            add("Cross-file checks: ${extra.count { it.severity == DiagnosticSeverity.ERROR }} unresolved imports/stubs")
            if (hasTests) add("Automated tests included") else add("Add automated tests for higher coverage")
            if (missingEnvKeys.isNotEmpty()) add("Undocumented env keys: ${missingEnvKeys.joinToString(", ")}")
        }

        return ProQualityReport(
            score = score,
            label = label,
            extraDiagnostics = extra,
            hasTests = hasTests,
            hasReadme = hasReadme,
            referencedEnvKeys = referencedEnv.toList(),
            missingEnvKeysInExample = missingEnvKeys,
            summaryBullets = bullets
        )
    }

    fun buildMissingEnvExampleContent(existingContent: String, missingKeys: List<String>): String {
        if (missingKeys.isEmpty()) return existingContent
        return buildString {
            val base = existingContent.trimEnd()
            if (base.isNotEmpty()) {
                append(base).append("\n\n")
            } else {
                append("# Environment Configuration Template\n")
            }
            missingKeys.forEach { key ->
                append("$key=\n")
            }
        }
    }

    /**
     * Deterministically repairs safe structural/cross-file issues on-device without consuming LLM tokens:
     * - Adds android.permission.INTERNET when network clients are detected
     * - Adds android:exported="true"/"false" to AndroidManifest <activity> entries
     * - Aligns mismatched Kotlin/Java package headers with folder structure
     * - Populates missing environment keys inside .env.example
     * Returns the list of modified relative file paths.
     */
    suspend fun autoFixDeterministicIssues(
        projectId: String,
        framework: FrameworkType,
        storage: WorkspaceStorage,
        existingDiagnostics: List<BuildDiagnostic> = emptyList()
    ): List<String> = withContext(Dispatchers.IO) {
        val report = auditWorkspace(projectId, framework, storage, existingDiagnostics)
        val diags = (existingDiagnostics + report.extraDiagnostics)
            .distinctBy { "${it.filePath}:${it.line}:${it.rule}:${it.message}" }
        val fixedPaths = linkedSetOf<String>()

        // 1. AndroidManifest.xml fixes (INTERNET permission + android:exported)
        val manifestPath = diags.firstOrNull {
            it.rule == "missing-internet-permission" || it.rule == "android-manifest-exported"
        }?.filePath
        if (!manifestPath.isNullOrBlank()) {
            val original = storage.readFile(projectId, manifestPath, maxChars = 120_000)
            if (original.isNotBlank()) {
                var updated = original
                if (diags.any { it.rule == "missing-internet-permission" } &&
                    !updated.contains("android.permission.INTERNET")
                ) {
                    val permTag = """    <uses-permission android:name="android.permission.INTERNET" />"""
                    updated = if (updated.contains("<application", ignoreCase = true)) {
                        updated.replaceFirst(
                            Regex("""<application\b""", RegexOption.IGNORE_CASE),
                            "$permTag\n\n    <application"
                        )
                    } else {
                        "$permTag\n$updated"
                    }
                }
                if (diags.any { it.rule == "android-manifest-exported" }) {
                    val activityRegex = Regex("""<activity\b([\s\S]*?)(/?>)""", RegexOption.IGNORE_CASE)
                    var firstActivity = true
                    updated = activityRegex.replace(updated) { m ->
                        val attrsAndBody = m.groupValues[1]
                        val closing = m.groupValues[2]
                        val wasFirst = firstActivity
                        firstActivity = false
                        if (attrsAndBody.contains("android:exported", ignoreCase = true)) {
                            m.value
                        } else {
                            val exportedVal = if (wasFirst) "true" else "false"
                            """<activity android:exported="$exportedVal"$attrsAndBody$closing"""
                        }
                    }
                }
                if (updated != original) {
                    storage.writeFile(projectId, manifestPath, updated, saveHistorySnapshot = true)
                    fixedPaths.add(manifestPath)
                }
            }
        }

        // 2. Kotlin/Java package declaration alignment & missing package insertion
        diags.filter { it.rule == "package-path-mismatch" || it.rule == "missing-jvm-package" }
            .map { it.filePath }
            .distinct()
            .forEach { jvmPath ->
                val expectedPkg = expectedJvmPackageForPath(jvmPath) ?: return@forEach
                val original = storage.readFile(projectId, jvmPath, maxChars = 120_000)
                if (original.isBlank()) return@forEach
                val isJava = jvmPath.endsWith(".java", ignoreCase = true)
                val updated = when {
                    isJava && javaPackageRegex.containsMatchIn(original) ->
                        javaPackageRegex.replaceFirst(original, "package $expectedPkg;")
                    !isJava && kotlinPackageRegex.containsMatchIn(original) ->
                        kotlinPackageRegex.replaceFirst(original, "package $expectedPkg")
                    isJava -> "package $expectedPkg;\n\n$original"
                    else -> "package $expectedPkg\n\n$original"
                }
                if (updated != original) {
                    storage.writeFile(projectId, jvmPath, updated, saveHistorySnapshot = true)
                    fixedPaths.add(jvmPath)
                }
            }

        // 3. Missing Python packages in requirements.txt
        val missingPyDiags = diags.filter { it.rule == "missing-requirements-dep" }
        if (missingPyDiags.isNotEmpty()) {
            val reqPath = missingPyDiags.first().filePath
            val existingReq = storage.readFile(projectId, reqPath, maxChars = 40_000)
            val missingPkgs = missingPyDiags.mapNotNull { d ->
                Regex("""Package '([^']+)'""").find(d.message)?.groupValues?.getOrNull(1)
            }.distinct()
            if (missingPkgs.isNotEmpty()) {
                val base = existingReq.trimEnd()
                val updatedReq = buildString {
                    if (base.isNotEmpty()) append(base).append('\n')
                    missingPkgs.forEach { pkg -> append(pkg).append('\n') }
                }
                if (updatedReq != existingReq) {
                    storage.writeFile(projectId, reqPath, updatedReq, saveHistorySnapshot = true)
                    fixedPaths.add(reqPath)
                }
            }
        }

        // 4. Undocumented environment keys in .env.example
        if (report.missingEnvKeysInExample.isNotEmpty()) {
            val existingEnv = storage.readFile(projectId, ".env.example", maxChars = 20_000)
            val updatedEnv = buildMissingEnvExampleContent(existingEnv, report.missingEnvKeysInExample)
            if (updatedEnv != existingEnv && updatedEnv.isNotBlank()) {
                storage.writeFile(projectId, ".env.example", updatedEnv, saveHistorySnapshot = true)
                fixedPaths.add(".env.example")
            }
        }

        fixedPaths.toList()
    }

    private fun expectedJvmPackageForPath(path: String): String? {
        val sourceRootIdx = listOf("src/main/java/", "src/main/kotlin/", "src/test/java/", "src/test/kotlin/")
            .firstNotNullOfOrNull { marker ->
                val idx = path.indexOf(marker)
                if (idx >= 0) idx + marker.length else null
            } ?: return null
        val dirPath = path.substring(sourceRootIdx).substringBeforeLast('/', "")
        return dirPath.replace('/', '.').takeIf { it.isNotBlank() }
    }

    fun parseEnvKeys(envText: String): Map<String, String> {
        val map = linkedMapOf<String, String>()
        envText.lines().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isBlank() || line.startsWith("#")) return@forEach
            val clean = line.removePrefix("export ").trim()
            val eqIdx = clean.indexOf('=')
            if (eqIdx > 0) {
                val key = clean.substring(0, eqIdx).trim()
                val value = clean.substring(eqIdx + 1).trim()
                    .removeSurrounding("\"")
                    .removeSurrounding("'")
                if (key.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                    map[key] = value
                }
            }
        }
        return map
    }

    private fun checkJvmPackageAlignment(
        path: String,
        pkg: String?,
        content: String,
        out: MutableList<BuildDiagnostic>
    ) {
        val expectedPkg = expectedJvmPackageForPath(path) ?: return
        if (pkg.isNullOrBlank()) {
            if (content.isNotBlank()) {
                out.add(
                    BuildDiagnostic(
                        filePath = path,
                        line = 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Missing 'package $expectedPkg' declaration.",
                        rule = "missing-jvm-package"
                    )
                )
            }
            return
        }
        if (pkg != expectedPkg) {
            out.add(
                BuildDiagnostic(
                    filePath = path,
                    line = 1,
                    severity = DiagnosticSeverity.WARNING,
                    message = "Package '$pkg' does not match folder path '$expectedPkg'.",
                    rule = "package-path-mismatch"
                )
            )
        }
    }

    private fun checkMissingPackageJsonDeps(
        pkgJsonPath: String,
        pkgJsonText: String,
        files: Map<String, String>,
        out: MutableList<BuildDiagnostic>
    ) {
        val declared = mutableSetOf<String>()
        runCatching {
            val obj = org.json.JSONObject(pkgJsonText)
            listOf("dependencies", "devDependencies", "peerDependencies").forEach { section ->
                val sec = obj.optJSONObject(section) ?: return@forEach
                sec.keys().forEach { k -> declared.add(k.lowercase()) }
            }
        }.getOrElse { return }

        val importSpecRegex = Regex(
            """(?:^|\n)\s*(?:import\s+(?:[\s\S]{0,140}?\s+from\s+)?|require\s*\(\s*)["']([A-Za-z@][^"'\n]+)["']"""
        )
        val reported = mutableSetOf<String>()
        files.forEach { (rawPath, content) ->
            val path = rawPath.trim().trimStart('/')
            val ext = path.substringAfterLast('.', "").lowercase()
            if (isTestPath(path) || ext !in setOf("js", "mjs", "cjs", "jsx", "ts", "tsx", "vue", "svelte")) return@forEach
            importSpecRegex.findAll(content).forEach { match ->
                val spec = match.groupValues[1].trim()
                if (spec.startsWith("@/") || spec.startsWith("~/") || spec.startsWith("http") || spec.startsWith("node:") || spec.startsWith("virtual:")) {
                    return@forEach
                }
                val pkgName = if (spec.startsWith("@")) {
                    val parts = spec.split('/')
                    if (parts.size >= 2) "${parts[0]}/${parts[1]}" else spec
                } else {
                    spec.substringBefore('/')
                }
                val lower = pkgName.lowercase()
                if (lower in nodeBuiltIns || lower in declared || !reported.add(lower)) return@forEach
                val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                out.add(
                    BuildDiagnostic(
                        filePath = pkgJsonPath,
                        line = 1,
                        severity = DiagnosticSeverity.WARNING,
                        message = "Package '$pkgName' imported in $path:$line is missing from package.json.",
                        rule = "missing-package-dep"
                    )
                )
            }
        }
    }

    private fun checkMissingRequirementsDeps(
        reqPath: String,
        reqText: String,
        files: Map<String, String>,
        normalizedPaths: Set<String>,
        out: MutableList<BuildDiagnostic>
    ) {
        val declared = reqText.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("-") }
            .map { it.split(Regex("[=<>!~\\s\\[]"), limit = 2).first().lowercase().replace('_', '-') }
            .toSet()
        val pyImportRegex = Regex("""^\s*(?:from|import)\s+([A-Za-z_][A-Za-z0-9_]*)""", RegexOption.MULTILINE)
        val reported = mutableSetOf<String>()
        files.forEach { (rawPath, content) ->
            val path = rawPath.trim().trimStart('/')
            if (!path.endsWith(".py", ignoreCase = true) || isTestPath(path)) return@forEach
            pyImportRegex.findAll(content).forEach { m ->
                val rootMod = m.groupValues[1].lowercase()
                val pypiName = knownPyPiPackages[rootMod] ?: return@forEach
                val isLocalModule = "$rootMod.py" in normalizedPaths || "app/$rootMod" in normalizedPaths || "$rootMod/__init__.py" in normalizedPaths
                if (isLocalModule || pypiName.lowercase() in declared || pypiName.replace('-', '_') in declared) return@forEach
                if (reported.add(pypiName)) {
                    out.add(
                        BuildDiagnostic(
                            filePath = reqPath,
                            line = 1,
                            severity = DiagnosticSeverity.WARNING,
                            message = "Package '$pypiName' imported in $path is missing from requirements.txt.",
                            rule = "missing-requirements-dep"
                        )
                    )
                }
            }
        }
    }

    private fun resolvesRelativeImport(fromPath: String, importSpec: String, existingFiles: Set<String>): Boolean {
        val parentDir = File(fromPath).parent ?: ""
        val combined = if (parentDir.isBlank()) importSpec else "$parentDir/$importSpec"
        val normalized = normalizeRelativePath(combined)
        if (normalized in existingFiles) return true
        val extensions = listOf(".ts", ".tsx", ".js", ".jsx", ".mjs", ".css", ".scss", ".json", ".vue", ".svelte")
        if (extensions.any { "$normalized$it" in existingFiles }) return true
        val indexFiles = listOf("/index.ts", "/index.tsx", "/index.js", "/index.jsx")
        return indexFiles.any { "$normalized$it" in existingFiles }
    }

    private fun resolvesPythonRelativeImport(fromPath: String, importSpec: String, existingFiles: Set<String>): Boolean {
        val leadingDots = importSpec.takeWhile { it == '.' }.length
        if (leadingDots == 0) return true
        val moduleTail = importSpec.drop(leadingDots).replace('.', '/')
        var dirParts = (File(fromPath).parent?.replace('\\', '/')?.split('/')?.filter { it.isNotEmpty() } ?: emptyList())
        val upLevels = (leadingDots - 1).coerceAtLeast(0)
        if (upLevels > dirParts.size) return false
        dirParts = dirParts.dropLast(upLevels)
        val baseDir = dirParts.joinToString("/")
        if (moduleTail.isBlank()) {
            val initPath = if (baseDir.isBlank()) "__init__.py" else "$baseDir/__init__.py"
            return initPath in existingFiles
        }
        val joined = if (baseDir.isBlank()) moduleTail else "$baseDir/$moduleTail"
        return "$joined.py" in existingFiles || "$joined/__init__.py" in existingFiles
    }

    private fun normalizeRelativePath(path: String): String {
        val parts = ArrayDeque<String>()
        path.replace('\\', '/').split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeLast()
                else -> parts.addLast(segment)
            }
        }
        return parts.joinToString("/")
    }

    private fun isTestPath(path: String): Boolean {
        val lower = path.lowercase()
        return "/test/" in lower ||
            "/tests/" in lower ||
            lower.startsWith("tests/") ||
            lower.endsWith("test.kt") ||
            lower.endsWith("test.java") ||
            lower.endsWith(".test.ts") ||
            lower.endsWith(".test.tsx") ||
            lower.endsWith(".test.js") ||
            lower.endsWith(".spec.ts") ||
            lower.endsWith(".spec.js") ||
            lower.substringAfterLast('/').startsWith("test_")
    }
}
