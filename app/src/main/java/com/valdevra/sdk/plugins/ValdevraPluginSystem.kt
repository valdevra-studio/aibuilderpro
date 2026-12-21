package com.valdevra.sdk.plugins

import com.valdevra.sdk.core.AgentPermission
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

/**
 * First-party Valdevra plugin & tool registry supporting metadata, permissions,
 * dependency checks, activation lifecycle, and health diagnostics.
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
    val lastDiagnostic: String = "Healthy"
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
        _plugins.value = builtInPlugins().map { meta ->
            val enabled = savedStates[meta.id] ?: true
            ValdevraPluginRecord(
                metadata = meta,
                enabled = enabled,
                status = if (enabled) "ACTIVE" else "DISABLED",
                lastDiagnostic = if (enabled) "Initialized & healthy" else "Disabled by user"
            )
        }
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
        val diag = when {
            !rec.enabled -> "Inactive (disabled)"
            missingDeps.isNotEmpty() -> "Missing active dependency: ${missingDeps.joinToString()}"
            else -> "OK · ${rec.metadata.providedTools.size} tool(s), ${rec.metadata.requiredPermissions.size} permission(s) declared"
        }
        _plugins.update { list ->
            list.map { if (it.metadata.id == pluginId) it.copy(lastDiagnostic = diag) else it }
        }
        return diag
    }

    companion object {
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
