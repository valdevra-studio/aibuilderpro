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

    fun formatMarkdown(): String = buildString {
        appendLine("# Valdevra Security Audit Report")
        appendLine()
        appendLine("- **Status:** ${if (passed) "PASSED" else "ISSUES FOUND"}")
        appendLine("- **Scanned Files:** $scannedFiles")
        appendLine("- **Critical:** $criticalCount · **High:** $highCount · **Total Findings:** ${findings.size}")
        appendLine()
        if (findings.isEmpty()) {
            appendLine("_No security or policy findings detected._")
        } else {
            findings.forEach { f ->
                val loc = f.filePath?.let { p -> if (f.line != null) "`$p:${f.line}`" else "`$p`" } ?: "`workspace`"
                appendLine("- **[${f.severity}]** (${f.category}) $loc — ${f.message}")
                appendLine("  - Remediation: ${f.remediation}")
            }
        }
    }.trim()
}

object ValdevraSecurityAuditor {

    private val secretRules: List<Triple<String, Regex, String>> = listOf(
        Triple("OpenAI / Anthropic Key", Regex("""sk-[A-Za-z0-9\-_]{16,}"""), "Move key to Keystore Vault or server-side Secrets."),
        Triple("Google API Key", Regex("""AIza[0-9A-Za-z\-_]{24,}"""), "Inject via BuildConfig / Secrets Manager instead of source code."),
        Triple("GitHub Token", Regex("""ghp_[A-Za-z0-9]{20,}"""), "Remove token and rotate it immediately."),
        Triple("Slack Bot Token", Regex("""xoxb-[0-9A-Za-z\-]{10,}"""), "Remove token and store outside the repository."),
        Triple("Private Key Material", Regex("""-----BEGIN (?:RSA |EC )?PRIVATE KEY-----"""), "Never embed private keys in app source or assets."),
        Triple("AWS Access Key", Regex("""\bAKIA[0-9A-Z]{16}\b"""), "Remove AWS access key and rotate it immediately; use short-lived IAM credentials."),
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
        ),
        Triple(
            "World-Readable or World-Writeable Storage",
            Regex("""\b(MODE_WORLD_READABLE|MODE_WORLD_WRITEABLE)\b"""),
            SecurityFinding(
                id = "world_accessible_mode",
                severity = SecuritySeverity.HIGH,
                category = "Data Privacy",
                message = "Deprecated world-accessible file/preferences mode detected.",
                remediation = "Use Context.MODE_PRIVATE and Android Keystore / Encrypted storage for sensitive values."
            )
        ),
        Triple(
            "TLS Certificate Verification Bypass",
            Regex("""\b(ALLOW_ALL_HOSTNAME_VERIFIER|TrustAllCerts|X509TrustManager)\b"""),
            SecurityFinding(
                id = "tls_bypass",
                severity = SecuritySeverity.CRITICAL,
                category = "Network Security",
                message = "Potential custom/disabled TLS certificate verification detected.",
                remediation = "Use the platform default TrustManager and Network Security Config instead of bypassing TLS checks."
            )
        ),
        Triple(
            "WebView JavaScript Enabled",
            Regex("""javaScriptEnabled\s*=\s*true"""),
            SecurityFinding(
                id = "webview_js_enabled",
                severity = SecuritySeverity.MEDIUM,
                category = "WebView Security",
                message = "WebView enables JavaScript execution — ensure only trusted HTTPS origins are loaded.",
                remediation = "Disable JavaScript when unneeded, restrict URL navigation, and avoid exposing addJavascriptInterface to untrusted content."
            )
        ),
        Triple(
            "Sensitive Play Policy Permission",
            Regex("""android\.permission\.(MANAGE_EXTERNAL_STORAGE|REQUEST_INSTALL_PACKAGES)"""),
            SecurityFinding(
                id = "play_sensitive_permission",
                severity = SecuritySeverity.HIGH,
                category = "Play Policy / Least Privilege",
                message = "Restricted Google Play permission declared.",
                remediation = "Use Storage Access Framework or standard Play distribution flows unless core functionality requires policy approval."
            )
        ),
        Triple(
            "Android Auto Backup Enabled",
            Regex("""android:allowBackup\s*=\s*"true""""),
            SecurityFinding(
                id = "allow_backup_enabled",
                severity = SecuritySeverity.LOW,
                category = "Data Privacy",
                message = "android:allowBackup=\"true\" is enabled — verify backup_rules/data_extraction_rules exclude sensitive tokens.",
                remediation = "Configure explicit extraction rules or set android:allowBackup=\"false\" for apps handling sensitive credentials."
            )
        ),
        Triple(
            "Hardcoded Signing Password",
            Regex("""\b(?:storePassword|keyPassword)\s*(?:=\s*|\s+)["'][^"'${'$'}]{3,}["']"""),
            SecurityFinding(
                id = "hardcoded_signing_password",
                severity = SecuritySeverity.CRITICAL,
                category = "Signing Security",
                message = "Hardcoded keystore or signing key password literal detected.",
                remediation = "Load signing passwords from environment variables or a secure CI secret manager instead of committing literals."
            )
        ),
        Triple(
            "Insecure WebView File Access",
            Regex("""\b(?:allowFileAccessFromFileURLs|allowUniversalAccessFromFileURLs)\s*=\s*true"""),
            SecurityFinding(
                id = "webview_file_access",
                severity = SecuritySeverity.HIGH,
                category = "WebView Security",
                message = "WebView allows file:// cross-origin or universal file access.",
                remediation = "Set allowFileAccessFromFileURLs and allowUniversalAccessFromFileURLs to false and serve local assets safely."
            )
        ),
        Triple(
            "Insecure Cleartext HTTP URL",
            Regex("""["']http://(?!localhost\b|127\.0\.0\.1\b|10\.0\.2\.2\b|schemas\.android\.com\b|www\.w3\.org\b|www\.apache\.org\b)[A-Za-z0-9.\-:]+"""),
            SecurityFinding(
                id = "cleartext_http_url",
                severity = SecuritySeverity.MEDIUM,
                category = "Network Security",
                message = "Hardcoded cleartext http:// URL detected.",
                remediation = "Use https:// for remote endpoints to protect data in transit."
            )
        ),
        Triple(
            "Debuggable Release Manifest Flag",
            Regex("""android:debuggable\s*=\s*"true"""", RegexOption.IGNORE_CASE),
            SecurityFinding(
                id = "manifest_debuggable",
                severity = SecuritySeverity.CRITICAL,
                category = "Release Integrity",
                message = "AndroidManifest explicitly sets android:debuggable=\"true\".",
                remediation = "Remove android:debuggable=\"true\" so release builds remain non-debuggable."
            )
        ),
        Triple(
            "WebView Mixed Content Enabled",
            Regex("""\bMIXED_CONTENT_ALWAYS_ALLOW\b"""),
            SecurityFinding(
                id = "webview_mixed_content",
                severity = SecuritySeverity.HIGH,
                category = "WebView Security",
                message = "WebView permits HTTPS origins to load insecure HTTP subresources.",
                remediation = "Use WebSettings.MIXED_CONTENT_NEVER_ALLOW for production WebViews."
            )
        ),
        Triple(
            "WebView JavaScript Bridge",
            Regex("""\baddJavascriptInterface\s*\("""),
            SecurityFinding(
                id = "webview_js_bridge",
                severity = SecuritySeverity.HIGH,
                category = "WebView Security",
                message = "addJavascriptInterface exposes native Kotlin/Java objects to WebView JavaScript.",
                remediation = "Avoid addJavascriptInterface for untrusted content; prefer WebMessageListener with strict origin allowlists."
            )
        ),
        Triple(
            "Potential Raw SQL String Interpolation",
            Regex("""\b(?:rawQuery|execSQL)\s*\(\s*"[^"]*(?:\$\{?|"[\s]*\+)"""),
            SecurityFinding(
                id = "sql_injection_concat",
                severity = SecuritySeverity.HIGH,
                category = "Database Security",
                message = "Dynamic string concatenation or interpolation inside rawQuery/execSQL detected.",
                remediation = "Use parameterized Room @Query bindings or selectionArgs placeholders instead of concatenating SQL strings."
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
                        val ruleSlug = label.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                        findings.add(
                            SecurityFinding(
                                id = "secret_${ruleSlug}_${path.hashCode()}_$lineNo",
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
                val trimmedLine = lineText.trim()
                val isCommentOrXmlNs = trimmedLine.startsWith("//") ||
                    trimmedLine.startsWith("*") ||
                    trimmedLine.startsWith("<!--") ||
                    trimmedLine.startsWith("xmlns")
                val isManifestFile = path.substringAfterLast('/').equals("AndroidManifest.xml", ignoreCase = true)
                codeRiskRules.forEach { (_, regex, template) ->
                    val commentSensitiveIds = setOf(
                        "cleartext_http_url",
                        "cleartext_http",
                        "broad_storage_perm",
                        "exported_component",
                        "allow_backup_enabled",
                        "play_sensitive_permission",
                        "sql_injection_concat"
                    )
                    if (template.id in commentSensitiveIds && isCommentOrXmlNs) return@forEach
                    if (template.id == "manifest_debuggable" && (!isManifestFile || isCommentOrXmlNs)) return@forEach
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
