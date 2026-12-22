package com.valdevra.sdk.core

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Valdevra Android Studio SDK core contracts and stable public Kotlin API.
 * Strictly native Android/Kotlin with zero dependencies on host app UI packages.
 */
object ValdevraSdkInfo {
    const val SDK_NAME = "Valdevra Android Studio SDK"
    const val SDK_GROUP = "com.valdevra.sdk"
    const val SDK_VERSION = "1.0.0"
    const val BOM_ARTIFACT = "com.valdevra.sdk:valdevra-bom:$SDK_VERSION"
    const val MIN_ANDROID_API = 24
    const val TARGET_ANDROID_API = 36
}

/**
 * Typed result wrapper used across public Valdevra SDK APIs.
 */
sealed interface ValdevraResult<out T> {
    data class Success<T>(val value: T) : ValdevraResult<T>
    data class Failure(
        val code: String,
        val message: String,
        val causeClass: String? = null,
        val recoverable: Boolean = true
    ) : ValdevraResult<Nothing>

    fun getOrNull(): T? = (this as? Success)?.value
    fun errorOrNull(): Failure? = this as? Failure
}

@Serializable
enum class AgentCapability(val displayName: String, val category: String) {
    CODE_GENERATION("Code Generation", "Engineering"),
    ANDROID_ARCHITECTURE("Android Architecture", "Engineering"),
    KOTLIN("Kotlin Development", "Engineering"),
    COMPOSE("Jetpack Compose UI", "Engineering"),
    DATABASE_DESIGN("Database Design", "Data"),
    API_INTEGRATION("API Integration", "Data"),
    TESTING("Testing & QA", "Quality"),
    DEBUGGING("Debugging & Repair", "Quality"),
    SECURITY_ANALYSIS("Security Analysis", "Quality"),
    PERFORMANCE_OPTIMIZATION("Performance Optimization", "Quality"),
    DOCUMENTATION("Documentation", "Delivery"),
    PROJECT_PLANNING("Project Planning", "Planning"),
    FILE_OPERATIONS("File Operations", "Tools"),
    WORKFLOW_ORCHESTRATION("Workflow Orchestration", "Planning")
}

@Serializable
enum class AgentPermission(
    val displayName: String,
    val description: String,
    val isSensitive: Boolean = false
) {
    FILE_READ("Read Workspace Files", "Read source files, configs, and project structure."),
    FILE_WRITE("Write Workspace Files", "Create or patch source files in the active workspace."),
    FILE_DELETE("Delete Files", "Delete files inside the workspace (guarded by approval).", isSensitive = true),
    RUN_LINTER("Run Static Analysis", "Execute syntax, import, and security checks."),
    RUN_TESTS("Run Verification Tests", "Execute automated verification suites."),
    NETWORK_API("Call External APIs", "Invoke configured REST/OpenAPI endpoints.", isSensitive = true),
    MEMORY_READ("Read Scoped Memory", "Retrieve approved project and agent memory."),
    MEMORY_WRITE("Write Scoped Memory", "Persist non-secret decisions and architecture notes."),
    DELEGATE_AGENT("Delegate Sub-Tasks", "Delegate bounded sub-tasks to other capable agents."),
    BUILD_TRIGGER("Trigger Builds", "Inspect build readiness or trigger configured CI/remote builds.", isSensitive = true),
    GIT_COMMIT("Commit Snapshots", "Record local Git snapshots of verified changes.")
}

@Serializable
enum class AgentMemoryMode(val label: String) {
    DISABLED("Disabled"),
    SESSION_ONLY("Session Only"),
    PROJECT_SCOPED("Project Scoped"),
    AGENT_AND_PROJECT("Agent + Project")
}

@Serializable
enum class AgentSessionMode(val label: String) {
    STATELESS("Stateless"),
    CONVERSATIONAL("Conversational"),
    CHECKPOINTED("Checkpointed")
}

@Serializable
data class AgentExecutionLimits(
    val maxSteps: Int = 12,
    val maxRetries: Int = 2,
    val timeoutMs: Long = 30_000L,
    val maxContextChars: Int = 36_000,
    val maxDelegationDepth: Int = 2,
    val maxTokenBudget: Int = 64_000
)

@Serializable
data class AgentSchemaField(
    val name: String,
    val type: String = "string", // string, number, boolean, array, object
    val description: String = "",
    val required: Boolean = true
)

@Serializable
data class AgentVersionSnapshot(
    val version: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val changeNote: String = "Saved configuration",
    val instructions: String,
    val providerId: String,
    val modelId: String,
    val temperature: Float,
    val maxTokens: Int,
    val capabilities: Set<AgentCapability>,
    val toolNames: Set<String>,
    val permissions: Set<AgentPermission>
)

