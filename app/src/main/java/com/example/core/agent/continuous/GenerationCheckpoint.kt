package com.example.core.agent.continuous

import com.example.core.database.AppDatabase
import com.example.core.database.GenerationSessionEntity
import com.example.core.storage.WorkspaceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Module: generation-checkpoint
 * Durable Room + workspace metadata checkpointing so autonomous generation
 * recovers seamlessly after process death, app restart, network failure,
 * or interrupted workers without restarting completed work.
 */
class GenerationCheckpointStore(
    private val db: AppDatabase,
    private val storage: WorkspaceStorage
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun observeAllCheckpoints(): Flow<List<ContinuousGenerationSession>> =
        db.generationSessionDao().observeAll().map { entities ->
            entities.mapNotNull { decodeSession(it.checkpointJson) }
        }

    suspend fun saveCheckpoint(session: ContinuousGenerationSession): ContinuousGenerationSession =
        withContext(Dispatchers.IO) {
            val nextVersion = session.checkpointVersion + 1
            val bumped = session.copy(
                checkpointVersion = nextVersion,
                lastActivityAt = System.currentTimeMillis()
            )
            val serialized = json.encodeToString(bumped)
            db.generationSessionDao().upsert(
                GenerationSessionEntity(
                    sessionId = bumped.sessionId,
                    projectId = bumped.projectId,
                    conversationId = bumped.conversationId,
                    state = bumped.state.name,
                    checkpointJson = serialized,
                    checkpointVersion = nextVersion,
                    updatedAt = bumped.lastActivityAt
                )
            )
            if (bumped.projectId.isNotBlank()) {
                runCatching {
                    storage.writeInternalMeta(
                        projectId = bumped.projectId,
                        fileName = "continuous_checkpoint.json",
                        content = serialized
                    )
                }
            }
            bumped
        }

    suspend fun loadCheckpoint(sessionId: String): ContinuousGenerationSession? =
        withContext(Dispatchers.IO) {
            val entity = db.generationSessionDao().getById(sessionId) ?: return@withContext null
            decodeSession(entity.checkpointJson)
        }

    suspend fun loadLatestForProject(projectId: String): ContinuousGenerationSession? =
        withContext(Dispatchers.IO) {
            val entity = db.generationSessionDao().getLatestForProject(projectId)
            if (entity != null) {
                decodeSession(entity.checkpointJson)?.let { return@withContext it }
            }
            val meta = runCatching {
                storage.readInternalMeta(projectId, "continuous_checkpoint.json")
            }.getOrNull()
            if (!meta.isNullOrBlank()) decodeSession(meta) else null
        }

    suspend fun loadRecoverableSessions(): List<ContinuousGenerationSession> =
        withContext(Dispatchers.IO) {
            db.generationSessionDao().getAll()
                .mapNotNull { decodeSession(it.checkpointJson) }
                .filter { !it.state.isTerminal && it.state != ExecutionState.IDLE }
        }

    suspend fun loadAllSessions(): List<ContinuousGenerationSession> =
        withContext(Dispatchers.IO) {
            db.generationSessionDao().getAll()
                .mapNotNull { decodeSession(it.checkpointJson) }
        }

    suspend fun deleteCheckpoint(sessionId: String) = withContext(Dispatchers.IO) {
        db.generationSessionDao().deleteById(sessionId)
    }

    private fun decodeSession(raw: String): ContinuousGenerationSession? =
        runCatching { json.decodeFromString<ContinuousGenerationSession>(raw) }.getOrNull()
}
