package com.valdevra.sdk.codegen

import com.valdevra.sdk.planner.ValdevraRequirementAnalyzer
import com.valdevra.sdk.security.ValdevraSecurityAuditor
import com.valdevra.sdk.testing.QualityGateReport
import com.valdevra.sdk.testing.ValdevraQualityGate
import kotlinx.serialization.Serializable

@Serializable
enum class ZeroTokenAction(val label: String, val shortLabel: String) {
    GENERATE_FULL_APP("Generate Full App", "Generate"),
    IMPROVE_APP("Improve App", "Improve"),
    REPAIR_APP("Repair App", "Repair"),
    MAKE_PRODUCTION_READY("Make Production Ready", "Production")
}

@Serializable
data class ZeroTokenStepOutcome(
    val title: String,
    val detail: String,
    val changesCount: Int,
    val passed: Boolean = true
)

@Serializable
data class ZeroTokenWorkspacePatch(
    val filesToWrite: Map<String, String>,
    val addedPaths: List<String>,
    val updatedPaths: List<String>,
    val repairedFiles: Map<String, List<String>>,
    val inferredDependencies: List<String>,
    val inferredPermissions: List<String>,
    val improvementsApplied: List<String>,
    val productionHardening: List<String>,
    val steps: List<ZeroTokenStepOutcome>,
    val qualityGateBefore: QualityGateReport? = null,
    val qualityGateAfter: QualityGateReport,
    val securityPassed: Boolean,
    val securityFindingsCount: Int,
    val durationMs: Long
) {
    val totalChanges: Int get() = addedPaths.size + updatedPaths.size
}

@Serializable
data class ZeroTokenRunReport(
    val action: ZeroTokenAction,
    val projectId: String,
    val projectName: String,
    val architectureTier: String = "",
    val addedPaths: List<String>,
    val updatedPaths: List<String>,
    val repairedFiles: Map<String, List<String>>,
    val inferredDependencies: List<String>,
    val inferredPermissions: List<String>,
    val improvementsApplied: List<String>,
    val productionHardening: List<String>,
    val steps: List<ZeroTokenStepOutcome>,
    val qualityGateBefore: QualityGateReport? = null,
    val qualityGateAfter: QualityGateReport,
    val securityPassed: Boolean,
    val securityFindingsCount: Int,
    val tokensUsed: Int = 0,
    val durationMs: Long
) {
    val totalChanges: Int get() = addedPaths.size + updatedPaths.size
}

/**
 * Deterministic Zero-Tokens engine that repairs, improves, and hardens native Android
 * Kotlin/Compose projects locally with 0 LLM tokens and full Play-policy hygiene.
 */
object ValdevraZeroTokenEngine {

    private val broadStoragePermRegex = Regex(
        """<uses-permission[^>]*android:name="android\.permission\.(?:READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|READ_MEDIA_IMAGES|READ_MEDIA_VIDEO|MANAGE_EXTERNAL_STORAGE)"[^>]*/?>\s*\n?""",
        setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
    )
    private val supportedRepairExts = setOf("kt", "java", "kts", "js", "ts", "tsx", "jsx", "py", "xml", "json", "css")

