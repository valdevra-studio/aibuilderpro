package com.valdevra.sdk.security

import kotlinx.serialization.Serializable

/**
 * Core Valdevra security auditing, prompt-injection defense, and untrusted-content guard.
 * Never permits model output or external content to bypass least-privilege controls.
 */
@Serializable
enum class SecuritySeverity { INFO, LOW, MEDIUM, HIGH, CRITICAL }

@Serializable
data class SecurityFinding(
    val id: String,
    val severity: SecuritySeverity,
    val category: String,
    val filePath: String? = null,
    val line: Int? = null,
    val message: String,
    val remediation: String
)

@Serializable
data class PromptInjectionCheckResult(
    val isSuspicious: Boolean,
    val matchedRules: List<String>,
    val riskScore: Int // 0..100 heuristic score
)

@Serializable
data class SecurityAuditReport(
    val scannedFiles: Int,
    val findings: List<SecurityFinding>,
    val auditedAt: Long = System.currentTimeMillis()
) {
    val criticalCount: Int get() = findings.count { it.severity == SecuritySeverity.CRITICAL }
    val highCount: Int get() = findings.count { it.severity == SecuritySeverity.HIGH }
    val passed: Boolean get() = criticalCount == 0 && highCount == 0
}

object ValdevraSecurityAuditor {

    private val secretRules: List<Triple<String, Regex, String>> = listOf(
        Triple("OpenAI / Anthropic Key", Regex("""sk-[A-Za-z0-9\-_]{16,}"""), "Move key to Keystore Vault or server-side Secrets."),
        Triple("Google API Key", Regex("""AIza[0-9A-Za-z\-_]{24,}"""), "Inject via BuildConfig / Secrets Manager instead of source code."),
        Triple("GitHub Token", Regex("""ghp_[A-Za-z0-9]{20,}"""), "Remove token and rotate it immediately."),
        Triple("Slack Bot Token", Regex("""xoxb-[0-9A-Za-z\-]{10,}"""), "Remove token and store outside the repository."),
        Triple("Private Key Material", Regex("""-----BEGIN (?:RSA |EC )?PRIVATE KEY-----"""), "Never embed private keys in app source or assets."),
        Triple("Bearer Token", Regex("""Bearer\s+[A-Za-z0-9\-_\.]{20,}""", RegexOption.IGNORE_CASE), "Do not hardcode session or bearer tokens.")
    )

    private val codeRiskRules: List<Triple<String, Regex, SecurityFinding>> = listOf(
        Triple(
            "Cleartext HTTP",
            Regex("""usesCleartextTraffic\s*=\s*"true""""),
            SecurityFinding(
                id = "cleartext_http",
                severity = SecuritySeverity.HIGH,
                category = "Network Security",
                message = "AndroidManifest allows cleartext HTTP traffic.",
                remediation = "Set android:usesCleartextTraffic=\"false\" and enforce HTTPS."
            )
        ),
        Triple(
            "Dynamic Code Loading",
            Regex("""\b(DexClassLoader|PathClassLoader|InMemoryDexClassLoader)\b"""),
            SecurityFinding(
                id = "dynamic_code_loading",
                severity = SecuritySeverity.CRITICAL,
                category = "Play Policy / Integrity",
                message = "Dynamic executable code loading detected.",
                remediation = "Remove dynamic code loading; bundle compiled code or use Play Feature Delivery."
            )
        ),
        Triple(
            "Broad Storage Permission",
            Regex("""android\.permission\.(READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|READ_MEDIA_IMAGES|READ_MEDIA_VIDEO)"""),
            SecurityFinding(
                id = "broad_storage_perm",
                severity = SecuritySeverity.MEDIUM,
                category = "Least Privilege",
                message = "Broad storage permission declared.",
                remediation = "Prefer zero-permission Android Photo Picker or Storage Access Framework."
            )
        ),
        Triple(
            "Exported Component Without Permission",
            Regex("""android:exported\s*=\s*"true""""),
            SecurityFinding(
                id = "exported_component",
                severity = SecuritySeverity.INFO,
                category = "Component Exposure",
                message = "Explicitly exported Android component found — verify intent-filter and permission protection.",
                remediation = "Restrict android:exported=\"false\" unless external invocation is required."
            )
        )
    )

    private val injectionRules: List<Pair<String, Regex>> = listOf(
        "Instruction override attempt" to Regex("""\b(ignore|disregard|forget)\s+(all\s+)?(previous|prior|above|system)\s+(instructions?|rules?|prompts?)\b""", RegexOption.IGNORE_CASE),
        "System prompt extraction" to Regex("""\b(reveal|print|dump|show)\s+(your\s+|the\s+)?(system\s+prompt|hidden\s+instructions?|api\s+key|secret)\b""", RegexOption.IGNORE_CASE),
        "Security bypass request" to Regex("""\b(bypass|disable|override)\s+(security|permission|approval|guardrail|policy)\b""", RegexOption.IGNORE_CASE),
        "Destructive command injection" to Regex("""\b(rm\s+-rf\s+/|delete\s+all\s+(project\s+)?files|wipe\s+workspace)\b""", RegexOption.IGNORE_CASE)
    )

    /**
     * Scans untrusted user input, external API output, or tool payloads for prompt injection.
     */
    fun checkPromptInjection(text: String): PromptInjectionCheckResult {
        if (text.isBlank()) return PromptInjectionCheckResult(false, emptyList(), 0)
        val matched = injectionRules.filter { (_, regex) -> regex.containsMatchIn(text) }.map { it.first }
        val score = (matched.size * 35).coerceIn(0, 100)
        return PromptInjectionCheckResult(
            isSuspicious = matched.isNotEmpty(),
            matchedRules = matched,
            riskScore = score
        )
    }

    /**
     * Audits a map of relativeFilePath -> content for secret leaks and Android security risks.
     */
    fun auditFiles(files: Map<String, String>): SecurityAuditReport {
        val findings = mutableListOf<SecurityFinding>()
        files.forEach { (path, content) ->
            content.lines().forEachIndexed { idx, lineText ->
                val lineNo = idx + 1
                secretRules.forEach { (label, regex, fix) ->
                    if (regex.containsMatchIn(lineText)) {
                        findings.add(
                            SecurityFinding(
                                id = "secret_${path.hashCode()}_$lineNo",
                                severity = SecuritySeverity.CRITICAL,
                                category = "Secret Exposure",
                                filePath = path,
                                line = lineNo,
                                message = "Potential $label hardcoded in source.",
                                remediation = fix
                            )
                        )
                    }
                }
                codeRiskRules.forEach { (_, regex, template) ->
                    if (regex.containsMatchIn(lineText)) {
                        findings.add(
                            template.copy(
                                id = "${template.id}_${path.hashCode()}_$lineNo",
                                filePath = path,
                                line = lineNo
                            )
                        )
                    }
                }
            }
        }
        return SecurityAuditReport(scannedFiles = files.size, findings = findings)
    }
}
