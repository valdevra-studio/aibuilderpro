package com.example.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects WHERE isArchived = 0 ORDER BY updatedAt DESC")
    fun observeActiveProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects ORDER BY updatedAt DESC")
    fun observeAllProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ProjectEntity?

    @Query("SELECT * FROM projects WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<ProjectEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(project: ProjectEntity)

    @Update
    suspend fun update(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    fun observeByConversation(conversationId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE projectId = :projectId ORDER BY createdAt ASC")
    fun observeByProject(projectId: String): Flow<List<ChatMessageEntity>>

    @Query("SELECT conversationId FROM chat_messages WHERE projectId = :projectId ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestConversationIdForProject(projectId: String): String?

    @Query(
        "SELECT conversationId, MAX(createdAt) as lastTs, MAX(projectId) as projectId, COUNT(*) as messageCount " +
            "FROM chat_messages GROUP BY conversationId ORDER BY lastTs DESC"
    )
    fun observeConversationSummaries(): Flow<List<ConversationSummary>>

    @Query("SELECT * FROM chat_messages WHERE conversationId = :conversationId ORDER BY createdAt ASC")
    suspend fun getByConversation(conversationId: String): List<ChatMessageEntity>

    @Query("UPDATE chat_messages SET projectId = :projectId WHERE conversationId = :conversationId")
    suspend fun assignConversationToProject(conversationId: String, projectId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: ChatMessageEntity)

    @Query("DELETE FROM chat_messages WHERE conversationId = :conversationId")
    suspend fun deleteConversation(conversationId: String)

    @Query("DELETE FROM chat_messages WHERE projectId = :projectId")
    suspend fun deleteByProject(projectId: String)
}

data class ConversationSummary(
    val conversationId: String,
    val lastTs: Long,
    val projectId: String?,
    val messageCount: Int
)

@Dao
interface ApiEndpointDao {
    @Query("SELECT * FROM api_endpoints WHERE projectId = :projectId ORDER BY updatedAt DESC")
    fun observeByProject(projectId: String): Flow<List<ApiEndpointEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(endpoint: ApiEndpointEntity)

    @Query("DELETE FROM api_endpoints WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM api_endpoints WHERE projectId = :projectId")
    suspend fun deleteByProject(projectId: String)
}

@Dao
interface EnvVariableDao {
    @Query("SELECT * FROM env_variables WHERE projectId = :projectId ORDER BY environment, varKey")
    fun observeByProject(projectId: String): Flow<List<EnvVariableEntity>>

    @Query("SELECT * FROM env_variables WHERE projectId = :projectId")
    suspend fun getByProject(projectId: String): List<EnvVariableEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(variable: EnvVariableEntity)

    @Query("DELETE FROM env_variables WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM env_variables WHERE projectId = :projectId")
    suspend fun deleteByProject(projectId: String)
}

@Dao
interface GitCommitDao {
    @Query("SELECT * FROM git_commits WHERE projectId = :projectId ORDER BY createdAt DESC")
    fun observeByProject(projectId: String): Flow<List<GitCommitEntity>>

    @Query("SELECT * FROM git_commits WHERE projectId = :projectId ORDER BY createdAt DESC")
    suspend fun getByProject(projectId: String): List<GitCommitEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(commit: GitCommitEntity)

    @Query("DELETE FROM git_commits WHERE projectId = :projectId")
    suspend fun deleteByProject(projectId: String)
}

@Dao
interface AuditLogDao {
    @Query("SELECT * FROM audit_logs ORDER BY createdAt DESC LIMIT 200")
    fun observeRecent(): Flow<List<AuditLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: AuditLogEntity)

    @Query("DELETE FROM audit_logs")
    suspend fun clearAll()
}

@Dao
interface UsageMetricDao {
    @Query("SELECT * FROM usage_metrics ORDER BY createdAt DESC LIMIT 100")
    fun observeRecent(): Flow<List<UsageMetricEntity>>

    @Query("SELECT COALESCE(SUM(promptTokens + completionTokens), 0) FROM usage_metrics")
    fun observeTotalTokens(): Flow<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(metric: UsageMetricEntity)
}

@Dao
interface GenerationSessionDao {
    @Query("SELECT * FROM generation_sessions WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getById(sessionId: String): GenerationSessionEntity?

    @Query("SELECT * FROM generation_sessions WHERE projectId = :projectId ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getLatestForProject(projectId: String): GenerationSessionEntity?

    @Query("SELECT * FROM generation_sessions ORDER BY updatedAt DESC")
    suspend fun getAll(): List<GenerationSessionEntity>

    @Query("SELECT * FROM generation_sessions ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<GenerationSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: GenerationSessionEntity)

    @Query("DELETE FROM generation_sessions WHERE sessionId = :sessionId")
    suspend fun deleteById(sessionId: String)

    @Query("DELETE FROM generation_sessions WHERE projectId = :projectId")
    suspend fun deleteByProject(projectId: String)
}

@Dao
interface ValdevraAgentDao {
    @Query("SELECT * FROM valdevra_agents ORDER BY isBuiltIn DESC, updatedAt DESC")
    suspend fun getAll(): List<ValdevraAgentEntity>

    @Query("SELECT * FROM valdevra_agents WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ValdevraAgentEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ValdevraAgentEntity)

    @Query("DELETE FROM valdevra_agents WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ValdevraWorkflowDao {
    @Query("SELECT * FROM valdevra_workflows ORDER BY isBuiltIn DESC, updatedAt DESC")
    suspend fun getAll(): List<ValdevraWorkflowEntity>

    @Query("SELECT * FROM valdevra_workflows WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): ValdevraWorkflowEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ValdevraWorkflowEntity)

    @Query("DELETE FROM valdevra_workflows WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface ValdevraMemoryDao {
    @Query("SELECT * FROM valdevra_memory ORDER BY updatedAt DESC")
    suspend fun getAll(): List<ValdevraMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ValdevraMemoryEntity)

    @Query("DELETE FROM valdevra_memory WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM valdevra_memory WHERE expiresAt IS NOT NULL AND expiresAt <= :nowMs")
    suspend fun deleteExpired(nowMs: Long)
}

@Dao
interface ValdevraPluginStateDao {
    @Query("SELECT * FROM valdevra_plugin_states")
    suspend fun getAll(): List<ValdevraPluginStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ValdevraPluginStateEntity)
}

