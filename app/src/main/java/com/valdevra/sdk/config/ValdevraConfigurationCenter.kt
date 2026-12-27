package com.valdevra.sdk.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class ConfigScope(val priority: Int, val label: String) {
    SYSTEM_DEFAULT(0, "System Default"),
    GLOBAL(1, "Global"),
    PROJECT(2, "Project"),
    SESSION(3, "Session Override")
}

@Serializable
enum class ConfigCategory(val label: String) {
    INTELLIGENCE("Intelligence"),
    PROVIDER("Provider"),
    OFFLINE_MODEL("Offline Model"),
    ANDROID_GENERATION("Android Generation"),
    AGENTS("Agents"),
    CHAT("Chat"),
    BUILD_PUBLISHING("Build & Publishing"),
    SECURITY("Security")
}

@Serializable
enum class ConfigValueType { ENUM, BOOLEAN, INT, DOUBLE, STRING }

@Serializable
enum class ConfigSupportStatus(val label: String) {
    SUPPORTED_RUNTIME("Enforced at runtime"),
    SUPPORTED_PARTIAL("Partially enforced / host-dependent"),
    UNAVAILABLE("Not available on-device")
}

@Serializable
data class ConfigSettingSchema(
    val id: String,
    val category: ConfigCategory,
    val label: String,
    val type: ConfigValueType,
    val defaultValue: String,
    val allowedValues: List<String> = emptyList(),
    val minNumber: Double? = null,
    val maxNumber: Double? = null,
    val defaultScope: ConfigScope = ConfigScope.GLOBAL,
    val requiresEncryptedStore: Boolean = false,
    val supportStatus: ConfigSupportStatus = ConfigSupportStatus.SUPPORTED_RUNTIME,
    val runtimeHandler: String,
    val description: String,
    val schemaVersion: Int = 1
)

