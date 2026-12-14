package com.pointlessapps.filman.data.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import com.pointlessapps.filman.data.telemetry.Telemetry
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pointlessapps.filman.data.sync.NotLoggedInException
import com.pointlessapps.filman.data.sync.SyncManager
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.concurrent.TimeUnit

class SyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params), KoinComponent {

    private val syncManager: SyncManager by inject()

    override suspend fun doWork(): Result {
        return syncManager.syncNow().fold(
            onSuccess = { Result.success() },
            onFailure = { error ->
                // Nothing to sync without a session; retrying or reporting would only add noise.
                if (error is NotLoggedInException) return Result.success()
                if (runAttemptCount >= 2) {
                    Telemetry.instance.error(
                        error,
                        tags = mapOf("source" to "SyncWorker"),
                        extras = mapOf("attempt" to runAttemptCount.toString()),
                    )
                } else {
                    Telemetry.instance.breadcrumb("sync", "worker_failed_retrying")
                }
                Result.retry()
            },
        )
    }

    companion object {
        private const val SYNC_WORK_NAME = "preferences_sync_worker"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                SYNC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }
    }
}
