package com.example.core.agent

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.core.storage.WorkspaceStorage

class BackgroundBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val projectId = inputData.getString(KEY_PROJECT_ID) ?: return Result.failure()
        val projectName = inputData.getString(KEY_PROJECT_NAME) ?: projectId
        return runCatching {
            val storage = WorkspaceStorage(applicationContext)
            val backupFile = storage.createInternalBackup(projectId, projectName)
            Result.success(workDataOf("backup_path" to backupFile.absolutePath))
        }.getOrElse { Result.retry() }
    }

    companion object {
        const val KEY_PROJECT_ID = "project_id"
        const val KEY_PROJECT_NAME = "project_name"

        fun enqueue(context: Context, projectId: String, projectName: String) {
            val req = OneTimeWorkRequestBuilder<BackgroundBackupWorker>()
                .setInputData(
                    workDataOf(
                        KEY_PROJECT_ID to projectId,
                        KEY_PROJECT_NAME to projectName
                    )
                )
                .build()
            WorkManager.getInstance(context).enqueue(req)
        }
    }
}
