package com.valdevra.sdk.plugins

import com.valdevra.sdk.core.AgentPermission
import com.valdevra.sdk.core.ValdevraResult
import com.valdevra.sdk.core.ValdevraSdkInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/**
 * First-party Valdevra plugin & tool registry supporting metadata, permissions,
 * semantic version compatibility checks, dependency-safe lifecycle transitions,
 * custom plugin registration, and health diagnostics.
 */
@Serializable
enum class PluginCategory(val label: String) {
    MODEL("Models"),
    AGENT("Agents"),
    DEVELOPMENT("Development"),
    PROJECT("Projects"),
    INTEGRATION("Integrations"),
    QUALITY("Quality"),
    PRODUCTIVITY("Productivity")
}

@Serializable
data class ValdevraToolDefinition(
    val name: String,
    val description: String,
    val requiredPermission: AgentPermission,
    val category: String = "Workspace",
    val parametersSummary: String = "{}"
)

@Serializable
data class ToolAuthorizationReport(
    val authorizedTools: List<String>,
    val missingTools: List<String>,
    val deniedTools: Map<String, AgentPermission>
) {
    val isFullyAuthorized: Boolean get() = missingTools.isEmpty() && deniedTools.isEmpty()
}

@Serializable
data class ValdevraPluginMetadata(
    val id: String,
    val name: String,
    val version: String,
    val author: String = "Valdevra First-Party",
    val category: PluginCategory,
    val description: String,
    val requiredPermissions: Set<AgentPermission> = emptySet(),
    val dependsOnPluginIds: Set<String> = emptySet(),
    val providedTools: List<String> = emptyList(),
    val minSdkVersion: String = "1.0.0"
)

@Serializable
data class ValdevraPluginRecord(
    val metadata: ValdevraPluginMetadata,
    val enabled: Boolean = true,
    val status: String = "ACTIVE",
    val lastDiagnostic: String = "Healthy",
    val isBuiltIn: Boolean = true
)

interface ValdevraPluginStateBackend {
    suspend fun loadPluginStates(): Map<String, Boolean>
    suspend fun savePluginState(pluginId: String, enabled: Boolean)
}

class InMemoryPluginStateBackend : ValdevraPluginStateBackend {
    private val state = mutableMapOf<String, Boolean>()
    override suspend fun loadPluginStates(): Map<String, Boolean> = state.toMap()
    override suspend fun savePluginState(pluginId: String, enabled: Boolean) {
        state[pluginId] = enabled
    }
}

class ValdevraToolRegistry {
    private val _tools = MutableStateFlow<List<ValdevraToolDefinition>>(defaultBuiltInTools())
    val tools: StateFlow<List<ValdevraToolDefinition>> = _tools.asStateFlow()

    fun register(tool: ValdevraToolDefinition) {
        _tools.update { list -> list.filterNot { it.name == tool.name } + tool }
    }

    fun get(name: String): ValdevraToolDefinition? = _tools.value.firstOrNull { it.name == name }

    fun names(): Set<String> = _tools.value.map { it.name }.toSet()

    /**
     * Checks that every requested tool exists in the registry and is covered by the agent's
     * declared least-privilege permissions.
     */
    fun validateAgentTools(
        requestedToolNames: Set<String>,
        agentPermissions: Set<AgentPermission>
    ): ToolAuthorizationReport {
        val authorized = mutableListOf<String>()
        val missing = mutableListOf<String>()
        val denied = linkedMapOf<String, AgentPermission>()

        requestedToolNames.sorted().forEach { name ->
            val def = get(name)
            when {
                def == null -> missing.add(name)
                def.requiredPermission !in agentPermissions -> denied[name] = def.requiredPermission
                else -> authorized.add(name)
            }
        }
        return ToolAuthorizationReport(
            authorizedTools = authorized,
            missingTools = missing,
            deniedTools = denied
        )
    }

