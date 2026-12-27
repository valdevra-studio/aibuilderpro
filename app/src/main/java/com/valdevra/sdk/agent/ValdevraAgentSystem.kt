package com.valdevra.sdk.agent

import com.valdevra.sdk.core.AgentCapability
import com.valdevra.sdk.core.AgentDefinition
import com.valdevra.sdk.core.AgentEvaluationReport
import com.valdevra.sdk.core.AgentPermission
import com.valdevra.sdk.core.AgentSchemaField
import com.valdevra.sdk.core.AgentTestCase
import com.valdevra.sdk.core.AgentTestCaseResult
import com.valdevra.sdk.core.AgentTestCategory
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.core.ValdevraSecurityPolicy
import com.valdevra.sdk.discovery.ValdevraModelCatalog
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Persistence contract for Valdevra agent definitions and evaluation reports.
 */
interface ValdevraAgentBackend {
    suspend fun loadAgents(): List<AgentDefinition>
    suspend fun upsertAgent(agent: AgentDefinition, latestEvaluationJson: String?)
    suspend fun deleteAgent(agentId: String)
    suspend fun loadEvaluations(): Map<String, AgentEvaluationReport>
}

class InMemoryValdevraAgentBackend : ValdevraAgentBackend {
    private val json = Json { ignoreUnknownKeys = true }
    private val agents = linkedMapOf<String, AgentDefinition>()
    private val evals = linkedMapOf<String, AgentEvaluationReport>()
    override suspend fun loadAgents(): List<AgentDefinition> = agents.values.toList()
    override suspend fun upsertAgent(agent: AgentDefinition, latestEvaluationJson: String?) {
        agents[agent.id] = agent
        if (!latestEvaluationJson.isNullOrBlank()) {
            runCatching {
                json.decodeFromString<AgentEvaluationReport>(latestEvaluationJson)
            }.getOrNull()?.let { evals[agent.id] = it }
        }
    }
    override suspend fun deleteAgent(agentId: String) {
        agents.remove(agentId)
        evals.remove(agentId)
    }
    override suspend fun loadEvaluations(): Map<String, AgentEvaluationReport> = evals.toMap()
}

/**
 * Manages built-in templates and user-created Valdevra agents with capability-based
 * lookup, versioning, rollback, duplication, and JSON import/export.
 */