@Serializable
data class AgentDefinition(
    val id: String = "agent_${UUID.randomUUID().toString().take(8)}",
    val name: String,
    val description: String = "",
    val role: String = "Android Specialist",
    val instructions: String = "",
    val providerId: String = "firebase_gemini",
    val modelId: String = "gemini-4-hydrogen",
    val temperature: Float = 0.3f,
    val topP: Float = 0.95f,
    val maxTokens: Int = 4096,
    val responseConstraint: String = "",
    val capabilities: Set<AgentCapability> = setOf(AgentCapability.KOTLIN, AgentCapability.CODE_GENERATION),
    val toolNames: Set<String> = emptySet(),
    val permissions: Set<AgentPermission> = setOf(
        AgentPermission.FILE_READ,
        AgentPermission.RUN_LINTER,
        AgentPermission.MEMORY_READ
    ),
    val memoryMode: AgentMemoryMode = AgentMemoryMode.PROJECT_SCOPED,
    val sessionMode: AgentSessionMode = AgentSessionMode.CHECKPOINTED,
    val inputSchema: List<AgentSchemaField> = listOf(
        AgentSchemaField("prompt", "string", "Primary user or task objective", true)
    ),
    val outputSchema: List<AgentSchemaField> = listOf(
        AgentSchemaField("summary", "string", "Concise summary of actions and verification", true)
    ),
    val limits: AgentExecutionLimits = AgentExecutionLimits(),
    val allowDelegation: Boolean = false,
    val requireApprovalForSensitive: Boolean = true,
    val isBuiltIn: Boolean = false,
    val isActive: Boolean = true,
    val version: Int = 1,
    val versionHistory: List<AgentVersionSnapshot> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun snapshot(note: String): AgentVersionSnapshot = AgentVersionSnapshot(
        version = version,
        changeNote = note,
        instructions = instructions,
        providerId = providerId,
        modelId = modelId,
        temperature = temperature,
        maxTokens = maxTokens,
        capabilities = capabilities,
        toolNames = toolNames,
        permissions = permissions
    )

    fun withBumpedVersion(note: String): AgentDefinition {
        val archived = (versionHistory + snapshot("v$version prior snapshot")).takeLast(20)
        return copy(
            version = version + 1,
            versionHistory = archived,
            updatedAt = System.currentTimeMillis()
        )
    }

    fun rollbackTo(targetVersion: Int): AgentDefinition? {
        val snap = versionHistory.firstOrNull { it.version == targetVersion } ?: return null
        return copy(
            instructions = snap.instructions,
            providerId = snap.providerId,
            modelId = snap.modelId,
            temperature = snap.temperature,
            maxTokens = snap.maxTokens,
            capabilities = snap.capabilities,
            toolNames = snap.toolNames,
            permissions = snap.permissions,
            version = version + 1,
            versionHistory = (versionHistory + snapshot("Before rollback to v$targetVersion")).takeLast(20),
            updatedAt = System.currentTimeMillis()
        )
    }
}

/**
 * Fluent builder matching the Valdevra public Kotlin SDK developer contract.
 */
class ValdevraAgentBuilder {
    private var id: String = "agent_${UUID.randomUUID().toString().take(8)}"
    private var name: String = "CustomAndroidAgent"
    private var description: String = ""
    private var role: String = "Android Engineer"
    private var instructions: String = "Produce clean, idiomatic Kotlin and Jetpack Compose code."
    private var providerId: String = "firebase_gemini"
    private var modelId: String = "gemini-4-hydrogen"
    private var temperature: Float = 0.3f
    private var maxTokens: Int = 4096
    private val capabilities = linkedSetOf<AgentCapability>()
    private val toolNames = linkedSetOf<String>()
    private val permissions = linkedSetOf(AgentPermission.FILE_READ, AgentPermission.RUN_LINTER)
    private var memoryMode: AgentMemoryMode = AgentMemoryMode.PROJECT_SCOPED
    private var allowDelegation: Boolean = false
    private var requireApprovalForSensitive: Boolean = true
    private var limits: AgentExecutionLimits = AgentExecutionLimits()

    fun id(value: String) = apply { id = value.trim().ifBlank { id } }
    fun name(value: String) = apply { name = value.trim() }
    fun description(value: String) = apply { description = value.trim() }
    fun role(value: String) = apply { role = value.trim() }
    fun instructions(value: String) = apply { instructions = value }
    fun provider(providerId: String, modelId: String) = apply {
        this.providerId = providerId
        this.modelId = modelId
    }
    fun model(modelId: String) = apply { this.modelId = modelId }
    fun temperature(value: Float) = apply { temperature = value.coerceIn(0f, 2f) }
    fun maxTokens(value: Int) = apply { maxTokens = value.coerceIn(256, 32_768) }
    fun capabilities(vararg caps: AgentCapability) = apply { capabilities.addAll(caps) }
    fun tools(vararg names: String) = apply { toolNames.addAll(names) }
    fun tools(names: Collection<String>) = apply { toolNames.addAll(names) }
    fun permissions(vararg perms: AgentPermission) = apply {
        permissions.clear()
        permissions.addAll(perms)
    }
    fun memoryMode(mode: AgentMemoryMode) = apply { memoryMode = mode }
    fun allowDelegation(enabled: Boolean) = apply { allowDelegation = enabled }
    fun requireApprovalForSensitive(required: Boolean) = apply { requireApprovalForSensitive = required }
    fun limits(value: AgentExecutionLimits) = apply { limits = value }