    /**
     * Repairs syntax, packages, imports, braces, fenced outputs, manifest android:exported,
     * cleartext HTTP flags, and missing Gradle/Manifest dependencies locally.
     */
    fun repairWorkspace(
        projectName: String,
        existingFiles: Map<String, String>
    ): ZeroTokenWorkspacePatch {
        val startMs = System.currentTimeMillis()
        val beforeGate = ValdevraQualityGate.evaluate(projectName, existingFiles)
        val working = LinkedHashMap(existingFiles)
        val added = linkedSetOf<String>()
        val updated = linkedSetOf<String>()
        val repaired = linkedMapOf<String, List<String>>()
        val steps = mutableListOf<ZeroTokenStepOutcome>()

        // 1. Deterministic source file repairs
        working.keys.toList().forEach { path ->
            val ext = path.substringAfterLast('.', "").lowercase()
            if (ext !in supportedRepairExts) return@forEach
            val original = working[path] ?: return@forEach
            if (original.isBlank()) return@forEach
            val outcome = ValdevraAutoRepair.repairGeneratedFile(path, original)
            if (outcome.wasRepaired && outcome.content != original) {
                working[path] = outcome.content
                updated.add(path)
                repaired[path] = outcome.appliedFixes
            }
        }
        steps.add(
            ZeroTokenStepOutcome(
                title = "Source Repair",
                detail = "${repaired.size} file(s) repaired (${repaired.values.sumOf { it.size }} fix(es))",
                changesCount = repaired.size
            )
        )

        // 2. Manifest android:exported & cleartext HTTP repair
        val manifestFixes = mutableListOf<String>()
        working.keys.filter { it.substringAfterLast('/').equals("AndroidManifest.xml", true) }.forEach { path ->
            val original = working[path] ?: return@forEach
            val fixed = repairManifestCompliance(original, stripBroadStorage = false)
            if (fixed.content != original) {
                working[path] = fixed.content
                updated.add(path)
                manifestFixes.addAll(fixed.notes)
                repaired[path] = (repaired[path].orEmpty() + fixed.notes).distinct()
            }
        }
        steps.add(
            ZeroTokenStepOutcome(
                title = "Manifest Hygiene",
                detail = if (manifestFixes.isEmpty()) "All components compliant" else manifestFixes.joinToString(", "),
                changesCount = manifestFixes.size
            )
        )

        // 3. Gradle & skeleton dependency sync (only patch/add missing essentials)
        val skeleton = ValdevraAndroidProjectSynthesizer.completeProjectSkeleton(projectName, working)
        skeleton.filesToWrite.forEach { (path, content) ->
            if (!working.containsKey(path)) {
                working[path] = content
                added.add(path)
            } else if (working[path] != content) {
                working[path] = content
                updated.add(path)
            }
        }
        steps.add(
            ZeroTokenStepOutcome(
                title = "Skeleton & Dependencies",
                detail = "${skeleton.addedPaths.size} added, ${skeleton.updatedPaths.size} updated · ${skeleton.inferredDependencies.size} dep(s)",
                changesCount = skeleton.totalChanges
            )
        )

        val filesToWrite = (added + updated).associateWith { working.getValue(it) }
        val afterGate = ValdevraQualityGate.evaluate(projectName, working)
        val sec = ValdevraSecurityAuditor.auditFiles(working)

        return ZeroTokenWorkspacePatch(
            filesToWrite = filesToWrite,
            addedPaths = added.toList(),
            updatedPaths = updated.toList(),
            repairedFiles = repaired,
            inferredDependencies = skeleton.inferredDependencies,
            inferredPermissions = skeleton.inferredPermissions,
            improvementsApplied = emptyList(),
            productionHardening = manifestFixes,
            steps = steps,
            qualityGateBefore = beforeGate,
            qualityGateAfter = afterGate,
            securityPassed = sec.passed,
            securityFindingsCount = sec.findings.size,
            durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    /**
     * Deterministically upgrades an existing Android workspace: adds edge-to-edge,
     * Compose accessibility labels, RTL support, Play-compliant permission cleanup,
     * missing Theme/Test/README/Gradle skeleton files, and inferred dependencies.
     */
    fun improveWorkspace(
        projectName: String,
        existingFiles: Map<String, String>
    ): ZeroTokenWorkspacePatch {
        val startMs = System.currentTimeMillis()
        val beforeGate = ValdevraQualityGate.evaluate(projectName, existingFiles)
        val working = LinkedHashMap(existingFiles)
        val added = linkedSetOf<String>()
        val updated = linkedSetOf<String>()
        val improvements = mutableListOf<String>()
        val steps = mutableListOf<ZeroTokenStepOutcome>()

        // 1. Edge-to-edge inside ComponentActivity subclasses
        var edgeCount = 0
        working.keys.filter { it.endsWith(".kt", true) && !it.contains("/test/", true) }.forEach { path ->
            val original = working[path] ?: return@forEach
            val upgraded = ensureEdgeToEdge(original)
            if (upgraded != original) {
                working[path] = upgraded
                updated.add(path)
                edgeCount++
            }
        }
        if (edgeCount > 0) improvements.add("Enabled edge-to-edge in $edgeCount Activity file(s)")

        // 2. Compose accessibility label hygiene for simple Icon() calls missing contentDescription
        var a11yCount = 0
        working.keys.filter { it.endsWith(".kt", true) && !it.contains("/test/", true) }.forEach { path ->
            val original = working[path] ?: return@forEach
            val fixed = addMissingIconContentDescriptions(original)
            if (fixed.changedCount > 0 && fixed.content != original) {
                working[path] = fixed.content
                updated.add(path)
                a11yCount += fixed.changedCount
            }
        }
        if (a11yCount > 0) improvements.add("Added $a11yCount accessibility contentDescription label(s)")
        steps.add(
            ZeroTokenStepOutcome(
                title = "UX & Accessibility",
                detail = "Edge-to-edge: $edgeCount · Accessibility labels: $a11yCount",
                changesCount = edgeCount + a11yCount
            )
        )

        // 3. Manifest RTL + Play-policy broad storage removal + cleartext HTTP off
        val manifestNotes = mutableListOf<String>()
        working.keys.filter { it.substringAfterLast('/').equals("AndroidManifest.xml", true) }.forEach { path ->
            val original = working[path] ?: return@forEach
            val fixed = repairManifestCompliance(original, stripBroadStorage = true, ensureRtl = true)
            if (fixed.content != original) {
                working[path] = fixed.content
                updated.add(path)
                manifestNotes.addAll(fixed.notes)
            }
        }
        improvements.addAll(manifestNotes)
        steps.add(
            ZeroTokenStepOutcome(
                title = "Policy & Manifest Polish",
                detail = if (manifestNotes.isEmpty()) "Manifest already polished" else manifestNotes.joinToString(", "),
                changesCount = manifestNotes.size
            )
        )

        // 4. Complete missing skeleton (Theme, MainActivity, Gradle, Manifest, Unit Test, README)
        val skeleton = ValdevraAndroidProjectSynthesizer.completeProjectSkeleton(projectName, working)
        skeleton.filesToWrite.forEach { (path, content) ->
            if (!working.containsKey(path)) {
                working[path] = content
                added.add(path)
            } else if (working[path] != content) {
                working[path] = content
                updated.add(path)
            }
        }
        if (skeleton.addedPaths.isNotEmpty()) {
            improvements.add("Added ${skeleton.addedPaths.size} missing Android Studio file(s)")
        }
        if (skeleton.inferredDependencies.isNotEmpty()) {
            improvements.add("Verified ${skeleton.inferredDependencies.size} inferred Gradle dependency rule(s)")
        }
        steps.add(
            ZeroTokenStepOutcome(
                title = "Architecture Completion",
                detail = "${skeleton.addedPaths.size} added, ${skeleton.updatedPaths.size} updated",
                changesCount = skeleton.totalChanges
            )
        )

        val filesToWrite = (added + updated).associateWith { working.getValue(it) }
        val afterGate = ValdevraQualityGate.evaluate(projectName, working)
        val sec = ValdevraSecurityAuditor.auditFiles(working)

        return ZeroTokenWorkspacePatch(
            filesToWrite = filesToWrite,
            addedPaths = added.toList(),
            updatedPaths = updated.toList(),
            repairedFiles = emptyMap(),
            inferredDependencies = skeleton.inferredDependencies,
            inferredPermissions = skeleton.inferredPermissions,
            improvementsApplied = improvements,
            productionHardening = emptyList(),
            steps = steps,
            qualityGateBefore = beforeGate,
            qualityGateAfter = afterGate,
            securityPassed = sec.passed,
            securityFindingsCount = sec.findings.size,
            durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    /**
     * Full Zero-Tokens production-readiness pipeline:
     * Repair -> Improve -> R8/ProGuard keep rules -> Release minify/shrink config ->
     * Privacy/Backup hardening -> Play title length check -> Release checklist -> 7-check Quality Gate.
     */
    fun makeProductionReady(
        projectName: String,
        existingFiles: Map<String, String>
    ): ZeroTokenWorkspacePatch {
        val startMs = System.currentTimeMillis()
        val beforeGate = ValdevraQualityGate.evaluate(projectName, existingFiles)
        val working = LinkedHashMap(existingFiles)
        val added = linkedSetOf<String>()
        val updated = linkedSetOf<String>()
        val hardening = mutableListOf<String>()

        // Stage 1: Repair
        val repairPatch = repairWorkspace(projectName, working)
        working.putAll(repairPatch.filesToWrite)
        added.addAll(repairPatch.addedPaths)
        updated.addAll(repairPatch.updatedPaths.filter { it !in added })

        // Stage 2: Improve
        val improvePatch = improveWorkspace(projectName, working)
        working.putAll(improvePatch.filesToWrite)
        added.addAll(improvePatch.addedPaths.filter { it !in updated })
        updated.addAll(improvePatch.updatedPaths.filter { it !in added })

        // Stage 3: Privacy & backup hardening on AndroidManifest.xml
        val manifestPath = working.keys.firstOrNull { it.substringAfterLast('/').equals("AndroidManifest.xml", true) }
        if (manifestPath != null) {
            val original = working.getValue(manifestPath)
            val hardenedManifest = if (
                original.contains("""android:allowBackup="true"""") &&
                !original.contains("dataExtractionRules") &&
                !original.contains("fullBackupContent")
            ) {
                original.replace("""android:allowBackup="true"""", """android:allowBackup="false"""")
            } else {
                original
            }
            if (hardenedManifest != original) {
                working[manifestPath] = hardenedManifest
                if (manifestPath !in added) updated.add(manifestPath)
                hardening.add("Set android:allowBackup=\"false\" for privacy hardening")
            }
        }

        // Stage 4: Play-compliant app_name (<= 30 chars)
        val stringsPath = working.keys.firstOrNull { it.endsWith("res/values/strings.xml", true) }
        if (stringsPath != null) {
            val original = working.getValue(stringsPath)
            val appNameRegex = Regex("""(<string\s+name="app_name">)([^<]+)(</string>)""")
            val clamped = appNameRegex.replace(original) { m ->
                val raw = m.groupValues[2].trim()
                val safe = raw.take(30).trim()
                if (safe != raw) {
                    hardening.add("Trimmed app_name to ${safe.length} chars (Play policy <=30)")
                }
                "${m.groupValues[1]}$safe${m.groupValues[3]}"
            }
            if (clamped != original) {
                working[stringsPath] = clamped
                if (stringsPath !in added) updated.add(stringsPath)
            }
        }

        // Stage 5: Tailored ProGuard / R8 keep rules
        val allSource = working.entries
            .filter { (p, _) -> p.endsWith(".kt", true) || p.endsWith(".gradle.kts", true) }
            .joinToString("\n") { it.value }
        val proguardPath = "app/proguard-rules.pro"
        val tailoredProguard = buildProguardRules(allSource)
        if (!working.containsKey(proguardPath) || working[proguardPath].orEmpty().lines().size <= 2) {
            val existed = working.containsKey(proguardPath)
            working[proguardPath] = tailoredProguard
            if (existed && proguardPath !in added) updated.add(proguardPath) else added.add(proguardPath)
            hardening.add("Generated tailored R8/ProGuard keep rules")
        }

        // Stage 6: Release buildType minification & resource shrinking in app/build.gradle.kts
        val appGradlePath = "app/build.gradle.kts"
        val existingGradle = working[appGradlePath]
        if (existingGradle != null) {
            val hardenedGradle = ensureReleaseBuildTypeHardening(existingGradle)
            if (hardenedGradle != existingGradle) {
                working[appGradlePath] = hardenedGradle
                if (appGradlePath !in added) updated.add(appGradlePath)
                hardening.add("Enabled R8 minification and resource shrinking for release")
            }
        }

        val afterGateBeforeChecklist = ValdevraQualityGate.evaluate(projectName, working)
        val secReport = ValdevraSecurityAuditor.auditFiles(working)
        val releaseReport = com.valdevra.sdk.testing.ValdevraReleaseGate.evaluate(
            projectId = projectName,
            projectName = projectName,
            files = working
        )

        // Stage 7: Write RELEASE_CHECKLIST.md
        val analysis = ValdevraRequirementAnalyzer.analyze(projectName)
        val checklistPath = "RELEASE_CHECKLIST.md"
        val checklist = buildString {
            appendLine("# Release Readiness Checklist — $projectName")
            appendLine()
            appendLine("- **Engine:** Valdevra Zero-Tokens Pipeline (0 LLM tokens used)")
            appendLine("- **Architecture:** ${analysis.architectureTier.label}")
            appendLine("- **Release Gate Status:** `${releaseReport.currentStatus.name}` (${releaseReport.currentStatus.label})")
            if (releaseReport.currentFingerprint.isNotBlank()) {
                appendLine("- **Source Fingerprint:** `${releaseReport.currentFingerprint}`")
            }
            appendLine("- **Quality Gate:** ${afterGateBeforeChecklist.passedCount}/${afterGateBeforeChecklist.totalCount} (${if (afterGateBeforeChecklist.gatePassed) "PASSED" else "NEEDS_ATTENTION"})")
            appendLine("- **Security Audit:** ${if (secReport.passed) "PASSED" else "ISSUES FOUND"} (${secReport.findings.size} finding(s))")
            appendLine()
            appendLine("## Automated Checks")
            afterGateBeforeChecklist.checks.forEach { c ->
                val mark = if (c.passed) "x" else " "
                appendLine("- [$mark] **${c.title}** — ${c.evidence}")
            }
            appendLine()
            appendLine("## Google Play Readiness")
            releaseReport.playReadiness.forEach { item ->
                val badge = if (item.passed) "x" else " "
                appendLine("- [$badge] **${item.title}** — ${item.detail}")
            }
            if (hardening.isNotEmpty()) {
                appendLine()
                appendLine("## Production Hardening Applied")
                hardening.forEach { appendLine("- $it") }
            }
            appendLine()
            appendLine("## Before Publishing to Google Play")
            appendLine("- [ ] Export ZIP or push to GitHub Actions (`.github/workflows/android-ci.yml`) and run `testDebugUnitTest assembleDebug` to advance to `BUILD_VERIFIED` / `TEST_VERIFIED`.")
            appendLine("- [ ] Configure release signing via your secure keystore or CI secrets (never commit keys).")
            appendLine("- [ ] Test on a real Android device across light/dark theme and large font sizes.")
        }.trim() + "\n"
        val checklistExisted = working.containsKey(checklistPath)
        if (working[checklistPath] != checklist) {
            working[checklistPath] = checklist
            if (checklistExisted && checklistPath !in added) updated.add(checklistPath) else added.add(checklistPath)
        }

        val afterGate = ValdevraQualityGate.evaluate(projectName, working)
        val filesToWrite = (added + updated).associateWith { working.getValue(it) }
        val allDeps = (repairPatch.inferredDependencies + improvePatch.inferredDependencies).distinct()
        val allPerms = (repairPatch.inferredPermissions + improvePatch.inferredPermissions).distinct()
        val steps = buildList {
            addAll(repairPatch.steps)
            addAll(improvePatch.steps)
            add(
                ZeroTokenStepOutcome(
                    title = "Production Hardening",
                    detail = if (hardening.isEmpty()) "Release rules verified" else "${hardening.size} hardening step(s) applied",
                    changesCount = hardening.size
                )
            )
            add(
                ZeroTokenStepOutcome(
                    title = "Final Quality Gate",
                    detail = "${afterGate.passedCount}/${afterGate.totalCount} checks · ${if (afterGate.gatePassed) "PASSED" else "NEEDS_ATTENTION"}",
                    changesCount = 0,
                    passed = afterGate.gatePassed
                )
            )
        }

        return ZeroTokenWorkspacePatch(
            filesToWrite = filesToWrite,
            addedPaths = added.toList(),
            updatedPaths = updated.toList(),
            repairedFiles = repairPatch.repairedFiles,
            inferredDependencies = allDeps,
            inferredPermissions = allPerms,
            improvementsApplied = improvePatch.improvementsApplied,
            productionHardening = hardening,
            steps = steps,
            qualityGateBefore = beforeGate,
            qualityGateAfter = afterGate,
            securityPassed = secReport.passed,
            securityFindingsCount = secReport.findings.size,
            durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
        )
    }

    private data class ManifestFixResult(val content: String, val notes: List<String>)

    private fun repairManifestCompliance(
        existing: String,
        stripBroadStorage: Boolean,
        ensureRtl: Boolean = false
    ): ManifestFixResult {
        var content = existing
        val notes = mutableListOf<String>()

        if (stripBroadStorage && broadStoragePermRegex.containsMatchIn(content)) {
            content = content.replace(broadStoragePermRegex, "")
            notes.add("Removed broad storage permission(s)")
        }

        if (content.contains("""android:usesCleartextTraffic="true"""", ignoreCase = true)) {
            content = content.replace(
                Regex("""android:usesCleartextTraffic\s*=\s*"true"""", RegexOption.IGNORE_CASE),
                """android:usesCleartextTraffic="false""""
            )
            notes.add("Disabled cleartext HTTP traffic")
        }

        // Ensure android:exported on <activity>, <service>, and <receiver> declaring <intent-filter>
        val componentRegex = Regex("""<(activity|service|receiver)\b([\s\S]*?)>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE)
        var exportedCount = 0
        content = componentRegex.replace(content) { m ->
            val tag = m.groupValues[1]
            val attrs = m.groupValues[2]
            val body = m.groupValues[3]
            if (body.contains("<intent-filter", ignoreCase = true) &&
                !attrs.contains("android:exported=", ignoreCase = true)
            ) {
                exportedCount++
                val isLauncher = body.contains("android.intent.action.MAIN", ignoreCase = true)
                """<$tag android:exported="${if (isLauncher) "true" else "false"}"$attrs>$body</$tag>"""
            } else {
                m.value
            }
        }
        if (exportedCount > 0) notes.add("Added android:exported on $exportedCount component(s)")

        if (ensureRtl && content.contains("<application") && !content.contains("android:supportsRtl")) {
            content = content.replaceFirst(
                Regex("""<application\b"""),
                """<application android:supportsRtl="true""""
            )
            notes.add("Enabled RTL layout support")
        }

        return ManifestFixResult(content, notes)
    }

    private fun ensureEdgeToEdge(content: String): String {
        if (!content.contains("ComponentActivity") || !content.contains("super.onCreate(")) return content
        if (content.contains("enableEdgeToEdge(")) return content
        var updated = content.replaceFirst(
            Regex("""(super\.onCreate\([^)]*\))"""),
            "$1\n        enableEdgeToEdge()"
        )
        if (!updated.contains("import androidx.activity.enableEdgeToEdge")) {
            val lines = updated.lines().toMutableList()
            val lastImport = lines.indexOfLast { it.trimStart().startsWith("import ") }
            if (lastImport >= 0) {
                lines.add(lastImport + 1, "import androidx.activity.enableEdgeToEdge")
            } else {
                val pkgIdx = lines.indexOfFirst { it.trimStart().startsWith("package ") }
                if (pkgIdx >= 0) lines.add(pkgIdx + 1, "import androidx.activity.enableEdgeToEdge")
            }
            updated = lines.joinToString("\n")
        }
        return updated
    }

    private data class A11yResult(val content: String, val changedCount: Int)

    private fun addMissingIconContentDescriptions(content: String): A11yResult {
        if (!content.contains("Icon(") || content.contains("contentDescription")) {
            return A11yResult(content, 0)
        }
        var count = 0
        // Safe single-line Icon(Icons.X.Y) replacement where contentDescription is absent
        val simpleIconRegex = Regex("""\bIcon\s*\(\s*(Icons\.(?:Rounded|Outlined|Filled|Default|AutoMirrored(?:\.Rounded|\.Outlined)?)\.([A-Za-z0-9_]+))\s*\)""")
        val updated = simpleIconRegex.replace(content) { m ->
            count++
            val label = m.groupValues[2].replace(Regex("""([a-z])([A-Z])"""), "$1 $2")
            """Icon(${m.groupValues[1]}, contentDescription = "$label")"""
        }
        return A11yResult(updated, count)
    }

    private fun buildProguardRules(allSource: String): String = buildString {
        appendLine("# Valdevra Zero-Tokens ProGuard / R8 Keep Rules")
        appendLine("-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod")
        appendLine()
        if (allSource.contains("kotlinx.serialization") || allSource.contains("@Serializable")) {
            appendLine("# Kotlin Serialization")
            appendLine("-keepattributes RuntimeVisibleAnnotations, AnnotationDefault")
            appendLine("-keepclassmembers class kotlinx.serialization.json.** { *; }")
            appendLine("-if @kotlinx.serialization.Serializable class **")
            appendLine("-keepclassmembers class <1> { static <1>${'$'}Companion Companion; }")
            appendLine()
        }
        if (allSource.contains("androidx.room") || allSource.contains("RoomDatabase")) {
            appendLine("# Room Database")
            appendLine("-keep class * extends androidx.room.RoomDatabase")
            appendLine("-dontwarn androidx.room.paging.**")
            appendLine()
        }
        if (allSource.contains("retrofit2") || allSource.contains("okhttp3")) {
            appendLine("# Retrofit & OkHttp")
            appendLine("-dontwarn okhttp3.**")
            appendLine("-dontwarn okio.**")
            appendLine("-keepattributes Signature, Exceptions")
            appendLine("-keepclassmembers,allowshrinking,allowobfuscation interface * { @retrofit2.http.* <methods>; }")
            appendLine()
        }
        appendLine("# Keep line numbers for crash diagnostics")
        appendLine("-renamesourcefileattribute SourceFile")
        appendLine("-keepattributes SourceFile, LineNumberTable")
    }

    private fun ensureReleaseBuildTypeHardening(gradle: String): String {
        val releaseRegex = Regex("""((?:getByName\(\s*"release"\s*\)|release)\s*\{)([\s\S]*?)(\n\s*\})""")
        var updated = gradle
        val releaseMatch = releaseRegex.find(updated)
        if (releaseMatch != null) {
            var body = releaseMatch.groupValues[2]
            if (body.contains("isMinifyEnabled = false")) {
                body = body.replace("isMinifyEnabled = false", "isMinifyEnabled = true")
            }
            if (body.contains("minifyEnabled false")) {
                body = body.replace("minifyEnabled false", "minifyEnabled true")
            }
            if (body.contains("isShrinkResources = false")) {
                body = body.replace("isShrinkResources = false", "isShrinkResources = true")
            }
            if (body.contains("shrinkResources false")) {
                body = body.replace("shrinkResources false", "shrinkResources true")
            }
            if (body.contains("isMinifyEnabled = true") && !body.contains("isShrinkResources = true")) {
                body = body.replaceFirst(
                    "isMinifyEnabled = true",
                    "isMinifyEnabled = true\n            isShrinkResources = true"
                )
            }
            updated = updated.replaceRange(
                releaseMatch.range,
                "${releaseMatch.groupValues[1]}$body${releaseMatch.groupValues[3]}"
            )
        }
        if (updated.contains("isMinifyEnabled = true") || updated.contains("minifyEnabled true")) return updated
        if (updated.contains("buildTypes {") || updated.contains("buildTypes{")) return updated
        val marker = "\n    compileOptions {"
        val block = """

    buildTypes {
        getByName("release") {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }"""
        return if (updated.contains(marker)) {
            updated.replaceFirst(marker, "$block$marker")
        } else {
            val androidClose = updated.indexOf("\ndependencies")
            if (androidClose > 0) {
                val beforeAndroidClose = updated.substring(0, androidClose).trimEnd()
                val lastBrace = beforeAndroidClose.lastIndexOf('}')
                if (lastBrace > 0) {
                    beforeAndroidClose.substring(0, lastBrace).trimEnd() + block + "\n}\n\n" +
                        updated.substring(androidClose).trimStart()
                } else updated
            } else updated
        }
    }
}
