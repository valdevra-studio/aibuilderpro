package com.example.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    val name: String,
    val description: String,
    val frameworkId: String,
    val language: String,
    val packageManager: String,
    val rootPath: String,
    val providerOverrideId: String? = null,
    val modelOverride: String? = null,
    val gitBranch: String = "main",
    val isArchived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val projectId: String?,
    val conversationId: String,
    val role: String, // "user", "assistant", "system"
    val content: String,
    val attachmentsSummary: String? = null,
    val progressJson: String? = null,
    val providerId: String? = null,
    val modelName: String? = null,
    val tokenCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "api_endpoints")
data class ApiEndpointEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val name: String,
    val method: String,
    val url: String,
    val headersJson: String = "{}",
    val queryParamsJson: String = "{}",
    val body: String = "",
    val authType: String = "None",
    val authValue: String = "",
    val environment: String = "Development",
    val mockResponse: String = "",
    val lastStatusCode: Int? = null,
    val lastLatencyMs: Long? = null,
    val lastResponseBody: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "env_variables")
data class EnvVariableEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val environment: String, // Development, Staging, Production
    val varKey: String,
    val varValue: String,
    val isSecret: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "git_commits")
data class GitCommitEntity(
    @PrimaryKey val id: String,
    val projectId: String,
    val branch: String,
    val message: String,
    val filesChangedCount: Int,
    val diffSummary: String,
    val snapshotDir: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "audit_logs")
data class AuditLogEntity(
    @PrimaryKey val id: String,
    val projectId: String?,
    val action: String,
    val targetPath: String,
    val detail: String,
    val status: String, // OK, DENIED, ERROR
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "usage_metrics")
data class UsageMetricEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val modelName: String,
    val promptTokens: Int,
    val completionTokens: Int,
    val latencyMs: Long,
    val success: Boolean,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "generation_sessions")
data class GenerationSessionEntity(
    @PrimaryKey val sessionId: String,
    val projectId: String,
    val conversationId: String,
    val state: String,
    val checkpointJson: String,
    val checkpointVersion: Int,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "valdevra_agents")
data class ValdevraAgentEntity(
    @PrimaryKey val id: String,
    val name: String,
    val definitionJson: String,
    val latestEvaluationJson: String? = null,
    val isBuiltIn: Boolean = false,
    val version: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "valdevra_workflows")
data class ValdevraWorkflowEntity(
    @PrimaryKey val id: String,
    val name: String,
    val definitionJson: String,
    val lastReportJson: String? = null,
    val isBuiltIn: Boolean = false,
    val version: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "valdevra_memory")
data class ValdevraMemoryEntity(
    @PrimaryKey val id: String,
    val scope: String,
    val ownerId: String,
    val memKey: String,
    val content: String,
    val provenance: String,
    val tagsJson: String = "[]",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val expiresAt: Long? = null
)

@Entity(tableName = "valdevra_plugin_states")
data class ValdevraPluginStateEntity(
    @PrimaryKey val pluginId: String,
    val enabled: Boolean,
    val updatedAt: Long = System.currentTimeMillis()
)

