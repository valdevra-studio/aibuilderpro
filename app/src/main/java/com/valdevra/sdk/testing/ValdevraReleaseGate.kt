package com.valdevra.sdk.testing

import com.valdevra.sdk.security.SecurityAuditReport
import com.valdevra.sdk.security.ValdevraSecurityAuditor
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * Explicit production release lifecycle gates for generated Android applications.
 * A project never advances past a gate without verifiable evidence for that gate.
 */
@Serializable
enum class ReleaseGateStatus(val label: String, val rank: Int) {
    GENERATED("Generated", 0),
    BUILD_VERIFIED("Build Verified", 1),
    TEST_VERIFIED("Test Verified", 2),
    RELEASE_READY("Release Ready", 3)
}

/**
 * Verifiable external build, test, and signing evidence passed into [ValdevraReleaseGate].
 * Defaults are all false so uncompiled workspaces honestly remain at [ReleaseGateStatus.GENERATED].
 */
@Serializable
data class ReleaseBuildEvidence(
    val buildSucceeded: Boolean = false,
    val buildEnvironment: String = "",
    val buildLogSummary: String = "",
    val testsPassed: Boolean = false,
    val testSummary: String = "",
    val signedArtifactVerified: Boolean = false,
    val artifactPath: String = "",
    val installVerified: Boolean = false,
    val sourceFingerprint: String = "",
    val recordedAtMs: Long = 0L
)

@Serializable
data class ReleaseGateEvaluation(
    val status: ReleaseGateStatus,
    val passed: Boolean,
    val evidence: String,
    val blockers: List<String> = emptyList()
)

@Serializable
data class PlayReadinessItem(
    val id: String,
    val title: String,
    val passed: Boolean,
    val detail: String,
    val required: Boolean = true
)

@Serializable
data class ReleaseGateReport(
    val projectId: String,
    val projectName: String,
    val evaluatedAtMs: Long = System.currentTimeMillis(),
    val currentStatus: ReleaseGateStatus,
    val gates: List<ReleaseGateEvaluation>,
    val qualityGate: QualityGateReport,
    val securityAudit: SecurityAuditReport,
    val playReadiness: List<PlayReadinessItem>,
    val environmentNote: String,
    val currentFingerprint: String = "",
    val evidenceStale: Boolean = false,
    val hasRecordedEvidence: Boolean = false
) {
    val isReleaseReady: Boolean get() = currentStatus == ReleaseGateStatus.RELEASE_READY

    fun toMarkdown(): String = buildString {
        appendLine("# Valdevra Release Gate Report — $projectName")
        appendLine()
        appendLine("- **Status:** `${currentStatus.name}` (${currentStatus.label})")
        if (currentFingerprint.isNotBlank()) {
            appendLine("- **Source Fingerprint:** `$currentFingerprint`${if (evidenceStale) " (STALE — workspace changed since last build)" else ""}")
        }
        appendLine("- **Environment:** $environmentNote")
        appendLine("- **Quality Gate:** ${qualityGate.passedCount}/${qualityGate.totalCount} (${if (qualityGate.gatePassed) "PASSED" else "NEEDS_ATTENTION"})")
        appendLine("- **Security Audit:** ${if (securityAudit.passed) "PASSED" else "ISSUES FOUND"} (${securityAudit.criticalCount} critical, ${securityAudit.highCount} high)")
        appendLine()
        appendLine("## Lifecycle Gates")
        gates.forEach { g ->
            appendLine("- [${if (g.passed) "x" else " "}] **${g.status.name}** — ${g.evidence}")
            g.blockers.forEach { b -> appendLine("  - Blocker: $b") }
        }
        appendLine()
        appendLine("## Google Play Readiness Checklist")
        playReadiness.forEach { item ->
            val badge = if (item.passed) "PASS" else if (item.required) "FAIL" else "WARN"
            appendLine("- [$badge] **${item.title}** — ${item.detail}")
        }
    }.trim()
}

/**
 * Evaluates the four mandatory release gates (GENERATED -> BUILD_VERIFIED -> TEST_VERIFIED -> RELEASE_READY)
 * using deterministic static verification, security findings, and explicit external build/test evidence.
 */
