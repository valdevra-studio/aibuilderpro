package com.valdevra.sdk.testing

import com.valdevra.sdk.security.ValdevraSecurityAuditor
import kotlinx.serialization.Serializable

@Serializable
data class QualityCheckItem(
    val id: String,
    val title: String,
    val passed: Boolean,
    val evidence: String,
    val required: Boolean = true
)

@Serializable
data class QualityGateReport(
    val projectId: String,
    val evaluatedAtMs: Long = System.currentTimeMillis(),
    val checks: List<QualityCheckItem>,
    val passedCount: Int,
    val totalCount: Int,
    val gatePassed: Boolean,
    val environmentNote: String = "Independent static verification (no on-device APK compilation claimed)"
) {
    fun toMarkdown(): String = buildString {
        appendLine("# Valdevra Quality Gate Report — `$projectId`")
        appendLine()
        appendLine("- Status: **${if (gatePassed) "PASSED" else "NEEDS_ATTENTION"}** ($passedCount/$totalCount checks)")
        appendLine("- Environment: $environmentNote")
        appendLine()
        checks.forEach { c ->
            val icon = if (c.passed) "PASS" else if (c.required) "FAIL" else "WARN"
            appendLine("- [$icon] **${c.title}** — ${c.evidence}")
        }
    }
}

/**
 * Independent verification engine evaluating workspace files using deterministic checks
 * rather than trusting model-generated self-assessments.
 */
object ValdevraQualityGate {
    private val stubPattern = Regex(
        """\b(?:TODO|FIXME)\s*\(|throw\s+(?:NotImplementedError|UnsupportedOperationException)\s*\("""
    )

    fun evaluate(projectId: String, files: Map<String, String>): QualityGateReport {
        val checks = mutableListOf<QualityCheckItem>()

        // 1. Source files exist
        val sourceFiles = files.keys.filter { path ->
            path.endsWith(".kt") || path.endsWith(".java") || path.endsWith(".xml") || path.endsWith(".gradle.kts")
        }
        checks.add(
            QualityCheckItem(
                id = "has_sources",
                title = "Source files present",
                passed = sourceFiles.isNotEmpty(),
                evidence = "${sourceFiles.size} Kotlin/Java/XML/Gradle file(s) found."
            )
        )

        // 2. Security audit (secrets, cleartext HTTP, DCL, broad storage permissions)
        val sec = ValdevraSecurityAuditor.auditFiles(files)
        checks.add(
            QualityCheckItem(
                id = "security_audit",
                title = "Security & Play-policy audit",
                passed = sec.passed,
                evidence = "${sec.scannedFiles} file(s) scanned · ${sec.criticalCount} critical, ${sec.highCount} high, ${sec.findings.size} total."
            )
        )

        // 3. No unimplemented stubs or NotImplementedError in non-test files
        val stubHits = files.entries
            .filterNot { (p, _) -> p.contains("/test/", ignoreCase = true) || p.endsWith("Test.kt") }
            .flatMap { (p, content) ->
                stubPattern.findAll(content).map { p }.toList()
            }
            .distinct()
        checks.add(
            QualityCheckItem(
                id = "no_stubs",
                title = "No unimplemented stubs",
                passed = stubHits.isEmpty(),
                evidence = if (stubHits.isEmpty()) "0 stub/NotImplementedError markers in production source."
                else "Found stubs in: ${stubHits.take(4).joinToString()}"
            )
        )

        // 4. Test suite presence (recommended/required signal)
        val testFiles = files.keys.filter { path ->
            path.contains("/test/", ignoreCase = true) || path.endsWith("Test.kt") || path.endsWith("Test.java")
        }
        checks.add(
            QualityCheckItem(
                id = "has_tests",
                title = "Automated tests present",
                passed = testFiles.isNotEmpty(),
                evidence = "${testFiles.size} test file(s) detected.",
                required = false
            )
        )

        // 5. No sensitive credential/signing files accidentally bundled in workspace source tree
        val leakedConfig = files.keys.filter { path ->
            val name = path.substringAfterLast('/').lowercase()
            name == ".env" ||
                name.startsWith(".env.") && name != ".env.example" ||
                name == "local.properties" ||
                name == "signing.properties" ||
                name == "google-services.json" ||
                name == "debug.keystore" ||
                name == "debug.keystore.base64" ||
                name.endsWith(".jks") ||
                name.endsWith(".keystore") ||
                name.endsWith(".p12") ||
                name.endsWith(".pem") ||
                name.endsWith(".key")
        }
        checks.add(
            QualityCheckItem(
                id = "no_secret_files",
                title = "No secret/config files bundled",
                passed = leakedConfig.isEmpty(),
                evidence = if (leakedConfig.isEmpty()) "No .env, local.properties, signing, or keystore files present."
                else "Found sensitive file(s): ${leakedConfig.joinToString()}"
            )
        )

        // 6. Advisory Compose accessibility check (Image/Icon declarations missing contentDescription)
        val a11yWarnings = files.entries
            .filter { (p, content) ->
                p.endsWith(".kt") &&
                    !p.contains("/test/", ignoreCase = true) &&
                    !p.endsWith("Test.kt") &&
                    Regex("""\b(?:Image|Icon)\s*\(""").containsMatchIn(content) &&
                    !content.contains("contentDescription")
            }
            .map { it.key }
        checks.add(
            QualityCheckItem(
                id = "compose_a11y_hygiene",
                title = "Compose accessibility labels",
                passed = a11yWarnings.isEmpty(),
                evidence = if (a11yWarnings.isEmpty()) "All inspected Image/Icon files include contentDescription."
                else "Review contentDescription in: ${a11yWarnings.take(4).joinToString()}",
                required = false
            )
        )

        // 7. Android 12+ manifest android:exported check for components declaring <intent-filter>
        val componentBlockRegex = Regex("""<(activity|service|receiver)\b([\s\S]*?)>([\s\S]*?)</\1>""", RegexOption.IGNORE_CASE)
        val xmlCommentRegex = Regex("""<!--[\s\S]*?-->""")
        val manifestExportViolations = files.entries
            .filter { (p, _) -> p.substringAfterLast('/').equals("AndroidManifest.xml", ignoreCase = true) }
            .flatMap { (p, content) ->
                val activeXml = xmlCommentRegex.replace(content, "")
                componentBlockRegex.findAll(activeXml).mapNotNull { m ->
                    val attrs = m.groupValues[2]
                    val body = m.groupValues[3]
                    if (body.contains("<intent-filter", ignoreCase = true) &&
                        !attrs.contains("android:exported", ignoreCase = true)
                    ) {
                        "$p (<${m.groupValues[1]}>)"
                    } else null
                }.toList()
            }
        checks.add(
            QualityCheckItem(
                id = "manifest_exported_hygiene",
                title = "Manifest android:exported compliance",
                passed = manifestExportViolations.isEmpty(),
                evidence = if (manifestExportViolations.isEmpty()) "All manifest intent-filter components declare android:exported."
                else "Missing android:exported in: ${manifestExportViolations.take(4).joinToString()}",
                required = true
            )
        )

        val passedCount = checks.count { it.passed }
        val gatePassed = checks.filter { it.required }.all { it.passed }
        return QualityGateReport(
            projectId = projectId,
            checks = checks,
            passedCount = passedCount,
            totalCount = checks.size,
            gatePassed = gatePassed
        )
    }
}