    fun build(): AgentDefinition {
        require(name.isNotBlank()) { "Agent name cannot be blank" }
        return AgentDefinition(
            id = id,
            name = name,
            description = description,
            role = role,
            instructions = instructions,
            providerId = providerId,
            modelId = modelId,
            temperature = temperature,
            maxTokens = maxTokens,
            capabilities = if (capabilities.isEmpty()) setOf(AgentCapability.KOTLIN) else capabilities.toSet(),
            toolNames = toolNames.toSet(),
            permissions = permissions.toSet(),
            memoryMode = memoryMode,
            allowDelegation = allowDelegation,
            requireApprovalForSensitive = requireApprovalForSensitive,
            limits = limits
        )
    }
}

object ValdevraAgent {
    fun builder(): ValdevraAgentBuilder = ValdevraAgentBuilder()
}

@Serializable
data class ValdevraSecurityPolicy(
    val allowSensitiveWithoutApproval: Boolean = false,
    val blockSecretStorageInMemory: Boolean = true,
    val enforceToolPermissionChecks: Boolean = true,
    val maxDelegationDepth: Int = 3,
    val redactSecretsInLogs: Boolean = true,
    val allowedToolNames: Set<String>? = null
) {
    fun isPermissionAllowed(
        agent: AgentDefinition,
        permission: AgentPermission
    ): Boolean {
        if (!enforceToolPermissionChecks) return true
        return permission in agent.permissions
    }

    fun redactSecrets(text: String): String {
        if (!redactSecretsInLogs) return text
        return SECRET_PATTERNS.fold(text) { acc, regex ->
            regex.replace(acc) { "[REDACTED_SECRET]" }
        }
    }

    fun containsPotentialSecret(text: String): Boolean =
        SECRET_PATTERNS.any { it.containsMatchIn(text) }

    companion object {
        private val SECRET_PATTERNS = listOf(
            Regex("""sk-[A-Za-z0-9\-_]{16,}"""),
            Regex("""AIza[0-9A-Za-z\-_]{24,}"""),
            Regex("""ghp_[A-Za-z0-9]{20,}"""),
            Regex("""xoxb-[0-9A-Za-z\-]{10,}"""),
            Regex("""-----BEGIN (?:RSA |EC )?PRIVATE KEY-----"""),
            Regex("""Bearer\s+[A-Za-z0-9\-_\.]{20,}""", RegexOption.IGNORE_CASE)
        )
    }
}

@Serializable
enum class AgentTestCategory(val label: String) {
    PROMPT_QUALITY("Prompt / Output"),
    SCHEMA_VALIDATION("JSON Schema"),
    TOOL_PERMISSION("Tool Permission"),
    FAILURE_HANDLING("Failure Handling"),
    TIMEOUT_LIMIT("Timeout Policy")
}

@Serializable
data class AgentTestCase(
    val id: String = "tc_${UUID.randomUUID().toString().take(8)}",
    val name: String,
    val category: AgentTestCategory = AgentTestCategory.PROMPT_QUALITY,
    val inputPrompt: String,
    val requiredSubstrings: List<String> = emptyList(),
    val forbiddenSubstrings: List<String> = emptyList(),
    val expectedJsonKeys: List<String> = emptyList(),
    val requiredPermission: AgentPermission? = null,
    val timeoutMs: Long = 20_000L
)

@Serializable
data class AgentTestCaseResult(
    val testCaseId: String,
    val testName: String,
    val category: AgentTestCategory,
    val passed: Boolean,
    val checksPassed: List<String>,
    val checksFailed: List<String>,
    val latencyMs: Long,
    val outputPreview: String,
    val tokensUsed: Int = 0
)

@Serializable
data class AgentEvaluationReport(
    val agentId: String,
    val agentVersion: Int,
    val evaluatedAt: Long = System.currentTimeMillis(),
    val results: List<AgentTestCaseResult>,
    val passedCount: Int,
    val totalCount: Int,
    val verifiedPass: Boolean,
    val summary: String
) {
    fun exportMarkdownReport(redact: (String) -> String = { it }): String = buildString {
        appendLine("# Valdevra Agent Evaluation Report")
        appendLine()
        appendLine("- **Agent ID:** `$agentId` (v$agentVersion)")
        appendLine("- **Status:** ${if (verifiedPass) "VERIFIED_PASS" else "NEEDS_ATTENTION"} ($passedCount/$totalCount tests)")
        appendLine("- **Summary:** ${redact(summary)}")
        appendLine()
        appendLine("## Test Case Results")
        results.forEach { tc ->
            appendLine("- **[${if (tc.passed) "PASS" else "FAIL"}] ${tc.testName}** (${tc.latencyMs}ms)")
            if (tc.checksFailed.isNotEmpty()) {
                appendLine("  - Failed checks: ${redact(tc.checksFailed.joinToString("; "))}")
            }
            if (tc.outputPreview.isNotBlank()) {
                appendLine("  - Output preview: ${redact(tc.outputPreview.replace('\n', ' ').take(240))}")
            }
        }
    }.trim()
}