    companion object {
        fun defaultBuiltInTools(): List<ValdevraToolDefinition> = listOf(
            ValdevraToolDefinition("list_files", "List workspace source files", AgentPermission.FILE_READ, "Filesystem"),
            ValdevraToolDefinition("read_file", "Read contents of a project file", AgentPermission.FILE_READ, "Filesystem", "{\"path\":\"string\"}"),
            ValdevraToolDefinition("write_file", "Create or overwrite a workspace file", AgentPermission.FILE_WRITE, "Filesystem", "{\"path\":\"string\",\"content\":\"string\"}"),
            ValdevraToolDefinition("apply_patch", "Apply minimal search/replace code patch", AgentPermission.FILE_WRITE, "Filesystem", "{\"path\":\"string\",\"target\":\"string\",\"replacement\":\"string\"}"),
            ValdevraToolDefinition("delete_file", "Delete a workspace file (approval-gated)", AgentPermission.FILE_DELETE, "Filesystem", "{\"path\":\"string\"}"),
            ValdevraToolDefinition("rename_file", "Move or rename a file", AgentPermission.FILE_WRITE, "Filesystem", "{\"oldPath\":\"string\",\"newPath\":\"string\"}"),
            ValdevraToolDefinition("search_code", "Search text inside workspace files", AgentPermission.FILE_READ, "Index", "{\"query\":\"string\"}"),
            ValdevraToolDefinition("search_symbols", "Search indexed classes, functions & interfaces", AgentPermission.FILE_READ, "Index", "{\"query\":\"string\"}"),
            ValdevraToolDefinition("inspect_project", "Summarize workspace structure & symbol count", AgentPermission.FILE_READ, "Project"),
            ValdevraToolDefinition("inspect_dependencies", "Parse Gradle/package dependency manifests", AgentPermission.FILE_READ, "Project"),
            ValdevraToolDefinition("run_linter", "Run syntax, import & secret static checks", AgentPermission.RUN_LINTER, "Quality"),
            ValdevraToolDefinition("create_backup", "Snapshot project workspace into internal backup", AgentPermission.FILE_READ, "Safety")
        )
    }
}

