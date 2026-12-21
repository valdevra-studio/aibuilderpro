package com.example.core.database

import com.example.core.common.BuildProgressState
import com.example.core.common.FrameworkType
import com.example.core.storage.WorkspaceStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

data class GitWorkingDiff(
    val path: String,
    val changeType: String, // ADDED, MODIFIED, DELETED
    val diffLines: List<String>
)

class StudioRepository(
    private val db: AppDatabase,
    val storage: WorkspaceStorage
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    val activeProjects: Flow<List<ProjectEntity>> = db.projectDao().observeActiveProjects()
    val allProjects: Flow<List<ProjectEntity>> = db.projectDao().observeAllProjects()
    val conversationSummaries: Flow<List<ConversationSummary>> = db.chatMessageDao().observeConversationSummaries()
    val recentAuditLogs: Flow<List<AuditLogEntity>> = db.auditLogDao().observeRecent()
    val recentUsageMetrics: Flow<List<UsageMetricEntity>> = db.usageMetricDao().observeRecent()
    val totalTokensUsed: Flow<Long> = db.usageMetricDao().observeTotalTokens()

    fun observeProject(projectId: String): Flow<ProjectEntity?> = db.projectDao().observeById(projectId)

    fun observeMessages(conversationId: String): Flow<List<ChatMessageEntity>> =
        db.chatMessageDao().observeByConversation(conversationId)

    fun observeEndpoints(projectId: String): Flow<List<ApiEndpointEntity>> =
        db.apiEndpointDao().observeByProject(projectId)

    fun observeEnvVars(projectId: String): Flow<List<EnvVariableEntity>> =
        db.envVariableDao().observeByProject(projectId)

    fun observeGitCommits(projectId: String): Flow<List<GitCommitEntity>> =
        db.gitCommitDao().observeByProject(projectId)

    suspend fun getGitCommits(projectId: String): List<GitCommitEntity> =
        db.gitCommitDao().getByProject(projectId)

    suspend fun getProject(projectId: String): ProjectEntity? = db.projectDao().getById(projectId)

    suspend fun createProject(
        name: String,
        description: String,
        framework: FrameworkType
    ): ProjectEntity {
        val id = "proj_${UUID.randomUUID().toString().take(8)}"
        val rootDir = storage.getProjectDir(id)
        val entity = ProjectEntity(
            id = id,
            name = name,
            description = description,
            frameworkId = framework.id,
            language = framework.language,
            packageManager = framework.packageManager.command,
            rootPath = rootDir.absolutePath
        )
        db.projectDao().upsert(entity)
        logAudit(id, "create_project", "/", "Created $name (${framework.displayName})", "OK")
        return entity
    }

    suspend fun updateProject(project: ProjectEntity) {
        db.projectDao().upsert(project.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun renameProject(projectId: String, newName: String) {
        val existing = db.projectDao().getById(projectId) ?: return
        db.projectDao().upsert(existing.copy(name = newName.trim(), updatedAt = System.currentTimeMillis()))
        logAudit(projectId, "rename_project", "/", "Renamed to $newName", "OK")
    }

    suspend fun duplicateProject(projectId: String): ProjectEntity? {
        val src = db.projectDao().getById(projectId) ?: return null
        val newId = "proj_${UUID.randomUUID().toString().take(8)}"
        storage.duplicateProjectFiles(projectId, newId)
        val copy = src.copy(
            id = newId,
            name = "${src.name} Copy",
            rootPath = storage.getProjectDir(newId).absolutePath,
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis()
        )
        db.projectDao().upsert(copy)
        logAudit(newId, "duplicate_project", "/", "Duplicated from ${src.name}", "OK")
        return copy
    }

    suspend fun archiveProject(projectId: String, archive: Boolean = true) {
        val existing = db.projectDao().getById(projectId) ?: return
        db.projectDao().upsert(existing.copy(isArchived = archive, updatedAt = System.currentTimeMillis()))
        logAudit(projectId, "archive_project", "/", "Archived=$archive", "OK")
    }

    suspend fun deleteProject(projectId: String) {
        storage.deleteProjectWorkspace(projectId)
        db.chatMessageDao().deleteByProject(projectId)
        db.apiEndpointDao().deleteByProject(projectId)
        db.envVariableDao().deleteByProject(projectId)
        db.gitCommitDao().deleteByProject(projectId)
        db.generationSessionDao().deleteByProject(projectId)
        db.projectDao().deleteById(projectId)
        logAudit(null, "delete_project", projectId, "Deleted workspace, chats, APIs, env vars, commits, and metadata", "OK")
    }

    suspend fun getLatestConversationIdForProject(projectId: String): String? =
        db.chatMessageDao().getLatestConversationIdForProject(projectId)

    suspend fun assignConversationToProject(conversationId: String, projectId: String) {
        db.chatMessageDao().assignConversationToProject(conversationId, projectId)
    }

    suspend fun deleteConversation(conversationId: String) {
        db.chatMessageDao().deleteConversation(conversationId)
    }

    suspend fun saveMessage(
        id: String = UUID.randomUUID().toString(),
        projectId: String?,
        conversationId: String,
        role: String,
        content: String,
        attachmentsSummary: String? = null,
        progressState: BuildProgressState? = null,
        providerId: String? = null,
        modelName: String? = null,
        tokenCount: Int = 0
    ): ChatMessageEntity {
        val entity = ChatMessageEntity(
            id = id,
            projectId = projectId,
            conversationId = conversationId,
            role = role,
            content = content,
            attachmentsSummary = attachmentsSummary,
            progressJson = progressState?.let { json.encodeToString(it) },
            providerId = providerId,
            modelName = modelName,
            tokenCount = tokenCount
        )
        db.chatMessageDao().upsert(entity)
        return entity
    }

    fun decodeProgress(progressJson: String?): BuildProgressState? {
        if (progressJson.isNullOrBlank()) return null
        return runCatching { json.decodeFromString<BuildProgressState>(progressJson) }.getOrNull()
    }

    suspend fun getConversationMessages(conversationId: String): List<ChatMessageEntity> =
        db.chatMessageDao().getByConversation(conversationId)

    suspend fun upsertEndpoint(endpoint: ApiEndpointEntity) {
        db.apiEndpointDao().upsert(endpoint.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteEndpoint(id: String) {
        db.apiEndpointDao().deleteById(id)
    }

    suspend fun upsertEnvVar(variable: EnvVariableEntity) {
        db.envVariableDao().upsert(variable.copy(updatedAt = System.currentTimeMillis()))
    }

    suspend fun deleteEnvVar(id: String) {
        db.envVariableDao().deleteById(id)
    }

    suspend fun getEnvVars(projectId: String): List<EnvVariableEntity> =
        db.envVariableDao().getByProject(projectId)

    suspend fun logAudit(
        projectId: String?,
        action: String,
        targetPath: String,
        detail: String,
        status: String
    ) {
        db.auditLogDao().insert(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                projectId = projectId,
                action = action,
                targetPath = targetPath,
                detail = detail,
                status = status
            )
        )
    }

    suspend fun recordUsage(
        providerId: String,
        modelName: String,
        promptTokens: Int,
        completionTokens: Int,
        latencyMs: Long,
        success: Boolean
    ) {
        db.usageMetricDao().insert(
            UsageMetricEntity(
                id = UUID.randomUUID().toString(),
                providerId = providerId,
                modelName = modelName,
                promptTokens = promptTokens,
                completionTokens = completionTokens,
                latencyMs = latencyMs,
                success = success
            )
        )
    }

    // --- Real Local Git Snapshot Engine ---

    private fun gitSnapshotRoot(projectId: String): File =
        File(storage.getProjectDir(projectId), ".aibuilder_git/snapshots").apply { mkdirs() }

    suspend fun initGit(projectId: String): Boolean = withContext(Dispatchers.IO) {
        val gitDir = File(storage.getProjectDir(projectId), ".aibuilder_git")
        gitDir.mkdirs()
        File(gitDir, "HEAD").writeText("ref: refs/heads/main\n")
        gitSnapshotRoot(projectId)
        logAudit(projectId, "git_init", ".aibuilder_git", "Initialized repository on branch main", "OK")
        true
    }

    suspend fun computeWorkingDiff(projectId: String): List<GitWorkingDiff> =
        withContext(Dispatchers.IO) {
            val commits = db.gitCommitDao().getByProject(projectId)
            val latestCommit = commits.firstOrNull()
            val lastSnapDir = latestCommit?.let { File(gitSnapshotRoot(projectId), it.snapshotDir) }
            val root = storage.getProjectDir(projectId)
            val ignorePatterns = storage.readGitIgnorePatterns(projectId)

            val currentFiles = root.walkTopDown()
                .filter {
                    it.isFile &&
                        !it.path.contains(".aibuilder_") &&
                        !storage.isIgnoredPath(it.relativeTo(root).path.replace(File.separatorChar, '/'), ignorePatterns)
                }
                .associateBy { it.relativeTo(root).path.replace(File.separatorChar, '/') }

            val previousFiles = if (lastSnapDir != null && lastSnapDir.exists()) {
                lastSnapDir.walkTopDown()
                    .filter { it.isFile }
                    .associateBy { it.relativeTo(lastSnapDir).path.replace(File.separatorChar, '/') }
            } else emptyMap()

            computeDiffBetweenMaps(previousFiles, currentFiles)
        }

    suspend fun getCommitDiffs(projectId: String, commit: GitCommitEntity): List<GitWorkingDiff> =
        withContext(Dispatchers.IO) {
            val commits = db.gitCommitDao().getByProject(projectId) // newest first
            val idx = commits.indexOfFirst { it.id == commit.id }
            val parentCommit = if (idx >= 0 && idx + 1 < commits.size) commits[idx + 1] else null

            val snapDir = File(gitSnapshotRoot(projectId), commit.snapshotDir)
            val parentDir = parentCommit?.let { File(gitSnapshotRoot(projectId), it.snapshotDir) }

            val targetFiles = if (snapDir.exists()) {
                snapDir.walkTopDown()
                    .filter { it.isFile }
                    .associateBy { it.relativeTo(snapDir).path.replace(File.separatorChar, '/') }
            } else emptyMap()

            val prevFiles = if (parentDir != null && parentDir.exists()) {
                parentDir.walkTopDown()
                    .filter { it.isFile }
                    .associateBy { it.relativeTo(parentDir).path.replace(File.separatorChar, '/') }
            } else emptyMap()

            computeDiffBetweenMaps(prevFiles, targetFiles)
        }

    suspend fun discardWorkingFile(projectId: String, relativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            val commits = db.gitCommitDao().getByProject(projectId)
            val latestCommit = commits.firstOrNull()
            val target = storage.resolveSafe(projectId, relativePath)
            val snapFile = latestCommit?.let {
                File(File(gitSnapshotRoot(projectId), it.snapshotDir), relativePath)
            }
            if (snapFile != null && snapFile.exists() && snapFile.isFile) {
                target.parentFile?.mkdirs()
                snapFile.copyTo(target, overwrite = true)
                logAudit(projectId, "git_discard", relativePath, "Reverted to ${latestCommit.id}", "OK")
                true
            } else if (target.exists()) {
                val ok = storage.deletePath(projectId, relativePath)
                logAudit(projectId, "git_discard", relativePath, "Removed untracked file", if (ok) "OK" else "ERROR")
                ok
            } else {
                false
            }
        }

    suspend fun discardAllWorkingFiles(projectId: String): Int {
        val diffs = computeWorkingDiff(projectId)
        var reverted = 0
        for (diff in diffs) {
            if (discardWorkingFile(projectId, diff.path)) {
                reverted++
            }
        }
        return reverted
    }

    private fun computeDiffBetweenMaps(
        previousFiles: Map<String, File>,
        currentFiles: Map<String, File>
    ): List<GitWorkingDiff> {
        val diffs = mutableListOf<GitWorkingDiff>()
        for ((path, curr) in currentFiles) {
            val prev = previousFiles[path]
            if (prev == null) {
                val lines = runCatching { curr.readLines().take(24).map { "+ $it" } }.getOrDefault(emptyList())
                diffs.add(GitWorkingDiff(path, "ADDED", lines))
            } else {
                val currText = runCatching { curr.readText() }.getOrDefault("")
                val prevText = runCatching { prev.readText() }.getOrDefault("")
                if (currText != prevText) {
                    val diffLines = buildLineDiff(prevText.lines(), currText.lines())
                    diffs.add(GitWorkingDiff(path, "MODIFIED", diffLines))
                }
            }
        }
        for ((path, prev) in previousFiles) {
            if (path !in currentFiles) {
                val lines = runCatching { prev.readLines().take(16).map { "- $it" } }.getOrDefault(emptyList())
                diffs.add(GitWorkingDiff(path, "DELETED", lines))
            }
        }
        return diffs.sortedBy { it.path }
    }

    private fun buildLineDiff(oldLines: List<String>, newLines: List<String>): List<String> {
        val out = mutableListOf<String>()
        val remainingNewCounts = newLines.groupingBy { it }.eachCount().toMutableMap()
        val remainingOldCounts = oldLines.groupingBy { it }.eachCount().toMutableMap()

        oldLines.forEachIndexed { idx, line ->
            val rem = remainingNewCounts[line] ?: 0
            if (rem > 0) {
                remainingNewCounts[line] = rem - 1
            } else if (out.size < 20) {
                out.add("- ${idx + 1}: $line")
            }
        }
        newLines.forEachIndexed { idx, line ->
            val rem = remainingOldCounts[line] ?: 0
            if (rem > 0) {
                remainingOldCounts[line] = rem - 1
            } else if (out.size < 40) {
                out.add("+ ${idx + 1}: $line")
            }
        }
        if (out.isEmpty()) out.add("~ whitespace / line reorder")
        return out
    }

    suspend fun commitProject(projectId: String, message: String): GitCommitEntity =
        withContext(Dispatchers.IO) {
            val project = db.projectDao().getById(projectId)
            val branch = project?.gitBranch ?: "main"
            val diffs = computeWorkingDiff(projectId)
            val ignorePatterns = storage.readGitIgnorePatterns(projectId)
            val snapName = "commit_${System.currentTimeMillis()}"
            val snapDir = File(gitSnapshotRoot(projectId), snapName).apply { mkdirs() }
            val root = storage.getProjectDir(projectId)
            root.walkTopDown()
                .filter {
                    it.isFile &&
                        !it.path.contains(".aibuilder_") &&
                        !storage.isIgnoredPath(it.relativeTo(root).path.replace(File.separatorChar, '/'), ignorePatterns)
                }
                .forEach { file ->
                    if (!file.exists()) return@forEach
                    val rel = file.relativeTo(root).path
                    val dst = File(snapDir, rel)
                    dst.parentFile?.mkdirs()
                    runCatching { file.copyTo(dst, overwrite = true) }
                }

            val commit = GitCommitEntity(
                id = UUID.randomUUID().toString().take(8),
                projectId = projectId,
                branch = branch,
                message = message.ifBlank { "Update workspace files" },
                filesChangedCount = diffs.size,
                diffSummary = diffs.take(5).joinToString(", ") { "${it.changeType}: ${it.path}" },
                snapshotDir = snapName
            )
            db.gitCommitDao().insert(commit)
            logAudit(projectId, "git_commit", branch, "${commit.id}: ${commit.message}", "OK")
            commit
        }

    suspend fun switchOrCreateBranch(projectId: String, branchName: String) {
        val clean = branchName.trim().replace(Regex("[^a-zA-Z0-9._/-]"), "-")
        if (clean.isEmpty()) return
        val project = db.projectDao().getById(projectId) ?: return
        db.projectDao().upsert(project.copy(gitBranch = clean, updatedAt = System.currentTimeMillis()))
        logAudit(projectId, "git_branch", clean, "Switched branch to $clean", "OK")
    }

    suspend fun restoreCommit(projectId: String, commit: GitCommitEntity): Int =
        withContext(Dispatchers.IO) {
            val snapDir = File(gitSnapshotRoot(projectId), commit.snapshotDir)
            if (!snapDir.exists()) return@withContext 0
            val root = storage.getProjectDir(projectId)
            root.listFiles()?.filter { !it.name.startsWith(".aibuilder_") }?.forEach { it.deleteRecursively() }
            var restored = 0
            snapDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val rel = file.relativeTo(snapDir).path
                val dst = File(root, rel)
                dst.parentFile?.mkdirs()
                file.copyTo(dst, overwrite = true)
                restored++
            }
            logAudit(projectId, "git_restore", commit.id, "Restored $restored files from commit ${commit.id}", "OK")
            restored
        }
}