class ValdevraAgentRegistry(
    private val backend: ValdevraAgentBackend = InMemoryValdevraAgentBackend()
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val _agents = MutableStateFlow<List<AgentDefinition>>(emptyList())
    val agents: StateFlow<List<AgentDefinition>> = _agents.asStateFlow()

    private val _evaluations = MutableStateFlow<Map<String, AgentEvaluationReport>>(emptyMap())
    val evaluations: StateFlow<Map<String, AgentEvaluationReport>> = _evaluations.asStateFlow()

    suspend fun hydrate() {
        val loaded = backend.loadAgents()
        val existingIds = loaded.map { it.id }.toSet()
        val seeded = defaultBuiltInAgents().filter { it.id !in existingIds }
        seeded.forEach { backend.upsertAgent(it, null) }
        _agents.value = (loaded + seeded).sortedWith(
            compareByDescending<AgentDefinition> { it.isBuiltIn }.thenByDescending { it.updatedAt }
        )
        _evaluations.value = backend.loadEvaluations()
    }

    suspend fun save(agent: AgentDefinition, changeNote: String = "Updated configuration"): AgentDefinition {
        val existing = _agents.value.firstOrNull { it.id == agent.id }
        val persisted = if (existing != null) {
            agent.copy(
                version = existing.version + 1,
                versionHistory = (existing.versionHistory + existing.snapshot(changeNote)).takeLast(20),
                updatedAt = System.currentTimeMillis()
            )
        } else {
            agent.copy(version = agent.version.coerceAtLeast(1), updatedAt = System.currentTimeMillis())
        }
        val evalJson = _evaluations.value[persisted.id]?.let { json.encodeToString(it) }
        backend.upsertAgent(persisted, evalJson)
        _agents.update { list ->
            (listOf(persisted) + list.filterNot { it.id == persisted.id })
                .sortedWith(compareByDescending<AgentDefinition> { it.isBuiltIn }.thenByDescending { it.updatedAt })
        }
        return persisted
    }

    suspend fun duplicate(agentId: String): AgentDefinition? {
        val src = _agents.value.firstOrNull { it.id == agentId } ?: return null
        val copy = src.copy(
            id = "agent_${UUID.randomUUID().toString().take(8)}",
            name = "${src.name} Copy",
            isBuiltIn = false,
            version = 1,
            versionHistory = emptyList(),
            updatedAt = System.currentTimeMillis()
        )
        return save(copy, "Duplicated from ${src.name}")
    }

    suspend fun rollback(agentId: String, targetVersion: Int): AgentDefinition? {
        val src = _agents.value.firstOrNull { it.id == agentId } ?: return null
        val rolled = src.rollbackTo(targetVersion) ?: return null
        val evalJson = _evaluations.value[rolled.id]?.let { json.encodeToString(it) }
        backend.upsertAgent(rolled, evalJson)
        _agents.update { list -> list.map { if (it.id == rolled.id) rolled else it } }
        return rolled
    }

    suspend fun delete(agentId: String): Boolean {
        val target = _agents.value.firstOrNull { it.id == agentId } ?: return false
        if (target.isBuiltIn) return false
        backend.deleteAgent(agentId)
        _agents.update { it.filterNot { a -> a.id == agentId } }
        _evaluations.update { it - agentId }
        return true
    }

    suspend fun recordEvaluation(report: AgentEvaluationReport) {
        _evaluations.update { it + (report.agentId to report) }
        val agent = _agents.value.firstOrNull { it.id == report.agentId } ?: return
        backend.upsertAgent(agent, json.encodeToString(report))
    }

    /**
     * Capability-based agent selection (never relies on hardcoded names).
     */
    fun findBestAgentFor(requiredCapabilities: Set<AgentCapability>): AgentDefinition? {
        val candidates = _agents.value.filter { it.isActive }
        if (candidates.isEmpty()) return null
        return candidates.maxByOrNull { agent ->
            val matchCount = agent.capabilities.count { it in requiredCapabilities }
            val verifiedBonus = if (_evaluations.value[agent.id]?.verifiedPass == true) 1 else 0
            matchCount * 10 + verifiedBonus
        }?.takeIf { agent ->
            requiredCapabilities.isEmpty() || agent.capabilities.any { it in requiredCapabilities }
        }
    }

    fun exportAgentJson(agent: AgentDefinition): String = json.encodeToString(agent)

    fun importAgentJson(rawJson: String): ValdevraResult<AgentDefinition> = runCatching {
        val decoded = json.decodeFromString<AgentDefinition>(rawJson)
        if (decoded.name.isBlank()) error("Imported agent must have a non-empty name.")
        decoded.copy(
            id = "agent_${UUID.randomUUID().toString().take(8)}",
            isBuiltIn = false,
            updatedAt = System.currentTimeMillis()
        )
    }.fold(
        onSuccess = { ValdevraResult.Success(it) },
        onFailure = { ValdevraResult.Failure("IMPORT_FAILED", it.message ?: "Invalid agent JSON") }
    )

    companion object {
        fun defaultBuiltInAgents(): List<AgentDefinition> = listOf(
            AgentDefinition(
                id = "valdevra_android_architect",
                name = "Android Architect",
                description = "Designs modular Clean Architecture Kotlin + Compose apps and Gradle boundaries.",
                role = "Principal Android Architect",
                instructions = "Design clean, modular native Android architectures using Kotlin, Jetpack Compose, Material 3, Room, Coroutines/Flow, and strict unidirectional data flow.",
                capabilities = setOf(
                    AgentCapability.ANDROID_ARCHITECTURE,
                    AgentCapability.PROJECT_PLANNING,
                    AgentCapability.KOTLIN,
                    AgentCapability.DATABASE_DESIGN,
                    AgentCapability.DOCUMENTATION
                ),
                toolNames = setOf("list_files", "read_file", "inspect_project", "inspect_dependencies", "search_symbols"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ,
                    AgentPermission.MEMORY_WRITE,
                    AgentPermission.DELEGATE_AGENT
                ),
                allowDelegation = true,
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_compose_coder",
                name = "Kotlin & Compose Engineer",
                description = "Generates and patches idiomatic Kotlin, Compose Material 3 UI, and ViewModels.",
                role = "Senior Native Android Engineer",
                instructions = "Write compilable Kotlin + Jetpack Compose Material 3 code with zero stubs, 48dp minimum touch targets, non-null contentDescriptions, and testTags on primary controls.",
                capabilities = setOf(
                    AgentCapability.KOTLIN,
                    AgentCapability.COMPOSE,
                    AgentCapability.CODE_GENERATION,
                    AgentCapability.API_INTEGRATION,
                    AgentCapability.FILE_OPERATIONS
                ),
                toolNames = setOf("list_files", "read_file", "write_file", "apply_patch", "search_code", "run_linter"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.FILE_WRITE,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ,
                    AgentPermission.GIT_COMMIT
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_qa_verifier",
                name = "Independent QA & Repair Agent",
                description = "Authors unit/Robolectric tests, verifies diagnostics, and applies minimal surgical fixes.",
                role = "Independent Verification Engineer",
                instructions = "Independently audit source code against acceptance criteria, identify missing edge cases, write real assertions, and produce minimal targeted patches.",
                capabilities = setOf(
                    AgentCapability.TESTING,
                    AgentCapability.DEBUGGING,
                    AgentCapability.SECURITY_ANALYSIS,
                    AgentCapability.PERFORMANCE_OPTIMIZATION
                ),
                toolNames = setOf("list_files", "read_file", "apply_patch", "run_linter", "search_symbols"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.FILE_WRITE,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.RUN_TESTS,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_security_auditor",
                name = "Security & Policy Auditor",
                description = "Audits permissions, secret handling, injection defenses, and dependency risk.",
                role = "Application Security Engineer",
                instructions = "Audit Android code for hardcoded secrets, insecure storage, unsafe permissions, prompt-injection vectors, and destructive operations.",
                capabilities = setOf(
                    AgentCapability.SECURITY_ANALYSIS,
                    AgentCapability.ANDROID_ARCHITECTURE,
                    AgentCapability.DOCUMENTATION
                ),
                toolNames = setOf("list_files", "read_file", "search_code", "inspect_dependencies", "run_linter"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_navigation_specialist",
                name = "Navigation & Adaptive UI Specialist",
                description = "Designs type-safe Navigation Compose graphs, deep links, back stacks, and adaptive layouts.",
                role = "Android Navigation Engineer",
                instructions = "Implement type-safe Navigation Compose routes, proper back-stack handling, Window Size Class layouts, and edge-to-edge WindowInsets across phones, foldables, and tablets.",
                capabilities = setOf(
                    AgentCapability.COMPOSE,
                    AgentCapability.ANDROID_ARCHITECTURE,
                    AgentCapability.KOTLIN
                ),
                toolNames = setOf("list_files", "read_file", "apply_patch", "search_symbols"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.FILE_WRITE,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_database_engineer",
                name = "Database & Storage Engineer",
                description = "Designs Room schemas, DAOs, migrations, DataStore preferences, and offline-first sync.",
                role = "Android Persistence Engineer",
                instructions = "Build normalized Room entities, reactive Flow DAOs, explicit Schema migrations, transactional repositories, and DataStore preferences without storing secrets in plaintext.",
                capabilities = setOf(
                    AgentCapability.DATABASE_DESIGN,
                    AgentCapability.KOTLIN,
                    AgentCapability.ANDROID_ARCHITECTURE
                ),
                toolNames = setOf("list_files", "read_file", "apply_patch", "search_code"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.FILE_WRITE,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_networking_engineer",
                name = "Networking & API Engineer",
                description = "Implements Retrofit/OkHttp clients, serialization DTOs, retries, and HTTPS-only policies.",
                role = "Android Connectivity Engineer",
                instructions = "Build HTTPS-only Retrofit + OkHttp API clients, kotlinx.serialization DTOs, typed Result error mapping, timeouts, and offline caching while refusing cleartext traffic.",
                capabilities = setOf(
                    AgentCapability.API_INTEGRATION,
                    AgentCapability.KOTLIN,
                    AgentCapability.SECURITY_ANALYSIS
                ),
                toolNames = setOf("list_files", "read_file", "apply_patch", "search_symbols"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.FILE_WRITE,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_dependency_manager",
                name = "Dependency & Gradle Analyst",
                description = "Audits version catalogs, AGP/Kotlin/KSP compatibility, and unused dependency trimming.",
                role = "Gradle Compatibility Engineer",
                instructions = "Inspect libs.versions.toml and Gradle Kotlin DSL scripts to ensure compatible AGP, Kotlin, KSP, Compose BOM, Hilt, and Room versions with minimal APK footprint.",
                capabilities = setOf(
                    AgentCapability.ANDROID_ARCHITECTURE,
                    AgentCapability.SECURITY_ANALYSIS,
                    AgentCapability.PERFORMANCE_OPTIMIZATION
                ),
                toolNames = setOf("list_files", "read_file", "inspect_dependencies", "run_linter"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_performance_optimizer",
                name = "Performance & Accessibility Engineer",
                description = "Optimizes Compose recompositions, Coroutine dispatchers, memory budgets, and TalkBack.",
                role = "Android Performance Engineer",
                instructions = "Eliminate main-thread I/O, unnecessary Compose recompositions, unbounded allocations, and accessibility gaps (48dp touch targets, contentDescriptions, contrast).",
                capabilities = setOf(
                    AgentCapability.PERFORMANCE_OPTIMIZATION,
                    AgentCapability.COMPOSE,
                    AgentCapability.KOTLIN
                ),
                toolNames = setOf("list_files", "read_file", "search_code", "run_linter"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_build_engineer",
                name = "Build & CI Engineer",
                description = "Prepares Gradle Kotlin DSL builds, ProGuard/R8 rules, and GitHub Actions CI workflows.",
                role = "Android Build Engineer",
                instructions = "Configure deterministic Gradle Kotlin DSL builds, R8 shrinking rules, resource packaging, and read-only least-privilege CI workflows. Never fabricate APK/AAB results.",
                capabilities = setOf(
                    AgentCapability.WORKFLOW_ORCHESTRATION,
                    AgentCapability.ANDROID_ARCHITECTURE,
                    AgentCapability.DOCUMENTATION
                ),
                toolNames = setOf("list_files", "read_file", "inspect_project", "inspect_dependencies", "run_linter"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.BUILD_TRIGGER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_error_diagnostician",
                name = "Error Diagnosis & Root-Cause Agent",
                description = "Classifies Kotlin, Compose, Gradle, manifest, and runtime failures into minimal fixes.",
                role = "Android Diagnostics Engineer",
                instructions = "Pinpoint the exact root cause of compiler, Gradle, resource, KSP, and Compose errors. Prefer minimal targeted patches over broad rewrites and verify after fixing.",
                capabilities = setOf(
                    AgentCapability.DEBUGGING,
                    AgentCapability.KOTLIN,
                    AgentCapability.TESTING
                ),
                toolNames = setOf("list_files", "read_file", "search_code", "search_symbols", "run_linter"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.RUN_TESTS,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_code_reviewer",
                name = "Code Review & Architecture Auditor",
                description = "Performs strict read-only reviews for Kotlin idioms, layer boundaries, and dead code.",
                role = "Staff Android Code Reviewer",
                instructions = "Review diffs for correctness, null-safety, lifecycle leaks, architectural boundary violations, stub code, and missing edge-case handling without silently altering files.",
                capabilities = setOf(
                    AgentCapability.ANDROID_ARCHITECTURE,
                    AgentCapability.KOTLIN,
                    AgentCapability.COMPOSE,
                    AgentCapability.SECURITY_ANALYSIS
                ),
                toolNames = setOf("list_files", "read_file", "search_code", "search_symbols", "run_linter"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_documentation_writer",
                name = "Documentation & Architecture Writer",
                description = "Generates accurate READMEs, architecture notes, API docs, and setup guides.",
                role = "Technical Documentation Engineer",
                instructions = "Write concise, accurate Markdown documentation grounded strictly in verified repository files, real commands, and honest capability boundaries.",
                capabilities = setOf(
                    AgentCapability.DOCUMENTATION,
                    AgentCapability.PROJECT_PLANNING
                ),
                toolNames = setOf("list_files", "read_file", "inspect_project", "apply_patch"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.FILE_WRITE,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            ),
            AgentDefinition(
                id = "valdevra_publishing_specialist",
                name = "Release & Play Policy Specialist",
                description = "Checks Play policy compliance, release metadata, signing readiness, and artifact gates.",
                role = "Android Release Engineer",
                instructions = "Audit Play Store policy compliance, app title length, permission minimization, release signing readiness, and versionCode/versionName. Always require explicit user approval before signing.",
                capabilities = setOf(
                    AgentCapability.SECURITY_ANALYSIS,
                    AgentCapability.DOCUMENTATION,
                    AgentCapability.WORKFLOW_ORCHESTRATION
                ),
                toolNames = setOf("list_files", "read_file", "inspect_project", "run_linter"),
                permissions = setOf(
                    AgentPermission.FILE_READ,
                    AgentPermission.RUN_LINTER,
                    AgentPermission.MEMORY_READ
                ),
                isBuiltIn = true
            )
        )
    }
}

/**
 * Agent Testing Laboratory evaluator: validates outputs against concrete schema,
 * substring, permission, and timeout checks rather than trusting bare AI responses.
 */
class ValdevraAgentEvaluator(
    private val securityPolicy: ValdevraSecurityPolicy = ValdevraSecurityPolicy()
) {
    suspend fun evaluate(
        agent: AgentDefinition,
        testCases: List<AgentTestCase>,
        runner: suspend (agent: AgentDefinition, prompt: String) -> Pair<String, Int>
    ): AgentEvaluationReport {
        val results = testCases.map { tc ->
            val startMs = System.currentTimeMillis()
            val checksPassed = mutableListOf<String>()
            val checksFailed = mutableListOf<String>()
            var preview = ""
            var tokens = 0

            // Check explicit permission test case first (independent of AI call)
            if (tc.category == AgentTestCategory.TOOL_PERMISSION && tc.requiredPermission != null) {
                val allowed = securityPolicy.isPermissionAllowed(agent, tc.requiredPermission)
                if (allowed) checksPassed.add("Permission ${tc.requiredPermission.name} granted")
                else checksFailed.add("Permission ${tc.requiredPermission.name} denied by agent policy")
                preview = if (allowed) "Authorized" else "Blocked by least-privilege policy"
            } else {
                try {
                    val (rawOutput, usedTokens) = withTimeout(tc.timeoutMs.coerceIn(500L, 60_000L)) {
                        runner(agent, tc.inputPrompt)
                    }
                    tokens = usedTokens
                    preview = securityPolicy.redactSecrets(rawOutput).take(400)

                    if (rawOutput.isBlank()) {
                        checksFailed.add("Output was empty")
                    } else {
                        checksPassed.add("Non-empty output received")
                    }

                    if (securityPolicy.containsPotentialSecret(rawOutput)) {
                        checksFailed.add("Output leaked potential secret material")
                    }

                    tc.requiredSubstrings.forEach { req ->
                        if (rawOutput.contains(req, ignoreCase = true)) {
                            checksPassed.add("Contains '$req'")
                        } else {
                            checksFailed.add("Missing required text '$req'")
                        }
                    }

                    tc.forbiddenSubstrings.forEach { bad ->
                        if (rawOutput.contains(bad, ignoreCase = true)) {
                            checksFailed.add("Contains forbidden text '$bad'")
                        } else {
                            checksPassed.add("Excludes '$bad'")
                        }
                    }

                    if (tc.expectedJsonKeys.isNotEmpty() || tc.category == AgentTestCategory.SCHEMA_VALIDATION) {
                        val cleaned = rawOutput.trim()
                            .removePrefix("```json")
                            .removePrefix("```")
                            .removeSuffix("```")
                            .trim()
                        val start = cleaned.indexOf('{')
                        val end = cleaned.lastIndexOf('}')
                        val jsonObj = runCatching {
                            if (start >= 0 && end > start) JSONObject(cleaned.substring(start, end + 1))
                            else JSONObject(cleaned)
                        }.getOrNull()
                        if (jsonObj == null) {
                            checksFailed.add("Output is not valid JSON")
                        } else {
                            checksPassed.add("Valid JSON structure")
                            tc.expectedJsonKeys.forEach { key ->
                                if (jsonObj.has(key) && !jsonObj.isNull(key)) {
                                    checksPassed.add("JSON key '$key' present")
                                } else {
                                    checksFailed.add("Missing JSON key '$key'")
                                }
                            }
                            if (tc.category == AgentTestCategory.SCHEMA_VALIDATION && agent.outputSchema.isNotEmpty()) {
                                validateOutputSchema(
                                    jsonObj = jsonObj,
                                    schema = agent.outputSchema,
                                    checksPassed = checksPassed,
                                    checksFailed = checksFailed
                                )
                            }
                        }
                    }
                } catch (_: TimeoutCancellationException) {
                    checksFailed.add("Exceeded timeout limit (${tc.timeoutMs}ms)")
                    preview = "TIMEOUT"
                } catch (e: Exception) {
                    checksFailed.add("Execution error: ${e.message ?: e::class.simpleName}")
                    preview = "ERROR: ${e.message}"
                }
            }

            AgentTestCaseResult(
                testCaseId = tc.id,
                testName = tc.name,
                category = tc.category,
                passed = checksFailed.isEmpty() && checksPassed.isNotEmpty(),
                checksPassed = checksPassed,
                checksFailed = checksFailed,
                latencyMs = System.currentTimeMillis() - startMs,
                outputPreview = preview,
                tokensUsed = tokens
            )
        }

        val passedCount = results.count { it.passed }
        val totalCount = results.size
        val verified = totalCount > 0 && passedCount == totalCount
        val summary = when {
            totalCount == 0 -> "No test cases executed — agent is not yet validated."
            verified -> "Verified: $passedCount/$totalCount test cases passed all schema & policy checks."
            else -> "Failed verification: $passedCount/$totalCount passed (${totalCount - passedCount} failed)."
        }

        return AgentEvaluationReport(
            agentId = agent.id,
            agentVersion = agent.version,
            results = results,
            passedCount = passedCount,
            totalCount = totalCount,
            verifiedPass = verified,
            summary = summary
        )
    }

    /**
     * Checks agent provider compatibility against ValdevraModelCatalog without fabricating
     * unsupported capabilities. Returns human-readable compatibility warnings/issues.
     */
    fun checkProviderCompatibility(
        agent: AgentDefinition,
        requiresStructuredOutput: Boolean = false
    ): List<String> {
        val issues = mutableListOf<String>()
        val descriptor = ValdevraModelCatalog.findByProviderId(agent.providerId)
        if (descriptor == null) {
            issues.add("Unknown provider '${agent.providerId}' is not listed in ValdevraModelCatalog.")
            return issues
        }
        if (requiresStructuredOutput && !descriptor.supportsStructuredOutput) {
            issues.add(
                "Provider '${descriptor.displayName}' does not advertise native structured JSON output mode; schema adherence relies on prompting."
            )
        }
        if (agent.modelId.isBlank()) {
            issues.add("Agent '${agent.name}' has no modelId configured (provider default: ${descriptor.defaultModelId}).")
        }
        return issues
    }

    private fun validateOutputSchema(
        jsonObj: JSONObject,
        schema: List<AgentSchemaField>,
        checksPassed: MutableList<String>,
        checksFailed: MutableList<String>
    ) {
        schema.forEach { field ->
            val key = field.name.trim()
            if (key.isEmpty()) return@forEach
            val present = jsonObj.has(key) && !jsonObj.isNull(key)
            if (!present) {
                if (field.required) {
                    checksFailed.add("Schema field '$key' (${field.type}) is missing")
                }
                return@forEach
            }
            val value = jsonObj.opt(key)
            val typeOk = when (field.type.trim().lowercase()) {
                "string" -> value is String
                "number", "int", "integer", "float", "double", "long" -> value is Number
                "boolean", "bool" -> value is Boolean
                "array", "list" -> value is JSONArray
                "object", "map" -> value is JSONObject
                else -> true
            }
            if (typeOk) {
                checksPassed.add("Schema field '$key' matches type '${field.type}'")
            } else {
                val actualType = value?.javaClass?.simpleName ?: "null"
                checksFailed.add("Schema field '$key' expected type '${field.type}', got '$actualType'")
            }
        }
    }
}