@Serializable
data class ConfigChangeEntry(
    val settingId: String,
    val scope: ConfigScope,
    val previousValue: String?,
    val newValue: String,
    val reason: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Serializable
data class ConfigValidationIssue(
    val settingId: String,
    val severity: String, // ERROR, WARNING, UNAVAILABLE
    val message: String
)

@Serializable
data class ConfigTransactionReport(
    val appliedValues: Map<String, String>,
    val adjustedValues: Map<String, String>,
    val unavailableSettings: List<String>,
    val issues: List<ConfigValidationIssue>,
    val committed: Boolean,
    val verifiedReadBack: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
) {
    val hasErrors: Boolean get() = issues.any { it.severity == "ERROR" }

    fun toMarkdown(): String = buildString {
        appendLine("# Valdevra VCIM-K Configuration Report")
        appendLine()
        appendLine("- **Committed:** $committed")
        appendLine("- **Read-Back Verified:** $verifiedReadBack")
        appendLine("- **Applied:** ${appliedValues.size} · **Adjusted:** ${adjustedValues.size} · **Unavailable:** ${unavailableSettings.size}")
        if (issues.isNotEmpty()) {
            appendLine()
            appendLine("## Validation Diagnostics")
            issues.forEach { issue ->
                appendLine("- **[${issue.severity}]** `${issue.settingId}` — ${issue.message}")
            }
        }
        if (unavailableSettings.isNotEmpty()) {
            appendLine()
            appendLine("## Unavailable On This Device")
            unavailableSettings.forEach { id -> appendLine("- `$id`") }
        }
    }.trim()
}

/**
 * Authoritative VCIM-K configuration registry, schema validator, dependency resolver,
 * priority resolver (Session > Project > Global > System Default), and transactional store.
 * Never persists raw API keys or credentials — those belong exclusively in Android Keystore.
 */
object ValdevraSettingsRegistry {

    const val SCHEMA_VERSION = 1

    val schemas: List<ConfigSettingSchema> = listOf(
        // Intelligence
        ConfigSettingSchema(
            id = "intelligence.reasoning",
            category = ConfigCategory.INTELLIGENCE,
            label = "Reasoning Effort",
            type = ConfigValueType.ENUM,
            defaultValue = "HIGH",
            allowedValues = listOf("MINIMAL", "LOW", "MEDIUM", "HIGH"),
            runtimeHandler = "UnifiedAiEngine.stream -> AiRequest.thinkingEffort",
            description = "Controls reasoning budget and prompt depth."
        ),
        ConfigSettingSchema(
            id = "intelligence.autonomy",
            category = ConfigCategory.INTELLIGENCE,
            label = "Autonomy Mode",
            type = ConfigValueType.ENUM,
            defaultValue = "BALANCED",
            allowedValues = listOf("SUPERVISED", "BALANCED", "AUTONOMOUS"),
            runtimeHandler = "AutonomousBuilderEngine / ContinuousGenerationController",
            description = "Balances automatic progression with human approval checkpoints."
        ),
        ConfigSettingSchema(
            id = "intelligence.planning",
            category = ConfigCategory.INTELLIGENCE,
            label = "Planning",
            type = ConfigValueType.BOOLEAN,
            defaultValue = "true",
            runtimeHandler = "ValdevraRequirementAnalyzer / ValdevraKnowledgeEngine",
            description = "Generates structured plans before writing project files."
        ),
        ConfigSettingSchema(
            id = "intelligence.auto_repair",
            category = ConfigCategory.INTELLIGENCE,
            label = "Automatic Repair",
            type = ConfigValueType.BOOLEAN,
            defaultValue = "true",
            runtimeHandler = "ValdevraAutoRepair / AutonomousBuilderEngine",
            description = "Runs bounded automatic repair cycles on detected diagnostics."
        ),
        ConfigSettingSchema(
            id = "intelligence.self_review",
            category = ConfigCategory.INTELLIGENCE,
            label = "Self-Review",
            type = ConfigValueType.BOOLEAN,
            defaultValue = "true",
            runtimeHandler = "ValdevraQualityGate / UnifiedAiEngine system context",
            description = "Verifies generated code against static and quality checks."
        ),
        ConfigSettingSchema(
            id = "intelligence.architecture_depth",
            category = ConfigCategory.INTELLIGENCE,
            label = "Architecture Analysis",
            type = ConfigValueType.ENUM,
            defaultValue = "DEEP",
            allowedValues = listOf("STANDARD", "DEEP"),
            runtimeHandler = "ValdevraKnowledgeEngine / ValdevraRequirementAnalyzer",
            description = "Controls depth of module, dependency, and state analysis."
        ),
        ConfigSettingSchema(
            id = "intelligence.code_quality",
            category = ConfigCategory.INTELLIGENCE,
            label = "Code Quality Target",
            type = ConfigValueType.ENUM,
            defaultValue = "PROFESSIONAL",
            allowedValues = listOf("STANDARD", "PROFESSIONAL"),
            runtimeHandler = "ValdevraKnowledgeEngine / ProCodeQualityValidator",
            description = "Enforces idiomatic Material 3, accessibility, and zero-stub code."
        ),

        // Provider
        ConfigSettingSchema(
            id = "provider.mode",
            category = ConfigCategory.PROVIDER,
            label = "Provider Selection",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTOMATIC",
            allowedValues = listOf("AUTOMATIC", "MANUAL", "HYBRID"),
            runtimeHandler = "UnifiedAiEngine / ValdevraModelRouter",
            description = "Selects providers based on availability, key presence, and health."
        ),
        ConfigSettingSchema(
            id = "provider.engine",
            category = ConfigCategory.PROVIDER,
            label = "Inference Engine",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTOMATIC",
            allowedValues = listOf("AUTOMATIC", "CLOUD", "OFFLINE"),
            runtimeHandler = "UnifiedAiEngine.stream",
            description = "Routes between cloud adapters and LiteRT-LM local inference."
        ),
        ConfigSettingSchema(
            id = "provider.fallback",
            category = ConfigCategory.PROVIDER,
            label = "Fallback Policy",
            type = ConfigValueType.ENUM,
            defaultValue = "OFFLINE_IF_AVAILABLE",
            allowedValues = listOf("OFFLINE_IF_AVAILABLE", "CLOUD_ONLY", "NONE"),
            runtimeHandler = "UnifiedAiEngine.stream autoFallback",
            description = "Falls back to an installed offline model when permitted and online fails."
        ),
        ConfigSettingSchema(
            id = "provider.streaming",
            category = ConfigCategory.PROVIDER,
            label = "Streaming Responses",
            type = ConfigValueType.BOOLEAN,
            defaultValue = "true",
            runtimeHandler = "UnifiedAiEngine.stream -> AiRequest.stream",
            description = "Streams incremental tokens into chat and editor views."
        ),
        ConfigSettingSchema(
            id = "provider.temperature",
            category = ConfigCategory.PROVIDER,
            label = "Model Temperature",
            type = ConfigValueType.DOUBLE,
            defaultValue = "0.3",
            minNumber = 0.0,
            maxNumber = 2.0,
            runtimeHandler = "UnifiedAiEngine.stream -> AiRequest.temperature",
            description = "Sampling temperature for generation (clamped lower in JSON mode)."
        ),
        ConfigSettingSchema(
            id = "provider.timeout_seconds",
            category = ConfigCategory.PROVIDER,
            label = "Request Timeout (s)",
            type = ConfigValueType.INT,
            defaultValue = "120",
            minNumber = 15.0,
            maxNumber = 300.0,
            runtimeHandler = "UnifiedAiEngine.stream withTimeout",
            description = "Cancels stalled cloud/offline inference calls cleanly after timeout."
        ),

        // Offline Model
        ConfigSettingSchema(
            id = "offline.model_size",
            category = ConfigCategory.OFFLINE_MODEL,
            label = "Model Size Policy",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTO",
            allowedValues = listOf("AUTO", "ULTRA_LITE", "COMPACT", "MEDIUM", "LARGE"),
            runtimeHandler = "LiteRtOfflineEngine.recommendedPresetForDevice",
            description = "Selects local model size based on available device RAM."
        ),
        ConfigSettingSchema(
            id = "offline.quantization",
            category = ConfigCategory.OFFLINE_MODEL,
            label = "Quantization / Activation",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTO",
            allowedValues = listOf("AUTO", "INT8", "INT16", "FLOAT16", "FLOAT32"),
            runtimeHandler = "LiteRtOfflineEngine.resolveActivationType",
            description = "Selects compatible LiteRT-LM activation precision."
        ),
        ConfigSettingSchema(
            id = "offline.acceleration",
            category = ConfigCategory.OFFLINE_MODEL,
            label = "Hardware Acceleration",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTO",
            allowedValues = listOf("AUTO", "CPU", "GPU", "NPU"),
            runtimeHandler = "LiteRtOfflineEngine.resolveBackendCandidates",
            description = "Automatic NPU/GPU selection with CPU fallback."
        ),
        ConfigSettingSchema(
            id = "offline.threads",
            category = ConfigCategory.OFFLINE_MODEL,
            label = "CPU Threads",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTO",
            allowedValues = listOf("AUTO", "2", "4", "6", "8", "12"),
            runtimeHandler = "LiteRtOfflineEngine.resolveBackendCandidates",
            description = "CPU thread count when running on CPU backend."
        ),
        ConfigSettingSchema(
            id = "offline.memory_policy",
            category = ConfigCategory.OFFLINE_MODEL,
            label = "Memory Policy",
            type = ConfigValueType.ENUM,
            defaultValue = "BALANCED",
            allowedValues = listOf("LOW_END", "BALANCED", "PERFORMANCE"),
            runtimeHandler = "HardwareMonitor.canSafelyLoadModel / ResourceProfile",
            description = "Balances KV-cache size, concurrency, and auto-unload timing."
        ),
        ConfigSettingSchema(
            id = "offline.download_policy",
            category = ConfigCategory.OFFLINE_MODEL,
            label = "Download Policy",
            type = ConfigValueType.ENUM,
            defaultValue = "WIFI_ONLY",
            allowedValues = listOf("WIFI_ONLY", "ANY_NETWORK"),
            runtimeHandler = "LiteRtOfflineEngine.downloadPreset",
            description = "Enforces Wi-Fi/unmetered check before downloading local model weights."
        ),

        // Android Generation
        ConfigSettingSchema(
            id = "android.architecture",
            category = ConfigCategory.ANDROID_GENERATION,
            label = "Architecture Pattern",
            type = ConfigValueType.ENUM,
            defaultValue = "CLEAN_ARCHITECTURE",
            allowedValues = listOf("CLEAN_ARCHITECTURE", "MVVM", "FEATURE_MODULAR"),
            runtimeHandler = "ValdevraKnowledgeEngine / ValdevraAndroidProjectSynthesizer",
            description = "Default architecture emitted for generated Kotlin Android projects."
        ),
        ConfigSettingSchema(
            id = "android.ui",
            category = ConfigCategory.ANDROID_GENERATION,
            label = "UI Toolkit",
            type = ConfigValueType.ENUM,
            defaultValue = "COMPOSE_M3",
            allowedValues = listOf("COMPOSE_M3"),
            runtimeHandler = "FrameworkType.coerceToAndroid",
            description = "Native Jetpack Compose + Material 3 exclusively."
        ),
        ConfigSettingSchema(
            id = "android.min_sdk",
            category = ConfigCategory.ANDROID_GENERATION,
            label = "Minimum SDK",
            type = ConfigValueType.INT,
            defaultValue = "26",
            minNumber = 24.0,
            maxNumber = 36.0,
            runtimeHandler = "ValdevraAndroidProjectSynthesizer / ValdevraKnowledgeEngine",
            description = "Default minSdk for newly generated native Android projects."
        ),
        ConfigSettingSchema(
            id = "android.database",
            category = ConfigCategory.ANDROID_GENERATION,
            label = "Database",
            type = ConfigValueType.ENUM,
            defaultValue = "ROOM",
            allowedValues = listOf("ROOM", "DATASTORE", "NONE"),
            runtimeHandler = "ValdevraKnowledgeEngine / ValdevraAndroidProjectSynthesizer",
            description = "Preferred local structured persistence library."
        ),
        ConfigSettingSchema(
            id = "android.di",
            category = ConfigCategory.ANDROID_GENERATION,
            label = "Dependency Injection",
            type = ConfigValueType.ENUM,
            defaultValue = "HILT",
            allowedValues = listOf("HILT", "MANUAL_CONTAINER"),
            runtimeHandler = "ValdevraKnowledgeEngine",
            description = "Preferred DI strategy for generated multi-layer Android apps."
        ),
        ConfigSettingSchema(
            id = "android.networking",
            category = ConfigCategory.ANDROID_GENERATION,
            label = "Networking Stack",
            type = ConfigValueType.ENUM,
            defaultValue = "RETROFIT_OKHTTP",
            allowedValues = listOf("RETROFIT_OKHTTP", "KTOR", "NONE"),
            runtimeHandler = "ValdevraKnowledgeEngine",
            description = "Preferred HTTP client stack for generated Android apps."
        ),
        ConfigSettingSchema(
            id = "android.testing",
            category = ConfigCategory.ANDROID_GENERATION,
            label = "Testing Depth",
            type = ConfigValueType.ENUM,
            defaultValue = "COMPREHENSIVE",
            allowedValues = listOf("BASIC", "COMPREHENSIVE"),
            runtimeHandler = "ValdevraKnowledgeEngine / ValdevraQualityGate",
            description = "Targets unit, Robolectric, repository, and regression test coverage."
        ),

        // Agents
        ConfigSettingSchema(
            id = "agents.enabled",
            category = ConfigCategory.AGENTS,
            label = "Enabled Agents",
            type = ConfigValueType.ENUM,
            defaultValue = "ALL",
            allowedValues = listOf("ALL", "CORE_ONLY"),
            runtimeHandler = "ValdevraAgentRegistry / ValdevraOrchestrator",
            description = "Enables all specialized VCIM-K engineering agents."
        ),
        ConfigSettingSchema(
            id = "agents.parallel",
            category = ConfigCategory.AGENTS,
            label = "Parallel Execution",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTO",
            allowedValues = listOf("AUTO", "SEQUENTIAL", "BOUNDED_PARALLEL"),
            runtimeHandler = "ValdevraOrchestrator / ContinuousGenerationController",
            description = "Dynamically sizes worker concurrency from device hardware."
        ),
        ConfigSettingSchema(
            id = "agents.permissions",
            category = ConfigCategory.AGENTS,
            label = "Agent Permission Mode",
            type = ConfigValueType.ENUM,
            defaultValue = "CONTROLLED_AUTONOMY",
            allowedValues = listOf("STRICT_APPROVAL", "CONTROLLED_AUTONOMY"),
            runtimeHandler = "ValdevraSecurityPolicy / ContinuousGenerationController",
            description = "Requires human approval for destructive, signing, or risky dependency actions."
        ),
        ConfigSettingSchema(
            id = "agents.max_auto_repairs",
            category = ConfigCategory.AGENTS,
            label = "Max Auto Repairs",
            type = ConfigValueType.INT,
            defaultValue = "5",
            minNumber = 1.0,
            maxNumber = 5.0,
            runtimeHandler = "AutonomousBuilderEngine / ContinuousGenerationController",
            description = "Upper bound on automatic repair iterations per cycle."
        ),

        // Chat
        ConfigSettingSchema(
            id = "chat.theme",
            category = ConfigCategory.CHAT,
            label = "Theme",
            type = ConfigValueType.ENUM,
            defaultValue = "SYSTEM",
            allowedValues = listOf("SYSTEM", "DARK", "LIGHT"),
            runtimeHandler = "SettingsPreferences.setThemePreference",
            description = "App visual theme preference."
        ),
        ConfigSettingSchema(
            id = "chat.style",
            category = ConfigCategory.CHAT,
            label = "Response Style",
            type = ConfigValueType.ENUM,
            defaultValue = "PROFESSIONAL",
            allowedValues = listOf("CONCISE", "PROFESSIONAL", "TUTOR"),
            runtimeHandler = "ValdevraKnowledgeEngine prompt framing",
            description = "Controls tone and structure of engineering explanations."
        ),
        ConfigSettingSchema(
            id = "chat.code_display",
            category = ConfigCategory.CHAT,
            label = "Code Display",
            type = ConfigValueType.ENUM,
            defaultValue = "SYNTAX_HIGHLIGHTED",
            allowedValues = listOf("SYNTAX_HIGHLIGHTED", "PLAIN"),
            runtimeHandler = "CodeEditorScreen / ChatScreen",
            description = "Enables syntax highlighting for generated Kotlin/Gradle/XML code."
        ),
        ConfigSettingSchema(
            id = "chat.progress",
            category = ConfigCategory.CHAT,
            label = "Progress Reporting",
            type = ConfigValueType.ENUM,
            defaultValue = "DETAILED",
            allowedValues = listOf("COMPACT", "DETAILED"),
            runtimeHandler = "LiveBuildProgressCard / ContinuousExecutionPanel",
            description = "Shows phase-by-phase build logs, file counts, and repair details."
        ),

        // Build & Publishing
        ConfigSettingSchema(
            id = "build.mode",
            category = ConfigCategory.BUILD_PUBLISHING,
            label = "Build Mode",
            type = ConfigValueType.ENUM,
            defaultValue = "DEBUG_AND_RELEASE",
            allowedValues = listOf("DEBUG_ONLY", "DEBUG_AND_RELEASE"),
            supportStatus = ConfigSupportStatus.SUPPORTED_PARTIAL,
            runtimeHandler = "ValdevraReleaseGate / Android CI workflow",
            description = "On-device runs static checks; full APK/AAB compilation requires exported Gradle or HTTPS Remote CI."
        ),
        ConfigSettingSchema(
            id = "build.artifacts",
            category = ConfigCategory.BUILD_PUBLISHING,
            label = "Release Artifacts",
            type = ConfigValueType.ENUM,
            defaultValue = "APK_AND_AAB",
            allowedValues = listOf("APK_ONLY", "AAB_ONLY", "APK_AND_AAB"),
            supportStatus = ConfigSupportStatus.SUPPORTED_PARTIAL,
            runtimeHandler = "ValdevraReleaseGate / RemoteBuildAdapter",
            description = "Verified APK/AAB artifacts are produced via local Gradle/Android Studio or Remote CI."
        ),
        ConfigSettingSchema(
            id = "build.optimization",
            category = ConfigCategory.BUILD_PUBLISHING,
            label = "Optimization",
            type = ConfigValueType.ENUM,
            defaultValue = "PRODUCTION_OPTIMIZED",
            allowedValues = listOf("DEBUG_FAST", "PRODUCTION_OPTIMIZED"),
            runtimeHandler = "ValdevraAndroidProjectSynthesizer / ValdevraReleaseGate",
            description = "Checks R8 minification and ProGuard rules in release readiness."
        ),
        ConfigSettingSchema(
            id = "build.signing",
            category = ConfigCategory.BUILD_PUBLISHING,
            label = "Release Signing Policy",
            type = ConfigValueType.ENUM,
            defaultValue = "ASK_WHEN_RELEASING",
            allowedValues = listOf("ASK_WHEN_RELEASING", "NEVER_AUTO_SIGN"),
            runtimeHandler = "ValdevraReleaseGate / ValdevraSecurityPolicy",
            description = "Signing always requires explicit user approval; credentials are never invented."
        ),
        ConfigSettingSchema(
            id = "build.repair",
            category = ConfigCategory.BUILD_PUBLISHING,
            label = "Build Repair",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTOMATIC",
            allowedValues = listOf("AUTOMATIC", "MANUAL"),
            runtimeHandler = "ValdevraErrorAnalyzer / ValdevraAutoRepair",
            description = "Diagnoses compiler/Gradle/manifest failures and runs bounded repair."
        ),

        // Security
        ConfigSettingSchema(
            id = "security.privacy",
            category = ConfigCategory.SECURITY,
            label = "Privacy Mode",
            type = ConfigValueType.ENUM,
            defaultValue = "STRICT",
            allowedValues = listOf("STANDARD", "STRICT"),
            runtimeHandler = "ValdevraSecurityPolicy / ValdevraObservability",
            description = "Redacts secrets from logs, memory, traces, and exports."
        ),
        ConfigSettingSchema(
            id = "security.project_memory",
            category = ConfigCategory.SECURITY,
            label = "Project Memory",
            type = ConfigValueType.ENUM,
            defaultValue = "PERSISTENT",
            allowedValues = listOf("PERSISTENT", "SESSION_ONLY"),
            runtimeHandler = "ValdevraMemoryStore",
            description = "Controls whether project-scoped non-secret memory persists across restarts."
        ),
        ConfigSettingSchema(
            id = "security.backup",
            category = ConfigCategory.SECURITY,
            label = "Backup Policy",
            type = ConfigValueType.ENUM,
            defaultValue = "AUTOMATIC",
            allowedValues = listOf("AUTOMATIC", "MANUAL"),
            runtimeHandler = "BackgroundBackupWorker / WorkspaceStorage.exportProjectZip",
            description = "Automatic backups exclude credentials, keystores, and .env secrets."
        ),
        ConfigSettingSchema(
            id = "security.performance",
            category = ConfigCategory.SECURITY,
            label = "Performance Policy",
            type = ConfigValueType.ENUM,
            defaultValue = "BALANCED",
            allowedValues = listOf("LOW_END", "BALANCED", "PERFORMANCE"),
            runtimeHandler = "ResourceProfile / HardwareMonitor",
            description = "Adapts concurrency, context size, and caching to device resources."
        ),
        ConfigSettingSchema(
            id = "security.network_policy",
            category = ConfigCategory.SECURITY,
            label = "Network Policy",
            type = ConfigValueType.ENUM,
            defaultValue = "HTTPS_ONLY",
            allowedValues = listOf("HTTPS_ONLY"),
            runtimeHandler = "WebhookRemoteBuildAdapter / SettingsScreen / ValdevraSecurityAuditor",
            description = "Refuses cleartext http:// endpoints and blocks HTTPS-to-HTTP redirects."
        )
    )

    val schemaById: Map<String, ConfigSettingSchema> = schemas.associateBy { it.id }

    fun defaultValues(): Map<String, String> = schemas.associate { it.id to it.defaultValue }

    fun validateEntry(id: String, rawValue: String): List<ConfigValidationIssue> {
        val schema = schemaById[id] ?: return listOf(
            ConfigValidationIssue(id, "ERROR", "Unknown setting identifier '$id'.")
        )
        val trimmed = rawValue.trim()
        val issues = mutableListOf<ConfigValidationIssue>()

        if (schema.supportStatus == ConfigSupportStatus.UNAVAILABLE) {
            issues.add(ConfigValidationIssue(id, "UNAVAILABLE", "${schema.label} is not available on this device."))
        }

        when (schema.type) {
            ConfigValueType.BOOLEAN -> {
                if (!trimmed.equals("true", true) && !trimmed.equals("false", true)) {
                    issues.add(ConfigValidationIssue(id, "ERROR", "Expected boolean (true/false), got '$rawValue'."))
                }
            }
            ConfigValueType.ENUM -> {
                if (schema.allowedValues.none { it.equals(trimmed, ignoreCase = false) }) {
                    issues.add(
                        ConfigValidationIssue(
                            id,
                            "ERROR",
                            "Value '$rawValue' is not allowed. Expected one of: ${schema.allowedValues.joinToString()}."
                        )
                    )
                }
            }
            ConfigValueType.INT -> {
                val n = trimmed.toIntOrNull()
                if (n == null) {
                    issues.add(ConfigValidationIssue(id, "ERROR", "Expected integer, got '$rawValue'."))
                } else {
                    val min = schema.minNumber?.toInt()
                    val max = schema.maxNumber?.toInt()
                    if ((min != null && n < min) || (max != null && n > max)) {
                        issues.add(ConfigValidationIssue(id, "ERROR", "Value $n out of bounds [$min..$max]."))
                    }
                }
            }
            ConfigValueType.DOUBLE -> {
                val d = trimmed.toDoubleOrNull()
                if (d == null || d.isNaN() || d.isInfinite()) {
                    issues.add(ConfigValidationIssue(id, "ERROR", "Expected finite number, got '$rawValue'."))
                } else {
                    val min = schema.minNumber
                    val max = schema.maxNumber
                    if ((min != null && d < min) || (max != null && d > max)) {
                        issues.add(ConfigValidationIssue(id, "ERROR", "Value $d out of bounds [$min..$max]."))
                    }
                }
            }
            ConfigValueType.STRING -> Unit
        }
        return issues
    }

    fun resolveDependencies(effectiveValues: Map<String, String>): Pair<Map<String, String>, List<ConfigValidationIssue>> {
        val adjusted = linkedMapOf<String, String>()
        val issues = mutableListOf<ConfigValidationIssue>()

        if (effectiveValues["security.privacy"] == "STRICT" &&
            effectiveValues["security.network_policy"] != "HTTPS_ONLY"
        ) {
            adjusted["security.network_policy"] = "HTTPS_ONLY"
            issues.add(
                ConfigValidationIssue(
                    "security.network_policy",
                    "WARNING",
                    "Adjusted to HTTPS_ONLY because security.privacy is STRICT."
                )
            )
        }
        if (effectiveValues["build.signing"] != "ASK_WHEN_RELEASING" &&
            effectiveValues["build.signing"] != "NEVER_AUTO_SIGN"
        ) {
            adjusted["build.signing"] = "ASK_WHEN_RELEASING"
            issues.add(
                ConfigValidationIssue(
                    "build.signing",
                    "WARNING",
                    "Adjusted to ASK_WHEN_RELEASING to enforce explicit signing approval."
                )
            )
        }
        if (effectiveValues["intelligence.auto_repair"] == "false" &&
            effectiveValues["build.repair"] == "AUTOMATIC"
        ) {
            adjusted["build.repair"] = "MANUAL"
            issues.add(
                ConfigValidationIssue(
                    "build.repair",
                    "WARNING",
                    "Adjusted to MANUAL because intelligence.auto_repair is disabled."
                )
            )
        }
        if (effectiveValues["provider.engine"] == "OFFLINE" &&
            effectiveValues["provider.fallback"] == "CLOUD_ONLY"
        ) {
            adjusted["provider.fallback"] = "NONE"
            issues.add(
                ConfigValidationIssue(
                    "provider.fallback",
                    "WARNING",
                    "Adjusted to NONE because provider.engine is locked to OFFLINE."
                )
            )
        }
        return adjusted to issues
    }
}

/**
 * In-memory transactional configuration orchestrator enforcing priority order:
 * Session Override > Project Configuration > Global Configuration > System Default.
 */
class ValdevraConfigurationCenter(
    private val json: Json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
) {
    private val globalOverrides = linkedMapOf<String, String>()
    private val projectOverrides = linkedMapOf<String, MutableMap<String, String>>()
    private val sessionOverrides = linkedMapOf<String, MutableMap<String, String>>()
    private val changeHistory = mutableListOf<ConfigChangeEntry>()

    @Synchronized
    fun resolveAll(projectId: String? = null, sessionId: String? = null): Map<String, String> {
        val resolved = LinkedHashMap<String, String>(ValdevraSettingsRegistry.defaultValues())
        resolved.putAll(globalOverrides)
        if (!projectId.isNullOrBlank()) {
            projectOverrides[projectId]?.let { resolved.putAll(it) }
        }
        if (!sessionId.isNullOrBlank()) {
            sessionOverrides[sessionId]?.let { resolved.putAll(it) }
        }
        return resolved
    }

    @Synchronized
    fun resolveValue(settingId: String, projectId: String? = null, sessionId: String? = null): String {
        if (!sessionId.isNullOrBlank()) {
            sessionOverrides[sessionId]?.get(settingId)?.let { return it }
        }
        if (!projectId.isNullOrBlank()) {
            projectOverrides[projectId]?.get(settingId)?.let { return it }
        }
        globalOverrides[settingId]?.let { return it }
        return ValdevraSettingsRegistry.schemaById[settingId]?.defaultValue.orEmpty()
    }

    @Synchronized
    fun applyTransaction(
        updates: Map<String, String>,
        scope: ConfigScope = ConfigScope.GLOBAL,
        projectId: String? = null,
        sessionId: String? = null,
        reason: String = "Configuration update"
    ): ConfigTransactionReport {
        val issues = mutableListOf<ConfigValidationIssue>()
        val unavailable = mutableListOf<String>()

        updates.forEach { (id, value) ->
            val entryIssues = ValdevraSettingsRegistry.validateEntry(id, value)
            issues.addAll(entryIssues)
            if (entryIssues.any { it.severity == "UNAVAILABLE" }) {
                unavailable.add(id)
            }
        }

        if (scope == ConfigScope.PROJECT && projectId.isNullOrBlank()) {
            issues.add(ConfigValidationIssue("scope", "ERROR", "PROJECT scope requires a non-blank projectId."))
        }
        if (scope == ConfigScope.SESSION && sessionId.isNullOrBlank()) {
            issues.add(ConfigValidationIssue("scope", "ERROR", "SESSION scope requires a non-blank sessionId."))
        }

        if (issues.any { it.severity == "ERROR" }) {
            return ConfigTransactionReport(
                appliedValues = emptyMap(),
                adjustedValues = emptyMap(),
                unavailableSettings = unavailable.distinct(),
                issues = issues,
                committed = false,
                verifiedReadBack = false
            )
        }

        val candidate = resolveAll(projectId, sessionId).toMutableMap()
        updates.forEach { (k, v) -> candidate[k] = v.trim() }

        val (adjusted, depIssues) = ValdevraSettingsRegistry.resolveDependencies(candidate)
        issues.addAll(depIssues)
        adjusted.forEach { (k, v) -> candidate[k] = v }

        val targetMap: MutableMap<String, String> = when (scope) {
            ConfigScope.SYSTEM_DEFAULT -> return ConfigTransactionReport(
                appliedValues = emptyMap(),
                adjustedValues = adjusted,
                unavailableSettings = unavailable.distinct(),
                issues = issues + ConfigValidationIssue("scope", "ERROR", "SYSTEM_DEFAULT scope is immutable."),
                committed = false,
                verifiedReadBack = false
            )
            ConfigScope.GLOBAL -> globalOverrides
            ConfigScope.PROJECT -> projectOverrides.getOrPut(projectId!!) { linkedMapOf() }
            ConfigScope.SESSION -> sessionOverrides.getOrPut(sessionId!!) { linkedMapOf() }
        }

        val applied = linkedMapOf<String, String>()
        (updates.mapValues { it.value.trim() } + adjusted).forEach { (id, newVal) ->
            val prev = targetMap[id]
            targetMap[id] = newVal
            applied[id] = newVal
            if (prev != newVal) {
                changeHistory.add(ConfigChangeEntry(id, scope, prev, newVal, reason))
                if (changeHistory.size > 200) changeHistory.removeAt(0)
            }
        }

        val verified = applied.all { (id, expected) ->
            resolveValue(id, projectId, sessionId) == expected
        }

        return ConfigTransactionReport(
            appliedValues = applied,
            adjustedValues = adjusted,
            unavailableSettings = unavailable.distinct(),
            issues = issues,
            committed = true,
            verifiedReadBack = verified
        )
    }

    @Synchronized
    fun resetScope(scope: ConfigScope, projectId: String? = null, sessionId: String? = null) {
        when (scope) {
            ConfigScope.GLOBAL -> globalOverrides.clear()
            ConfigScope.PROJECT -> if (!projectId.isNullOrBlank()) projectOverrides.remove(projectId)
            ConfigScope.SESSION -> if (!sessionId.isNullOrBlank()) sessionOverrides.remove(sessionId)
            ConfigScope.SYSTEM_DEFAULT -> Unit
        }
    }

    @Synchronized
    fun history(): List<ConfigChangeEntry> = changeHistory.toList()

    @Synchronized
    fun exportJson(projectId: String? = null, sessionId: String? = null): String =
        json.encodeToString(resolveAll(projectId, sessionId))

    @Synchronized
    fun importJson(
        rawJson: String,
        scope: ConfigScope = ConfigScope.GLOBAL,
        projectId: String? = null,
        sessionId: String? = null
    ): ConfigTransactionReport {
        val parsed = runCatching { json.decodeFromString<Map<String, String>>(rawJson) }.getOrElse { err ->
            return ConfigTransactionReport(
                appliedValues = emptyMap(),
                adjustedValues = emptyMap(),
                unavailableSettings = emptyList(),
                issues = listOf(ConfigValidationIssue("json", "ERROR", "Invalid config JSON: ${err.message}")),
                committed = false,
                verifiedReadBack = false
            )
        }
        return applyTransaction(parsed, scope, projectId, sessionId, reason = "Imported JSON")
    }
}