object ValdevraReleaseGate {
    private val targetSdkRegex = Regex("""\btargetSdk(?:Version)?\s*(?:=\s*|\s+)(\d+)""")
    private val appNameRegex = Regex("""<string\s+name="app_name">([^<]*)</string>""")
    private val broadStorageRegex = Regex(
        """android\.permission\.(?:READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|READ_MEDIA_IMAGES|READ_MEDIA_VIDEO|MANAGE_EXTERNAL_STORAGE)"""
    )
    private val cleartextRegex = Regex("""android:usesCleartextTraffic\s*=\s*"true"""", RegexOption.IGNORE_CASE)
    private val debuggableRegex = Regex("""android:debuggable\s*=\s*"true"""", RegexOption.IGNORE_CASE)

    /**
     * Computes a deterministic short SHA-256 fingerprint across all workspace source paths and contents.
     * Used to detect when files are modified after an external Gradle/CI build was verified.
     */
    fun computeSourceFingerprint(files: Map<String, String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
        files.entries
            .sortedBy { it.key }
            .forEach { (path, content) ->
                digest.update(path.toByteArray(Charsets.UTF_8))
                digest.update(0)
                digest.update(content.toByteArray(Charsets.UTF_8))
                digest.update(0)
            }
        return digest.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    fun evaluate(
        projectId: String,
        projectName: String,
        files: Map<String, String>,
        evidence: ReleaseBuildEvidence = ReleaseBuildEvidence(),
        minTargetApi: Int = 35
    ): ReleaseGateReport {
        val qg = ValdevraQualityGate.evaluate(projectId, files)
        val sec = ValdevraSecurityAuditor.auditFiles(files)

        val manifestEntry = files.entries.firstOrNull { (p, _) ->
            p.substringAfterLast('/').equals("AndroidManifest.xml", ignoreCase = true)
        }
        val appGradleEntry = files.entries.firstOrNull { (p, _) ->
            p.equals("app/build.gradle.kts", ignoreCase = true) || p.equals("app/build.gradle", ignoreCase = true)
        }
        val stringsEntry = files.entries.firstOrNull { (p, _) ->
            p.endsWith("res/values/strings.xml", ignoreCase = true)
        }

        val manifest = manifestEntry?.value.orEmpty()
        val appGradle = appGradleEntry?.value.orEmpty()
        val stringsXml = stringsEntry?.value.orEmpty()

        val hasSources = qg.checks.firstOrNull { it.id == "has_sources" }?.passed == true
        val hasManifest = manifestEntry != null
        val hasAppGradle = appGradleEntry != null
        val hasProguard = files.keys.any { it.endsWith("proguard-rules.pro", ignoreCase = true) }

        val targetSdk = targetSdkRegex.find(appGradle)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val appNameVal = appNameRegex.find(stringsXml)?.groupValues?.getOrNull(1)?.trim().orEmpty()

        val playChecklist = listOf(
            PlayReadinessItem(
                id = "target_api",
                title = "Target API >= $minTargetApi",
                passed = targetSdk != null && targetSdk >= minTargetApi,
                detail = if (targetSdk != null) "Configured targetSdk = $targetSdk."
                else "No targetSdk found in app/build.gradle.kts.",
                required = true
            ),
            PlayReadinessItem(
                id = "app_name_length",
                title = "App title <= 30 characters",
                passed = appNameVal.isNotEmpty() && appNameVal.length <= 30,
                detail = if (appNameVal.isEmpty()) "Missing app_name string in res/values/strings.xml."
                else "\"$appNameVal\" (${appNameVal.length}/30 chars).",
                required = true
            ),
            PlayReadinessItem(
                id = "no_broad_storage",
                title = "No broad storage permissions",
                passed = !broadStorageRegex.containsMatchIn(manifest),
                detail = if (!broadStorageRegex.containsMatchIn(manifest)) "Uses zero-permission Photo Picker / scoped storage."
                else "Remove broad storage permissions from AndroidManifest.xml.",
                required = true
            ),
            PlayReadinessItem(
                id = "no_cleartext_http",
                title = "HTTPS-only network policy",
                passed = !cleartextRegex.containsMatchIn(manifest),
                detail = if (!cleartextRegex.containsMatchIn(manifest)) "Cleartext HTTP traffic is disabled."
                else "Set android:usesCleartextTraffic=\"false\" in AndroidManifest.xml.",
                required = true
            ),
            PlayReadinessItem(
                id = "backup_hardening",
                title = "Backup & data extraction rules",
                passed = manifest.contains("""android:allowBackup="false"""") ||
                    manifest.contains("dataExtractionRules") ||
                    manifest.contains("fullBackupContent"),
                detail = if (manifest.contains("""android:allowBackup="false"""")) "allowBackup explicitly disabled."
                else if (manifest.contains("dataExtractionRules") || manifest.contains("fullBackupContent")) "Explicit backup rules declared."
                else "Disable allowBackup or declare explicit dataExtractionRules.",
                required = false
            ),
            PlayReadinessItem(
                id = "release_minify",
                title = "R8 minify, shrinking & ProGuard",
                passed = hasProguard &&
                    (appGradle.contains("isMinifyEnabled = true") || appGradle.contains("minifyEnabled true")) &&
                    (appGradle.contains("isShrinkResources = true") || appGradle.contains("shrinkResources true")),
                detail = if (hasProguard &&
                    (appGradle.contains("isMinifyEnabled = true") || appGradle.contains("minifyEnabled true")) &&
                    (appGradle.contains("isShrinkResources = true") || appGradle.contains("shrinkResources true"))
                ) {
                    "Release minify, resource shrinking, and proguard-rules.pro configured."
                } else {
                    "Configure isMinifyEnabled = true, isShrinkResources = true, and app/proguard-rules.pro for release builds."
                },
                required = false
            ),
            PlayReadinessItem(
                id = "manifest_exported",
                title = "Android 12+ android:exported compliance",
                passed = qg.checks.firstOrNull { it.id == "manifest_exported_hygiene" }?.passed == true,
                detail = qg.checks.firstOrNull { it.id == "manifest_exported_hygiene" }?.evidence
                    ?: "No manifest checked.",
                required = true
            ),
            PlayReadinessItem(
                id = "not_debuggable",
                title = "Release manifest is non-debuggable",
                passed = !debuggableRegex.containsMatchIn(manifest),
                detail = if (!debuggableRegex.containsMatchIn(manifest)) "No android:debuggable=\"true\" override detected."
                else "Remove android:debuggable=\"true\" from AndroidManifest.xml before release.",
                required = true
            )
        )

        // Gate 1: GENERATED
        val genBlockers = buildList {
            if (!hasSources) add("No Kotlin/Java/XML/Gradle source files found.")
        }
        val genPassed = genBlockers.isEmpty()

        val currentFingerprint = computeSourceFingerprint(files)
        val hasRecordedEvidence = evidence.buildSucceeded ||
            evidence.testsPassed ||
            evidence.signedArtifactVerified ||
            evidence.installVerified
        val evidenceStale = hasRecordedEvidence &&
            evidence.sourceFingerprint.isNotBlank() &&
            evidence.sourceFingerprint != currentFingerprint

        // Gate 2: BUILD_VERIFIED (never passes without fresh, real build evidence!)
        val buildBlockers = buildList {
            if (!genPassed) add("GENERATED gate has not passed.")
            if (!hasAppGradle) add("Missing app/build.gradle.kts.")
            if (!hasManifest) add("Missing app/src/main/AndroidManifest.xml.")
            if (qg.checks.firstOrNull { it.id == "manifest_exported_hygiene" }?.passed != true) {
                add("Manifest intent-filter component missing android:exported.")
            }
            if (!evidence.buildSucceeded) {
                add("No verified Gradle/CI compilation evidence recorded yet.")
            } else if (evidenceStale) {
                add("Workspace files changed since the last verified build — re-run Gradle/CI verification.")
            }
        }
        val buildPassed = buildBlockers.isEmpty()

        // Gate 3: TEST_VERIFIED
        val testBlockers = buildList {
            if (!buildPassed) add("BUILD_VERIFIED gate has not passed.")
            if (!qg.gatePassed) {
                val failed = qg.checks.filter { !it.passed && it.required }.joinToString { it.title }
                add("Quality Gate failed: $failed")
            }
            if (!sec.passed) {
                add("Security audit failed (${sec.criticalCount} critical, ${sec.highCount} high).")
            }
            if (!evidence.testsPassed) {
                add("No verified automated test run evidence recorded yet.")
            } else if (evidenceStale) {
                add("Recorded test evidence is stale after workspace edits — re-run automated tests.")
            }
        }
        val testPassed = testBlockers.isEmpty()

        // Gate 4: RELEASE_READY
        val failedRequiredPlay = playChecklist.filter { it.required && !it.passed }
        val releaseBlockers = buildList {
            if (!testPassed) add("TEST_VERIFIED gate has not passed.")
            if (!evidence.signedArtifactVerified) {
                add("Signed release APK/AAB artifact has not been verified.")
            } else if (evidenceStale) {
                add("Signed artifact evidence is stale after workspace edits — rebuild and re-sign.")
            }
            if (!evidence.installVerified) {
                add("Target device installation and launch check not yet recorded.")
            } else if (evidenceStale) {
                add("Device install verification is stale after workspace edits — re-install and re-verify.")
            }
            failedRequiredPlay.forEach { add("Play readiness failed: ${it.title}") }
        }
        val releasePassed = releaseBlockers.isEmpty()

        val gates = listOf(
            ReleaseGateEvaluation(
                status = ReleaseGateStatus.GENERATED,
                passed = genPassed,
                evidence = if (genPassed) "${files.size} workspace file(s) present." else "Workspace lacks source files.",
                blockers = genBlockers
            ),
            ReleaseGateEvaluation(
                status = ReleaseGateStatus.BUILD_VERIFIED,
                passed = buildPassed,
                evidence = if (buildPassed) {
                    val env = evidence.buildEnvironment.ifBlank { "External Gradle/CI" }
                    "Compiled in $env. ${evidence.buildLogSummary}".trim()
                } else if (evidenceStale) {
                    "Previous build evidence is stale after workspace edits."
                } else {
                    "Awaiting verified Gradle/CI build."
                },
                blockers = buildBlockers
            ),
            ReleaseGateEvaluation(
                status = ReleaseGateStatus.TEST_VERIFIED,
                passed = testPassed,
                evidence = if (testPassed) {
                    "Quality Gate ${qg.passedCount}/${qg.totalCount}, security passed. ${evidence.testSummary}".trim()
                } else {
                    "Awaiting passing tests, security audit, and Quality Gate."
                },
                blockers = testBlockers
            ),
            ReleaseGateEvaluation(
                status = ReleaseGateStatus.RELEASE_READY,
                passed = releasePassed,
                evidence = if (releasePassed) {
                    "Signed artifact verified (${evidence.artifactPath.ifBlank { "release APK/AAB" }}) and install checked."
                } else {
                    "Blocked until all mandatory build, test, signing, and Play checks pass."
                },
                blockers = releaseBlockers
            )
        )

        val currentStatus = when {
            releasePassed -> ReleaseGateStatus.RELEASE_READY
            testPassed -> ReleaseGateStatus.TEST_VERIFIED
            buildPassed -> ReleaseGateStatus.BUILD_VERIFIED
            else -> ReleaseGateStatus.GENERATED
        }

        return ReleaseGateReport(
            projectId = projectId,
            projectName = projectName,
            currentStatus = currentStatus,
            gates = gates,
            qualityGate = qg,
            securityAudit = sec,
            playReadiness = playChecklist,
            environmentNote = when {
                evidenceStale -> "Workspace files changed since the last recorded build (${evidence.sourceFingerprint} -> $currentFingerprint). Re-run Gradle/CI verification to re-verify."
                evidence.buildSucceeded -> "Verified using recorded evidence from ${evidence.buildEnvironment.ifBlank { "configured build environment" }}."
                else -> "Static verification only — export ZIP or trigger Remote CI to obtain BUILD_VERIFIED, TEST_VERIFIED, and RELEASE_READY evidence."
            },
            currentFingerprint = currentFingerprint,
            evidenceStale = evidenceStale,
            hasRecordedEvidence = hasRecordedEvidence
        )
    }
}
