package com.valdevra.sdk.persistence

import com.example.core.database.ValdevraAgentDao
import com.example.core.database.ValdevraAgentEntity
import com.example.core.database.ValdevraMemoryDao
import com.example.core.database.ValdevraMemoryEntity
import com.example.core.database.ValdevraPluginStateDao
import com.example.core.database.ValdevraPluginStateEntity
import com.example.core.database.ValdevraWorkflowDao
import com.example.core.database.ValdevraWorkflowEntity
import com.valdevra.sdk.agent.ValdevraAgentBackend
import com.valdevra.sdk.core.AgentDefinition
import com.valdevra.sdk.core.AgentEvaluationReport
import com.valdevra.sdk.memory.MemoryScope
import com.valdevra.sdk.memory.ValdevraMemoryBackend
import com.valdevra.sdk.memory.ValdevraMemoryEntry
import com.valdevra.sdk.plugins.ValdevraPluginStateBackend
import com.valdevra.sdk.workflow.ValdevraWorkflowBackend
import com.valdevra.sdk.workflow.WorkflowDefinition
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val valdevraPersistenceJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

class RoomValdevraAgentBackend(
    private val dao: ValdevraAgentDao
) : ValdevraAgentBackend {
    override suspend fun loadAgents(): List<AgentDefinition> =
        dao.getAll().mapNotNull { row ->
            runCatching { valdevraPersistenceJson.decodeFromString<AgentDefinition>(row.definitionJson) }.getOrNull()
        }

    override suspend fun upsertAgent(agent: AgentDefinition, latestEvaluationJson: String?) {
        val existingEval = latestEvaluationJson ?: dao.getById(agent.id)?.latestEvaluationJson
        dao.upsert(
            ValdevraAgentEntity(
                id = agent.id,
                name = agent.name,
                definitionJson = valdevraPersistenceJson.encodeToString(agent),
                latestEvaluationJson = existingEval,
                isBuiltIn = agent.isBuiltIn,
                version = agent.version,
                updatedAt = agent.updatedAt
            )
        )
    }

    override suspend fun deleteAgent(agentId: String) {
        dao.deleteById(agentId)
    }

    override suspend fun loadEvaluations(): Map<String, AgentEvaluationReport> =
        buildMap {
            dao.getAll().forEach { row ->
                val raw = row.latestEvaluationJson ?: return@forEach
                runCatching {
                    valdevraPersistenceJson.decodeFromString<AgentEvaluationReport>(raw)
                }.getOrNull()?.let { put(row.id, it) }
            }
        }
}

class RoomValdevraWorkflowBackend(
    private val dao: ValdevraWorkflowDao
) : ValdevraWorkflowBackend {
    override suspend fun loadWorkflows(): List<WorkflowDefinition> =
        dao.getAll().mapNotNull { row ->
            runCatching { valdevraPersistenceJson.decodeFromString<WorkflowDefinition>(row.definitionJson) }.getOrNull()
        }

    override suspend fun upsertWorkflow(workflow: WorkflowDefinition, lastReportJson: String?) {
        val existingReport = lastReportJson ?: dao.getById(workflow.id)?.lastReportJson
        dao.upsert(
            ValdevraWorkflowEntity(
                id = workflow.id,
                name = workflow.name,
                definitionJson = valdevraPersistenceJson.encodeToString(workflow),
                lastReportJson = existingReport,
                isBuiltIn = workflow.isBuiltIn,
                version = workflow.version,
                updatedAt = workflow.updatedAt
            )
        )
    }

    override suspend fun deleteWorkflow(workflowId: String) {
        dao.deleteById(workflowId)
    }
}

class RoomValdevraMemoryBackend(
    private val dao: ValdevraMemoryDao
) : ValdevraMemoryBackend {
    override suspend fun loadAll(): List<ValdevraMemoryEntry> =
        dao.getAll().mapNotNull { row ->
            val scope = runCatching { MemoryScope.valueOf(row.scope) }.getOrNull() ?: return@mapNotNull null
            val tags = runCatching {
                valdevraPersistenceJson.decodeFromString<List<String>>(row.tagsJson)
            }.getOrDefault(emptyList())
            ValdevraMemoryEntry(
                id = row.id,
                scope = scope,
                ownerId = row.ownerId,
                key = row.memKey,
                content = row.content,
                provenance = row.provenance,
                tags = tags,
                createdAt = row.createdAt,
                updatedAt = row.updatedAt,
                expiresAt = row.expiresAt
            )
        }

    override suspend fun upsert(entry: ValdevraMemoryEntry) {
        dao.upsert(
            ValdevraMemoryEntity(
                id = entry.id,
                scope = entry.scope.name,
                ownerId = entry.ownerId,
                memKey = entry.key,
                content = entry.content,
                provenance = entry.provenance,
                tagsJson = valdevraPersistenceJson.encodeToString(entry.tags),
                createdAt = entry.createdAt,
                updatedAt = entry.updatedAt,
                expiresAt = entry.expiresAt
            )
        )
    }

    override suspend fun deleteById(id: String) {
        dao.deleteById(id)
    }

    override suspend fun deleteExpired(nowMs: Long) {
        dao.deleteExpired(nowMs)
    }
}

class RoomValdevraPluginStateBackend(
    private val dao: ValdevraPluginStateDao
) : ValdevraPluginStateBackend {
    override suspend fun loadPluginStates(): Map<String, Boolean> =
        dao.getAll().associate { it.pluginId to it.enabled }

    override suspend fun savePluginState(pluginId: String, enabled: Boolean) {
        dao.upsert(
            ValdevraPluginStateEntity(
                pluginId = pluginId,
                enabled = enabled,
                updatedAt = System.currentTimeMillis()
            )
        )
    }
}