class ValdevraPluginRegistry(
    private val backend: ValdevraPluginStateBackend = InMemoryPluginStateBackend()
) {
    private val _plugins = MutableStateFlow<List<ValdevraPluginRecord>>(emptyList())
    val plugins: StateFlow<List<ValdevraPluginRecord>> = _plugins.asStateFlow()

    suspend fun hydrate() {
        val savedStates = backend.loadPluginStates()
        val customPlugins = _plugins.value.filterNot { it.isBuiltIn }
        val builtIns = builtInPlugins().map { meta ->
            val enabled = savedStates[meta.id] ?: true
            ValdevraPluginRecord(
                metadata = meta,
                enabled = enabled,
                status = if (enabled) "ACTIVE" else "DISABLED",
                lastDiagnostic = if (enabled) "Initialized & healthy" else "Disabled by user",
                isBuiltIn = true
            )
        }
        _plugins.value = builtIns + customPlugins
    }

    suspend fun registerCustomPlugin(
        metadata: ValdevraPluginMetadata,
        enableImmediately: Boolean = true
    ): ValdevraResult<ValdevraPluginRecord> {
        val cleanId = metadata.id.trim()
        val cleanName = metadata.name.trim()
        if (cleanId.isBlank() || cleanName.isBlank()) {
            return ValdevraResult.Failure("INVALID_PLUGIN", "Plugin id and name must not be blank.")
        }
        if (builtInPlugins().any { it.id == cleanId }) {
            return ValdevraResult.Failure("DUPLICATE_PLUGIN_ID", "Cannot overwrite built-in plugin '$cleanId'.")
        }
        if (!isVersionCompatible(metadata.minSdkVersion, ValdevraSdkInfo.SDK_VERSION)) {
            return ValdevraResult.Failure(
                "SDK_VERSION_INCOMPATIBLE",
                "Plugin '$cleanName' requires SDK >= ${metadata.minSdkVersion}, current is ${ValdevraSdkInfo.SDK_VERSION}."
            )
        }
        val missingDeps = metadata.dependsOnPluginIds.filter { depId ->
            _plugins.value.none { it.metadata.id == depId && (!enableImmediately || it.enabled) }
        }
        if (missingDeps.isNotEmpty()) {
            return ValdevraResult.Failure(
                "MISSING_DEPENDENCIES",
                "Plugin '$cleanName' requires active dependencies: ${missingDeps.joinToString()}."
            )
        }
        val rec = ValdevraPluginRecord(
            metadata = metadata.copy(id = cleanId, name = cleanName),
            enabled = enableImmediately,
            status = if (enableImmediately) "ACTIVE" else "DISABLED",
            lastDiagnostic = if (enableImmediately) "Registered & compatible (SDK ${ValdevraSdkInfo.SDK_VERSION})" else "Registered (disabled)",
            isBuiltIn = false
        )
        backend.savePluginState(cleanId, enableImmediately)
        _plugins.update { list -> list.filterNot { it.metadata.id == cleanId } + rec }
        return ValdevraResult.Success(rec)
    }

    suspend fun unregisterCustomPlugin(pluginId: String): ValdevraResult<Unit> {
        val rec = _plugins.value.firstOrNull { it.metadata.id == pluginId }
            ?: return ValdevraResult.Failure("PLUGIN_NOT_FOUND", "Plugin '$pluginId' not found.")
        if (rec.isBuiltIn) {
            return ValdevraResult.Failure("BUILTIN_PROTECTED", "Built-in plugin '${rec.metadata.name}' cannot be removed.")
        }
        val activeDependents = _plugins.value.filter {
            it.metadata.id != pluginId && it.enabled && pluginId in it.metadata.dependsOnPluginIds
        }
        if (activeDependents.isNotEmpty()) {
            return ValdevraResult.Failure(
                "ACTIVE_DEPENDENTS",
                "Disable dependent plugin(s) first: ${activeDependents.joinToString { it.metadata.name }}."
            )
        }
        _plugins.update { list -> list.filterNot { it.metadata.id == pluginId } }
        return ValdevraResult.Success(Unit)
    }

    suspend fun setEnabled(pluginId: String, enabled: Boolean): String {
        val current = _plugins.value.firstOrNull { it.metadata.id == pluginId } ?: return "Plugin not found."
        if (enabled) {
            val missingDeps = current.metadata.dependsOnPluginIds.filter { depId ->
                _plugins.value.none { it.metadata.id == depId && it.enabled }
            }
            if (missingDeps.isNotEmpty()) {
                return "Enable required dependencies first: ${missingDeps.joinToString()}"
            }
        } else {
            val activeDependents = _plugins.value.filter {
                it.metadata.id != pluginId && it.enabled && pluginId in it.metadata.dependsOnPluginIds
            }
            if (activeDependents.isNotEmpty()) {
                return "Disable dependent plugin(s) first: ${activeDependents.joinToString { it.metadata.name }}"
            }
        }
        backend.savePluginState(pluginId, enabled)
        _plugins.update { list ->
            list.map { rec ->
                if (rec.metadata.id == pluginId) {
                    rec.copy(
                        enabled = enabled,
                        status = if (enabled) "ACTIVE" else "DISABLED",
                        lastDiagnostic = if (enabled) "Activated cleanly" else "Deactivated by user"
                    )
                } else rec
            }
        }
        return if (enabled) "Enabled ${current.metadata.name}" else "Disabled ${current.metadata.name}"
    }

    fun runDiagnostics(pluginId: String): String {
        val rec = _plugins.value.firstOrNull { it.metadata.id == pluginId } ?: return "Plugin not found."
        val missingDeps = rec.metadata.dependsOnPluginIds.filter { depId ->
            _plugins.value.none { it.metadata.id == depId && it.enabled }
        }
        val compatible = isVersionCompatible(rec.metadata.minSdkVersion, ValdevraSdkInfo.SDK_VERSION)
        val diag = when {
            !compatible -> "Incompatible: requires SDK >= ${rec.metadata.minSdkVersion}"
            !rec.enabled -> "Inactive (disabled)"
            missingDeps.isNotEmpty() -> "Missing active dependency: ${missingDeps.joinToString()}"
            else -> "OK · v${rec.metadata.version} · ${rec.metadata.providedTools.size} tool(s), ${rec.metadata.requiredPermissions.size} permission(s) declared"
        }
        _plugins.update { list ->
            list.map { if (it.metadata.id == pluginId) it.copy(lastDiagnostic = diag) else it }
        }
        return diag
    }

    fun exportRegistryMarkdown(): String = buildString {
        appendLine("# Valdevra Plugin Registry")
        appendLine()
        _plugins.value.forEach { rec ->
            val m = rec.metadata
            val perms = if (m.requiredPermissions.isEmpty()) "none" else m.requiredPermissions.joinToString { it.name }
            appendLine("- **${m.name}** (`${m.id}` v${m.version}) [${rec.status}] — ${m.category.label} · permissions: `$perms`")
        }
    }.trim()

    companion object {
        fun isVersionCompatible(minRequired: String, current: String): Boolean {
            fun parse(v: String): List<Int> = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
            val req = parse(minRequired)
            val cur = parse(current)
            val maxLen = maxOf(req.size, cur.size)
            for (i in 0 until maxLen) {
                val r = req.getOrElse(i) { 0 }
                val c = cur.getOrElse(i) { 0 }
                if (c != r) return c > r
            }
            return true
        }

        fun builtInPlugins(): List<ValdevraPluginMetadata> = listOf(
            ValdevraPluginMetadata(
                id = "valdevra.plugin.kotlin_compose",
                name = "Kotlin & Compose DevTools",
                version = "1.0.0",
                category = PluginCategory.DEVELOPMENT,
                description = "Kotlin/Compose code generation, formatting, static checks, and symbol indexing.",
                requiredPermissions = setOf(AgentPermission.FILE_READ, AgentPermission.FILE_WRITE, AgentPermission.RUN_LINTER),
                providedTools = listOf("read_file", "write_file", "apply_patch", "search_symbols", "run_linter")
            ),
            ValdevraPluginMetadata(
                id = "valdevra.plugin.security_suite",
                name = "Security & Policy Guard",
                version = "1.0.0",
                category = PluginCategory.QUALITY,
                description = "Secret redaction, least-privilege enforcement, protected file locks, and dependency auditing.",
                requiredPermissions = setOf(AgentPermission.FILE_READ, AgentPermission.RUN_LINTER),
                providedTools = listOf("run_linter", "inspect_dependencies", "search_code")
            ),
            ValdevraPluginMetadata(
                id = "valdevra.plugin.git_integration",
                name = "Native Git Snapshot Engine",
                version = "1.0.0",
                category = PluginCategory.INTEGRATION,
                description = "Local branching, diffs, milestone commits, and file rollback without native shell requirements.",
                requiredPermissions = setOf(AgentPermission.FILE_READ, AgentPermission.GIT_COMMIT),
                providedTools = listOf("create_backup")
            ),
            ValdevraPluginMetadata(
                id = "valdevra.plugin.rest_openapi",
                name = "REST & OpenAPI Studio",
                version = "1.0.0",
                category = PluginCategory.INTEGRATION,
                description = "HTTP endpoint testing, environment variable interpolation, and schema helpers.",
                requiredPermissions = setOf(AgentPermission.NETWORK_API, AgentPermission.FILE_READ),
                providedTools = listOf("inspect_project")
            ),
            ValdevraPluginMetadata(
                id = "valdevra.plugin.litert_local",
                name = "LiteRT-LM On-Device Inference",
                version = "1.0.0",
                category = PluginCategory.MODEL,
                description = "Hardware-aware offline local LLM execution via Android LiteRT-LM runtime.",
                requiredPermissions = setOf(AgentPermission.MEMORY_READ),
                providedTools = emptyList()
            ),
            ValdevraPluginMetadata(
                id = "valdevra.plugin.android_templates",
                name = "Native Android Templates Pack",
                version = "1.0.0",
                category = PluginCategory.PROJECT,
                description = "Real compilable Kotlin + Compose Material 3 starter templates for multi-file scaffolding.",
                requiredPermissions = setOf(AgentPermission.FILE_WRITE),
                dependsOnPluginIds = setOf("valdevra.plugin.kotlin_compose"),
                providedTools = listOf("list_files", "write_file")
            )
        )
    }
}
