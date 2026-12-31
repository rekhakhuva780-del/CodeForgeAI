package com.codeforge.ai.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.codeforge.ai.CodeForgeApp
import kotlinx.coroutines.delay

class BuildMonitorWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val runId = inputData.getLong(KEY_RUN_ID, -1L)
        if (runId <= 0L) return Result.failure()

        val app = applicationContext as? CodeForgeApp ?: return Result.failure()
        val buildDao = app.database.buildDao()
        val ghRepo = app.gitHubRepository

        repeat(40) {
            val record = buildDao.getByRunId(runId) ?: return Result.success()
            val refreshed = ghRepo.refreshBuildStatus(record).getOrNull() ?: record
            if (refreshed.status == "SUCCESS") {
                return Result.success()
            }
            if (refreshed.status == "FAILED") {
                ghRepo.fetchBuildErrorLogs(refreshed)
                return Result.success()
            }
            delay(15_000L)
        }
        return Result.success()
    }

    companion object {
        const val KEY_RUN_ID = "workflow_run_id"

        fun enqueue(context: Context, workflowRunId: Long) {
            val data = Data.Builder().putLong(KEY_RUN_ID, workflowRunId).build()
            val req = OneTimeWorkRequestBuilder<BuildMonitorWorker>()
                .setInputData(data)
                .build()
            WorkManager.getInstance(context).enqueue(req)
        }
    }
}
